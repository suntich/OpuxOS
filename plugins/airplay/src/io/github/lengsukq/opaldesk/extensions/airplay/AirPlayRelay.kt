package io.github.lengsukq.opaldesk.extensions.airplay

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * Private local socket-pair frame relay between Daemon (AirPlayDesktop) and Helper (AirPlayConnector).
 * Encoded H.264 video and raw PCM audio flow over the local socket pair so media never crosses Binder IPC.
 */
internal object AirPlayRelay {
    const val ACTIVATE = 1
    const val AUDIO = 2
    const val IDR = 3

    // Host API 3 passes dimensions/FPS but not the negotiated bitrate. Carry it only
    // over the private local control pair before the daemon prepares the encoder.
    fun readBitrate(input: DataInputStream, settings: Map<String, String>): Int {
        val negotiated = input.readInt()
        require(negotiated in 500..32_000)
        val ceiling = settings["bitrate"]?.toIntOrNull()?.takeIf { it in 2..32 } ?: 32
        return minOf(negotiated, ceiling * 1000)
    }

    fun receiveTimeout(fd: ParcelFileDescriptor, milliseconds: Long) {
        Os.setsockoptTimeval(fd.fileDescriptor, OsConstants.SOL_SOCKET, OsConstants.SO_RCVTIMEO,
            android.system.StructTimeval.fromMillis(milliseconds))
    }

    class Frame(val video: Boolean, val key: Boolean, val pts: Long, val data: ByteArray) {
        fun write(output: DataOutputStream) {
            output.writeByte(if (!video) 0 else if (key) 2 else 1)
            output.writeLong(pts)
            output.writeInt(data.size)
            output.write(data)
            output.flush()
        }
    }

    fun read(input: DataInputStream): Frame {
        val kind = input.readUnsignedByte()
        require(kind in 0..2) { "Invalid relay frame kind $kind" }
        val pts = input.readLong()
        val size = input.readInt()
        require(pts >= 0 && size in 1..(if (kind == 0) 65536 else 4_194_304)) {
            "Invalid relay frame size=$size pts=$pts"
        }
        val data = ByteArray(size)
        input.readFully(data)
        return Frame(kind != 0, kind == 2, pts, data)
    }

    fun release(fd: ParcelFileDescriptor?) {
        if (fd == null) return
        runCatching { Os.shutdown(fd.fileDescriptor, OsConstants.SHUT_RDWR) }
        runCatching { fd.close() }
    }
}

internal interface AirPlayMediaSink {
    fun onVideo(data: ByteArray, length: Int, keyFrame: Boolean, ptsUs: Long): Boolean
    fun onPcm(samples: ByteArray, length: Int): Boolean
    fun onEnded()
}

/** Helper-side relay client that borrows the Daemon virtual display via host.project(). */
internal class AirPlayRemoteDesktop(private val host: ProjectionConnector.Host) : Closeable {
    @Volatile private var closed = false
    @Volatile private var target: AirPlayMediaSink? = null
    @Volatile private var media: ParcelFileDescriptor? = null
    @Volatile private var control: ParcelFileDescriptor? = null
    @Volatile private var commands: DataOutputStream? = null

    fun prepare(profile: AirPlayVideoProfile, sink: AirPlayMediaSink): Boolean {
        val pair = ParcelFileDescriptor.createSocketPair()
        val channel = pair[1].use { remoteMedia ->
            synchronized(this) {
                if (closed) {
                    AirPlayRelay.release(pair[0])
                    return false
                }
                media = pair[0]
                target = sink
            }
            host.project(profile.width, profile.height, profile.fps, remoteMedia)
        } ?: run {
            close()
            return false
        }
        synchronized(this) {
            if (closed) {
                AirPlayRelay.release(channel)
                return false
            }
            control = channel
        }
        val output = DataOutputStream(BufferedOutputStream(FileOutputStream(channel.fileDescriptor)))
        output.writeInt(profile.bitrateKbps)
        output.flush()
        AirPlayRelay.receiveTimeout(channel, 15_000)
        if (FileInputStream(channel.fileDescriptor).read() != 1) {
            close()
            return false
        }
        AirPlayRelay.receiveTimeout(channel, 0)
        synchronized(this) {
            if (closed) return false
            commands = output
        }
        Thread({
            try {
                val input = DataInputStream(BufferedInputStream(FileInputStream(pair[0].fileDescriptor), 65_536))
                var waitingForKey = true
                while (!closed) {
                    val frame = AirPlayRelay.read(input)
                    if (!frame.video) {
                        sink.onPcm(frame.data, frame.data.size)
                    } else if (frame.key || !waitingForKey) {
                        waitingForKey = !sink.onVideo(frame.data, frame.data.size, frame.key, frame.pts)
                        if (waitingForKey) requestIdr()
                    }
                }
            } catch (_: Exception) {
                // Control or media socket EOF ends session
            } finally {
                finish(notifyEnded = true)
            }
        }, "airplay-relay-rx").start()
        return !closed
    }

    fun activate(): Boolean = sendCommand(AirPlayRelay.ACTIVATE)
    fun startAudio(): Boolean = sendCommand(AirPlayRelay.AUDIO)
    fun requestIdr(): Boolean = sendCommand(AirPlayRelay.IDR)

    private fun sendCommand(op: Int): Boolean {
        val out = commands ?: return false
        if (closed) return false
        return try {
            synchronized(out) {
                out.writeByte(op)
                out.flush()
            }
            true
        } catch (_: IOException) {
            finish(notifyEnded = true)
            false
        }
    }

    private fun finish(notifyEnded: Boolean) {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        try {
            commands = null
            AirPlayRelay.release(media)
            AirPlayRelay.release(control)
        } finally {
            if (notifyEnded) target?.onEnded()
        }
    }

    override fun close() = finish(notifyEnded = false)
}
