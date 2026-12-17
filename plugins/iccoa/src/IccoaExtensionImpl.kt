package io.github.lengsukq.opaldesk.extensions.iccoa

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.view.InputDevice
import android.view.MotionEvent
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings.*
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.*
import java.io.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Consumer

class IccoaExtensionImpl : ProjectionProvider {
    override fun apiVersion() = 3
    override fun settings() = PluginSettings(listOf(
        Option("fps", Kind.SELECT, "最高帧率", "Frame rate limit", "下次连接生效", "Applies on reconnect",
            "30", listOf(Choice("30","30","30"), Choice("60","60","60")),0,0,0),
        Option("bitrate", Kind.SLIDER, "最高码率 (Mbps)", "Bitrate limit (Mbps)", "", "",
            "8", emptyList(), 2, 30, 1),
        Option(REMOTE_CCCD, Kind.SWITCH, "写入车机蓝牙通知配置（CCCD）", "Write receiver Bluetooth notification settings (CCCD)",
            "默认关闭。仅在输入配对码后一直收不到车机网络信息时尝试开启，重新连接生效。",
            "Off by default. Try enabling if no network offer arrives after pairing. Reconnect to apply.",
            "false", emptyList(),0,0,0),
        Option("audio", Kind.SWITCH, "桌面应用声音", "Desktop audio", "", "", "true", emptyList(),0,0,0),
        Option("touch", Kind.SWITCH, "车机反向控制", "Head unit input", "", "", "true", emptyList(),0,0,0),
        Option("offset_x", Kind.SLIDER, "触控水平偏移 (px)", "Touch X offset (px)", "", "", "0", emptyList(),-100,100,1),
        Option("offset_y", Kind.SLIDER, "触控垂直偏移 (px)", "Touch Y offset (px)", "", "", "0", emptyList(),-100,100,1)
    ))

    override fun create(resources: ProjectionProvider.Resources, profile: ProjectionResources.VideoProfile,
        media: ParcelFileDescriptor, control: ParcelFileDescriptor, settings: Map<String,String>,
        drained: Consumer<ProjectionSession>): ProjectionProvider.Session {
        val video = ProjectionResources.VideoProfile(profile.width, profile.height,
            minOf(profile.fps, settings["fps"]?.toInt() ?: 30), (settings["bitrate"]?.toInt() ?: 8) * 1000,
            ProjectionResources.VideoProfile.H264)
        return DesktopSession(resources, video, media, control, settings, drained)
    }
}

/** Private stream between the two entries in one signed version. */
internal object Commands {
    const val PAUSE = 1
    const val RESUME = 2
    const val IDR = 3
    const val KEY = 4
    const val TOUCH = 5
    const val CANCEL = 6
}

