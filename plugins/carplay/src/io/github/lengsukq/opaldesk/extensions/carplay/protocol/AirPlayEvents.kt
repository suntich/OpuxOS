package io.github.lengsukq.opaldesk.extensions.carplay.protocol

import com.mcarplay.app.airplay.BinaryPlist
import com.mcarplay.app.input.TouchReports
import java.io.*
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/** Descriptors come only from the verified receiver's /info response, never from a report. */
internal class VerifiedHid(info: Map<*, *>) {
    private val bindings = mutableMapOf<String,ByteArray>()
    private fun id(value:Any?):String? = when (value) {
        is String -> value.takeIf { it.length in 1..128 && it.isNotBlank() }
        is Long -> value.toString()
        else -> null
    }
    init {
        val devices = info["hidDevices"] as? List<*> ?: emptyList<Any>()
        require(devices.size <= 64)
        val seen = mutableSetOf<String>()
        for (entry in devices) {
            val hid = entry as? Map<*,*> ?: continue
            val uuid = id(hid["uuid"]) ?: continue
            require(seen.add(uuid)) { "Ambiguous HID device" }
            val descriptor = hid["hidDescriptor"] as? ByteArray ?: continue
            if (descriptor.size in 1..4096 && TouchReports.formatFromDescriptor(descriptor) != null &&
                TouchReports.coordinateRange(descriptor)?.isValid == true) bindings[uuid] = descriptor.clone()
        }
    }
    fun known(descriptor:ByteArray) = bindings.values.any { it.contentEquals(descriptor) }
    fun dispatch(command:Map<*,*>, onReport:(ByteArray,ByteArray)->Unit) {
        if (command["type"] != "hidSendReport") return
        val params = command["params"] as? Map<*,*> ?: return
        val descriptor = bindings[id(params["uuid"])] ?: return
        val data = params["hidReport"] as? ByteArray ?: return
        if (data.size <= 4096) onReport(data,descriptor.clone())
    }
}

/** Event records use independent reverse-direction keys and counters. Socket close interrupts idle reads. */
internal class AirPlayEvents(
    private val socket:Socket, readKey:ByteArray, writeKey:ByteArray,
    private val onCommand:(Map<*,*>)->Unit, private val ended:()->Unit
) : Closeable {
    private val closed = AtomicBoolean()
    private val reader = AirPlayControlRecords.Reader(readKey)
    private val writer = AirPlayControlRecords.Writer(writeKey)
    fun start() {
        Thread({
            try {
                val raw = BufferedInputStream(socket.getInputStream())
                val input = object:InputStream() {
                    private var bytes = ByteArrayInputStream(byteArrayOf())
                    override fun read():Int {
                        if (bytes.available() == 0) bytes = ByteArrayInputStream(reader.read(raw) ?: return -1)
                        return bytes.read()
                    }
                }
                val parser = RtspMessageReader()
                while (!closed.get()) {
                    val message = parser.read(input)
                    val line = message.firstLine()
                    if (line.startsWith("RTSP/") || line.startsWith("HTTP/")) continue
                    val tokens = line.split(' ')
                    require(tokens.size == 3 && tokens[1].startsWith('/'))
                    val seq = requireNotNull(message.headers()["cseq"])
                    require(seq.matches(Regex("[0-9]{1,10}")))
                    writer.write(socket.getOutputStream(),
                        "RTSP/1.0 200 OK\r\nCSeq: $seq\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    if (!closed.get() && tokens[1] == "/command" && message.body().isNotEmpty()) {
                        val command = BinaryPlist.parse(message.body()) as? Map<*,*> ?: continue
                        onCommand(command)
                    }
                }
            } catch (_:Exception) { /* A broken or unauthenticated event lane ends the session. */ }
            finally { if (!closed.get()) { close(); ended() } }
        },"CarPlay-events").apply { isDaemon=true; start() }
    }

    override fun close() {
        if (!closed.compareAndSet(false,true)) return
        try { socket.close() } finally { reader.close(); writer.close() }
    }
}
