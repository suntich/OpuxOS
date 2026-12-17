package io.github.lengsukq.opaldesk.extensions.carplay.protocol

import android.os.ParcelFileDescriptor
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.*
import java.io.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Consumer

internal class CarPlayDesktop(
    private val resources:ProjectionProvider.Resources,
    profile:ProjectionResources.VideoProfile,
    private val media:ParcelFileDescriptor,
    private val control:ParcelFileDescriptor,
    private val settings:Map<String,String>,
    private val drained:Consumer<ProjectionSession>
) : ProjectionProvider.Session, CarPlayMediaEndpoint.Sink {
    private val closed = AtomicBoolean()
    private val workers = Executors.newScheduledThreadPool(3)
    private val done = CountDownLatch(1)
    private val config = CarPlayMediaEndpoint.Profile(profile.width,profile.height,profile.fps,
        (settings["bitrate"]?.toInt() ?: 6)*1000)
    private val desktop = CarPlayHostMedia(resources,{ !closed.get() },emptyList(),workers,true)
    private val queue = ArrayBlockingQueue<Relay.Frame>(12)
    @Volatile private var active = false
    @Volatile private var since = 0L
    @Volatile private var needIdr = false

    override fun start() {
        workers.execute {
            try {
                check(desktop.prepare(config,this) && !closed.get())
                workers.execute { writer() }
                workers.scheduleAtFixedRate({
                    val start = since
                    if (start != 0L && System.nanoTime()-start > 5_000_000_000L) close()
                    if (isPlaying() && needIdr) {
                        resources.reduceBitrate()
                        desktop.requestIdr()
                    } else if (isPlaying()) resources.recoverBitrate()
                },1,1,TimeUnit.SECONDS)
                val input = DataInputStream(BufferedInputStream(FileInputStream(control.fileDescriptor)))
                FileOutputStream(control.fileDescriptor).write(1)
                while (!closed.get()) {
                    when (input.readUnsignedByte()) {
                        Relay.ACTIVATE -> { check(!active && desktop.activate()); active = true }
                        Relay.AUDIO -> if (active && settings["audio"] != "false") desktop.startPcm()
                        Relay.IDR -> desktop.requestIdr()
                        Relay.CANCEL -> desktop.cancelTouch()
                        Relay.CONTACTS -> {
                            val points = Relay.contacts(input)
                            if (active && settings["touch"] != "false") desktop.touch(points)
                        }
                        else -> error("Invalid control")
                    }
                }
            } catch (_:Exception) { /* Control EOF revokes the desktop. */ }
            finally { close() }
        }
    }
    private fun writer() {
        try {
            val output = DataOutputStream(BufferedOutputStream(FileOutputStream(media.fileDescriptor),65536))
            while (!closed.get()) {
                val frame = queue.take()
                since = System.nanoTime()
                frame.write(output)
                since = 0L
            }
        } catch (_:Exception) { close() }
    }
    override fun video(bytes:ByteArray,length:Int,key:Boolean,pts:Long,csd:ByteArray?):Boolean {
        if (closed.get() || needIdr && !key) return false
        val prefix = csd?.size ?: 0
        if (length + prefix > 4194304) return false
        val data = ByteArray(prefix + length)
        csd?.copyInto(data)
        bytes.copyInto(data,prefix,0,length)
        if (!queue.offer(Relay.Frame(true,key,pts,data))) {
            queue.clear()
            needIdr = true
            return false
        }
        if (key) needIdr = false
        return true
    }
    override fun pcm(samples:ByteArray,length:Int) =
        !closed.get() && length in 1..minOf(samples.size,65536) && queue.remainingCapacity() > 3 &&
            queue.offer(Relay.Frame(false,false,0,samples.copyOf(length)))
    override fun ended() = close()
    override fun syncAudioUids() {}
    override fun isPlaying() = active && !closed.get()
    override fun projectionGeometry() = if (closed.get()) null else resources.geometry()
    override fun awaitDrained(millis:Long) = done.await(millis,TimeUnit.MILLISECONDS)
    override fun close() {
        if (!closed.compareAndSet(false,true)) return
        Thread({
            Relay.release(control)
            Relay.release(media)
            workers.shutdownNow()
            while (!workers.awaitTermination(1,TimeUnit.SECONDS)) { /* Keep exclusive ownership until idle. */ }
            try { desktop.close() } finally {
                try { drained.accept(this) } finally { done.countDown() }
            }
        },"CarPlay-drain").start()
    }
}
