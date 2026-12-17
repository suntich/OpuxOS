package io.github.lengsukq.opaldesk.extensions.airplay

import android.os.ParcelFileDescriptor
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionProvider
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionSession
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Consumer

/**
 * Daemon-side ProjectionProvider.Session for AirPlay mirroring.
 * Encodes the exclusive virtual desktop as H.264 Annex-B (with inline CSD on keyframes) and
 * optionally captures routed desktop PCM audio, relaying frames over the local socket pair.
 */
internal class AirPlayDesktop(
    private val resources: ProjectionProvider.Resources,
    private val profile: ProjectionResources.VideoProfile,
    private val media: ParcelFileDescriptor,
    private val control: ParcelFileDescriptor,
    private val settings: Map<String, String>,
    private val drained: Consumer<ProjectionSession>,
) : ProjectionProvider.Session, ProjectionResources.VideoListener {

    private val closed = AtomicBoolean(false)
    private val workers = Executors.newScheduledThreadPool(3) { r ->
        Thread(r, "airplay-desktop").apply { isDaemon = true }
    }
    private val done = CountDownLatch(1)
    private val queue = ArrayBlockingQueue<AirPlayRelay.Frame>(12)

    @Volatile private var active = false
    @Volatile private var writeStartedNs = 0L
    @Volatile private var needIdr = false
    @Volatile private var csd: ByteArray? = null
    @Volatile private var pcmCapture: ProjectionResources.PcmCapture? = null

    override fun start() {
        workers.execute {
            try {
                val input = DataInputStream(BufferedInputStream(FileInputStream(control.fileDescriptor)))
                AirPlayRelay.receiveTimeout(control, 10_000)
                val bitrateKbps = AirPlayRelay.readBitrate(input, settings)
                AirPlayRelay.receiveTimeout(control, 0)
                val config = ProjectionResources.VideoProfile(
                    profile.width,
                    profile.height,
                    profile.fps,
                    bitrateKbps,
                    ProjectionResources.VideoProfile.H264,
                )
                check(resources.prepare(config, this) && resources.isReady() && !closed.get())
                workers.execute { writerLoop() }
                workers.scheduleAtFixedRate({
                    val started = writeStartedNs
                    if (started != 0L && System.nanoTime() - started > 5_000_000_000L) close()
                    if (isPlaying() && needIdr) {
                        resources.reduceBitrate()
                        resources.requestIdr()
                    } else if (isPlaying()) {
                        resources.recoverBitrate()
                    }
                }, 1, 1, TimeUnit.SECONDS)

                FileOutputStream(control.fileDescriptor).write(1)
                while (!closed.get()) {
                    when (input.readUnsignedByte()) {
                        AirPlayRelay.ACTIVATE -> {
                            check(!active && resources.isReady())
                            active = true
                            resources.requestIdr()
                        }
                        AirPlayRelay.AUDIO -> {
                            if (active && settings["audio"] != "false") startPcmCapture()
                        }
                        AirPlayRelay.IDR -> {
                            if (active) resources.requestIdr()
                        }
                        else -> error("Invalid AirPlay relay control opcode")
                    }
                }
            } catch (_: Exception) {
                // Control EOF or encoder failure ends session
            } finally {
                close()
            }
        }
    }

    private fun writerLoop() {
        try {
            val output = DataOutputStream(BufferedOutputStream(FileOutputStream(media.fileDescriptor), 65_536))
            while (!closed.get()) {
                val frame = queue.take()
                writeStartedNs = System.nanoTime()
                frame.write(output)
                writeStartedNs = 0L
            }
        } catch (_: Exception) {
            close()
        }
    }

    @Synchronized
    private fun startPcmCapture() {
        if (!active || closed.get() || pcmCapture != null) return
        val capture = resources.createPcmCapture(object : ProjectionResources.PcmListener {
            override fun onPcm(pcm: ByteArray, length: Int) {
                if (!active || closed.get()) return
                if (length in 1..minOf(pcm.size, 65_536) && queue.remainingCapacity() > 3) {
                    queue.offer(AirPlayRelay.Frame(video = false, key = false, pts = 0L, data = pcm.copyOf(length)))
                }
            }

            override fun onAudioStateChanged(state: Boolean) {}
        })
        val started = capture is ProjectionResources.RoutedPcmCapture && capture.startGranted()
        if (!started || !capture.isSplitPolicyActive() || closed.get()) {
            capture.stop()
            return
        }
        pcmCapture = capture
    }

    override fun onVideoConfig(config: ProjectionResources.VideoFormat?, timestampUs: Long) {
        if (closed.get() || config == null) return
        if (config.codec != ProjectionResources.VideoProfile.H264 ||
            config.width != profile.width || config.height != profile.height ||
            (config.csdAnnexB != null && config.csdAnnexB.size > 65_536)
        ) {
            close()
            return
        }
        csd = config.csdAnnexB?.clone()
    }

    override fun onVideoFrame(
        data: ByteArray?,
        length: Int,
        keyFrame: Boolean,
        configInline: Boolean,
        timestampUs: Long,
        release: Consumer<ByteArray>?,
    ) {
        try {
            if (!active || closed.get() || data == null || length <= 0 || length > data.size || timestampUs < 0) return
            if (needIdr && !keyFrame) return
            val prefixBytes = if (keyFrame && !configInline) csd else null
            val prefixLen = prefixBytes?.size ?: 0
            if (length + prefixLen > 4_194_304) return
            val payload = ByteArray(prefixLen + length)
            prefixBytes?.copyInto(payload, 0)
            data.copyInto(payload, prefixLen, 0, length)
            if (!queue.offer(AirPlayRelay.Frame(video = true, key = keyFrame, pts = timestampUs, data = payload))) {
                queue.clear()
                needIdr = true
                return
            }
            if (keyFrame) needIdr = false
        } finally {
            if (release != null && data != null) release.accept(data)
        }
    }

    override fun onEncoderError(reason: String?) = close()

    override fun syncAudioUids() {}

    override fun isPlaying(): Boolean = active && !closed.get()

    override fun projectionGeometry(): ProjectionResources.Geometry? =
        if (closed.get()) null else resources.geometry()

    override fun awaitDrained(millis: Long): Boolean = done.await(millis, TimeUnit.MILLISECONDS)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        active = false
        Thread({
            AirPlayRelay.release(control)
            AirPlayRelay.release(media)
            workers.shutdownNow()
            while (!workers.awaitTermination(1, TimeUnit.SECONDS)) {
                // Retain exclusive virtual display lease until all worker threads stop
            }
            try {
                pcmCapture?.stop()
            } finally {
                pcmCapture = null
                try {
                    resources.close()
                } finally {
                    try {
                        drained.accept(this)
                    } finally {
                        done.countDown()
                    }
                }
            }
        }, "airplay-drain").start()
    }
}
