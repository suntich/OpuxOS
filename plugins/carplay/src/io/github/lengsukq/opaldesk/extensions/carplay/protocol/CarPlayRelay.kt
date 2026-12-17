package io.github.lengsukq.opaldesk.extensions.carplay.protocol

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector
import java.io.*

/** A phone-side AirPlay session owns the selected network and its keys. Only borrowed media
 * crosses this private local socket. Both ends are loaded from the same package version. */
internal object Relay {
    const val ACTIVATE = 1
    const val AUDIO = 2
    const val IDR = 3
    const val CANCEL = 4
    const val CONTACTS = 5

    class Frame(val video:Boolean, val key:Boolean, val pts:Long, val data:ByteArray) {
        fun write(output:DataOutputStream) {
            output.writeByte(if (!video) 0 else if (key) 2 else 1)
            output.writeLong(pts)
            output.writeInt(data.size)
            output.write(data)
            output.flush()
        }
    }
    fun read(input:DataInputStream):Frame {
        val kind = input.readUnsignedByte()
        require(kind in 0..2)
        val pts = input.readLong()
        val size = input.readInt()
        require(pts >= 0 && size in 1..(if (kind == 0) 65536 else 4194304))
        val data = ByteArray(size)
        input.readFully(data)
        return Frame(kind != 0, kind == 2, pts, data)
    }
    fun contacts(input:DataInputStream):List<CarPlayMediaEndpoint.Contact> {
        val n = input.readUnsignedByte()
        require(n <= 2)
        val result = List(n) {
            CarPlayMediaEndpoint.Contact(input.readUnsignedByte(),input.readFloat(),input.readFloat())
        }
        require(result.map { it.slot() }.distinct().size == n)
        return result
    }
    fun release(fd:ParcelFileDescriptor?) {
        if (fd == null) return
        runCatching { Os.shutdown(fd.fileDescriptor, OsConstants.SHUT_RDWR) }
        runCatching { fd.close() }
    }
}

/** Serialize descriptor handoff with cancellation. Never block on I/O or callbacks under this lock. */
internal class RelayLifetime {
    @Volatile var closed = false
        private set

    @Synchronized fun attach(publish: () -> Unit): Boolean {
        if (closed) return false
        publish()
        return true
    }

    fun finish(failed: Boolean, release: () -> Unit, notify: () -> Unit) {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        try { release() } finally { if (failed) notify() }
    }
}

internal class RemoteDesktop(private val host:ProjectionConnector.Host) : CarPlayMediaEndpoint {
    private val lifetime = RelayLifetime()
    private var target: CarPlayMediaEndpoint.Sink? = null
    @Volatile private var media:ParcelFileDescriptor? = null
    @Volatile private var control:ParcelFileDescriptor? = null
    @Volatile private var commands:DataOutputStream? = null
    override fun prepare(profile:CarPlayMediaEndpoint.Profile,sink:CarPlayMediaEndpoint.Sink):Boolean {
        val pair = ParcelFileDescriptor.createSocketPair()
        val channel = pair[1].use {
            if (!lifetime.attach { media = pair[0]; target = sink }) {
                Relay.release(pair[0])
                return false
            }
            host.project(profile.width(),profile.height(),profile.fps(),it)
        } ?: run { close(); return false }
        if (!lifetime.attach { control = channel }) {
            Relay.release(channel)
            return false
        }
        if (FileInputStream(channel.fileDescriptor).read() != 1) { close(); return false }
        val output = DataOutputStream(BufferedOutputStream(FileOutputStream(channel.fileDescriptor)))
        if (!lifetime.attach { commands = output }) return false
        Thread({
            try {
                val input = DataInputStream(BufferedInputStream(FileInputStream(pair[0].fileDescriptor),65536))
                var waiting = true
                while (!lifetime.closed) {
                    val frame = Relay.read(input)
                    if (!frame.video) sink.pcm(frame.data,frame.data.size)
                    else if (frame.key || !waiting) {
                        waiting = !sink.video(frame.data,frame.data.size,frame.key,frame.pts,null)
                        if (waiting) requestIdr()
                    }
                }
            } catch (_:Exception) { /* Socket revocation ends the media session. */ }
            finally { finish(failed = true) }
        },"CarPlay-media").start()
        return !lifetime.closed
    }
    private fun command(op:Int, body:DataOutputStream.()->Unit = {}):Boolean {
        val out = commands ?: return false
        if (lifetime.closed) return false
        return try {
            synchronized(out) { out.writeByte(op); out.body(); out.flush() }
            true
        } catch (_:IOException) { finish(failed = true); false }
    }
    override fun activate() = command(Relay.ACTIVATE)
    override fun startPcm() = command(Relay.AUDIO)
    override fun requestIdr() = command(Relay.IDR)
    override fun touch(contacts:List<CarPlayMediaEndpoint.Contact>) = command(Relay.CONTACTS) {
        writeByte(contacts.size)
        contacts.forEach { writeByte(it.slot()); writeFloat(it.x()); writeFloat(it.y()) }
    }
    override fun cancelTouch() { command(Relay.CANCEL) }
    private fun finish(failed: Boolean) = lifetime.finish(failed, release = {
        commands = null
        Relay.release(media)
        Relay.release(control)
    }, notify = { target?.ended() })

    override fun close() = finish(failed = false)
}