private class DesktopSession(
    private val host: ProjectionProvider.Resources,
    private val profile: ProjectionResources.VideoProfile,
    private val media: ParcelFileDescriptor,
    private val control: ParcelFileDescriptor,
    private val settings: Map<String,String>,
    private val ended: Consumer<ProjectionSession>
) : ProjectionProvider.Session, ProjectionResources.VideoListener {
    private val closed = AtomicBoolean()
    private val drained = CountDownLatch(1)
    private val queue = IccoaStreamQueue()
    private val videoClock = TrackClock()
    private val audioClock = TrackClock()
    private val workers = Executors.newScheduledThreadPool(3)
    private val touch = TouchTarget(host, settings)
    @Volatile private var playing = false
    @Volatile private var config: ByteArray? = null
    @Volatile private var writingSince = 0L
    @Volatile private var congestion = false
    private var audio: ProjectionResources.RoutedPcmCapture? = null

    override fun start() {
        workers.execute {
            try {
                check(host.prepare(profile, this) && host.isReady && !closed.get())
                if (settings["audio"] != "false") {
                    audio = host.createAacCapture(object: ProjectionProvider.Resources.Audio {
                        override fun frame(aac: ByteArray, timestampUs: Long) {
                            queue.audioEpoch()?.let { queue.audio(aac, audioClock.map(timestampUs), it) }
                        }
                        override fun active(active: Boolean) {}
                    })
                }
                resume()
                workers.execute { writeMedia() }
                workers.scheduleAtFixedRate({
                    val start = writingSince
                    if (start != 0L && System.nanoTime() - start > 5_000_000_000L) close()
                    if (isPlaying()) {
                        if (congestion) { congestion = false; host.reduceBitrate(); host.requestIdr() }
                        else host.recoverBitrate()
                    }
                }, 2, 2, TimeUnit.SECONDS)
                val ack = FileOutputStream(control.fileDescriptor)
                ack.write(if (audio?.isActive == true) 2 else 1)
                val commands = DataInputStream(FileInputStream(control.fileDescriptor))
                while (!closed.get()) {
                    when (commands.readUnsignedByte()) {
                        Commands.PAUSE -> { playing = false; queue.pause(); touch.cancel(); audio?.stop() }
                        Commands.RESUME -> resume()
                        Commands.IDR -> if (playing) host.requestIdr()
                        Commands.CANCEL -> touch.cancel()
                        Commands.KEY -> {
                            val key = commands.readInt()
                            if (canInput() && key in setOf(4,19,20,21,22,23,62,66,67,85,87,88,126,127)) {
                                if (host.injectKey(0,key,0,true)) host.injectKey(1,key,0,true)
                            }
                        }
                        Commands.TOUCH -> {
                            val event = CarTouch(commands.readInt(),commands.readInt(),commands.readInt(),
                                commands.readInt(),commands.readInt(),commands.readInt())
                            if (canInput()) touch.apply(event)
                        }
                        else -> error("Unknown projection command")
                    }
                }
            } catch (_: Exception) { /* End of control socket revokes this lease. */ }
            finally { close() }
        }
    }

    private fun canInput() = isPlaying() && settings["touch"] != "false" && host.isReady
    private fun resume() {
        if (playing || closed.get()) return
        val now = System.nanoTime() / 1000
        videoClock.reset()
        audioClock.reset()
        queue.resume(now)
        playing = true
        audio?.startGranted()
        host.requestIdr()
    }

    private fun writeMedia() {
        try {
            val mux = IccoaTsMuxer(BufferedOutputStream(FileOutputStream(media.fileDescriptor), 32768))
            while (!closed.get()) {
                val frame = queue.poll(250) ?: continue
                if (!queue.current(frame)) continue
                writingSince = System.nanoTime()
                if (frame.video) {
                    if (frame.key) config?.let { mux.configure(it) }
                    mux.video(frame.data, frame.key, frame.pts)
                } else mux.audio(frame.data, frame.pts)
                writingSince = 0
            }
        } catch (_: Exception) { close() }
    }

    override fun onVideoConfig(format: ProjectionResources.VideoFormat, timestampUs: Long) {
        if (format.codec != profile.codec || format.width != profile.width || format.height != profile.height ||
            (format.csdAnnexB?.size ?: 0) > 65536) close() else config = format.csdAnnexB?.clone()
    }
    override fun onVideoFrame(data: ByteArray, length: Int, key: Boolean, inline: Boolean, pts: Long, release: Consumer<ByteArray>?) {
        try {
            if (isPlaying() && length in 1..minOf(data.size, 4194304) &&
                queue.video(data.copyOf(length), key, videoClock.map(pts))) congestion = true
        } finally { release?.accept(data) }
    }
    override fun onEncoderError(reason: String) = close()
    override fun isPlaying() = playing && !closed.get()
    override fun syncAudioUids() {} // HostScope refreshes both AAC and PCM leases.
    override fun projectionGeometry() = if (!closed.get()) host.geometry() else null
    override fun awaitDrained(millis: Long) = drained.await(millis, TimeUnit.MILLISECONDS)
    override fun close() {
        if (!closed.compareAndSet(false,true)) return
        playing = false
        queue.pause()
        Thread({
            for (fd in listOf(media,control)) runCatching { Os.shutdown(fd.fileDescriptor, OsConstants.SHUT_RDWR) }
            workers.shutdownNow()
            while (!workers.awaitTermination(1,TimeUnit.SECONDS)) { /* keep lease until workers exit */ }
            runCatching { touch.cancel() }
            runCatching { media.close() }
            runCatching { control.close() }
            try {
                host.close()
            } finally {
                try { ended.accept(this) } finally { drained.countDown() }
            }
        }, "ICCOA-drain").start()
    }
}

private class TouchTarget(private val host: ProjectionResources, settings: Map<String,String>) {
    private val dx = settings["offset_x"]?.toInt() ?: 0
    private val dy = settings["offset_y"]?.toInt() ?: 0
    private var downTime = 0L
    private var last: CarTouch? = null
    private var first = 0
    fun cancel() { last?.let { apply(it.copy(action=3,index=0)) } }
    fun apply(t: CarTouch) {
        val count = if (t.x2 >= 0) 2 else 1
        val prior = last
        if (t.index !in 0 until count) { cancel(); return }
        when (t.action) {
            0 -> { cancel(); if (count != 1) return; first=0; downTime=SystemClock.uptimeMillis() }
            5 -> {
                if (prior == null || prior.x2 >= 0 || count != 2) { cancel(); return }
                if (t.index == 0) first = 1-first
            }
            6 -> if (prior == null || prior.x2 < 0 || count != 2) { cancel(); return }
            1 -> if (prior == null || prior.x2 >= 0 || count != 1) { cancel(); return }
            2 -> if (prior == null || (prior.x2 >= 0) != (count == 2)) return
            3 -> if (prior == null) return
            else -> return
        }
        val props = Array(count) { i -> MotionEvent.PointerProperties().apply {
            id = if (i == 0) first else 1-first
            toolType = MotionEvent.TOOL_TYPE_FINGER
        } }
        val points = Array(count) { i -> MotionEvent.PointerCoords().apply {
            x = ((if(i==0) t.x else t.x2)+dx).coerceIn(0,host.width()-1).toFloat()
            y = ((if(i==0) t.y else t.y2)+dy).coerceIn(0,host.height()-1).toFloat()
            pressure = t.pressureFor(i); size = 0.1f
        } }
        val event = MotionEvent.obtain(downTime,SystemClock.uptimeMillis(),t.action or (t.index shl 8),
            count,props,points,0,0,1f,1f,0,0,InputDevice.SOURCE_TOUCHSCREEN,0)
        val accepted = try { host.injectMotion(event) } finally { event.recycle() }
        if (!accepted) {
            if (t.action != 3) cancel()
            last = null
            return
        }
        last = when (t.action) {
            1,3 -> null
            6 -> {
                if (t.index == 0) first = 1-first
                if (t.index == 0) CarTouch(2,t.x2,t.y2,-1,-1,0) else CarTouch(2,t.x,t.y,-1,-1,0)
            }
            else -> t
        }
    }
}
