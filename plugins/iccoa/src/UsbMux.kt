package io.github.lengsukq.opaldesk.extensions.iccoa

import java.io.*
import java.net.InetAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** AOA demultiplexer. One reader consumes entire USB transfers, never an 8-byte header directly. */
internal class UsbMux(source: InputStream, private val sink: OutputStream) : Closeable {
    private val input = DataInputStream(BufferedInputStream(source, 65536))
    private val stopped = AtomicBoolean()
    private val incoming = mapOf(7236 to 2,4321 to 2,57219 to 1,57229 to 1,57239 to 1,57249 to 1)
    private val outgoing = mapOf(57209 to 7, 15550 to 4)
    private val ports = (incoming.keys + outgoing.keys).associateWith { CompletableFuture<Lane>() }
    private val channels = HashMap<Int,Lane>()
    @Volatile private var writing = 0L

    fun stalled(): Boolean {
        val since = writing
        return since != 0L && System.nanoTime()-since > 5_000_000_000L
    }

    fun run() {
        try {
            for ((port,type) in incoming) negotiate(port,-1,1,type)
            while (!stopped.get()) {
                val id = input.readInt()
                val size = input.readInt()
                require(id in 1..240 && size in 0..1048576)
                val frame = ByteArray(maxOf(8,size))
                input.readFully(frame)
                if (id == 1) {
                    require(size == 10)
                    register(ByteBuffer.wrap(frame))
                } else if (size > 0) {
                    val lane = channels[id] ?: error("Unallocated USB channel")
                    lane.receive(if (size < 8) frame.copyOf(size) else frame)
                }
            }
        } finally { close() }
    }

    fun open(port: Int): Socket {
        val lane = requireNotNull(ports[port])
        // Optional UIBC and auxiliary lanes may never open. close() wakes all waiters.
        return if (port in outgoing || port == 7236 || port == 57219)
            lane.get(15, TimeUnit.SECONDS) else lane.get()
    }

    private fun register(packet: ByteBuffer) {
        val port = packet.int
        val channel = packet.int
        val op = packet.get().toInt()
        val kind = packet.get().toInt()
        val id = when (op) {
            1 -> {
                require(kind == 2 && channel == -1)
                outgoing[port] ?: error("Unknown reverse USB port")
            }
            2 -> {
                require(incoming[port] == kind && channel in 2..240 && channel !in outgoing.values)
                channel
            }
            else -> error("Invalid USB operation")
        }
        val future = ports.getValue(port)
        require(id !in channels && !future.isDone)
        val lane = Lane(id)
        channels[id] = lane
        if (op == 1) negotiate(port,id,2,kind)
        check(future.complete(lane))
    }

    private fun negotiate(port:Int, id:Int, op:Int, kind:Int) {
        val packet = ByteBuffer.allocate(10).putInt(port).putInt(id).put(op.toByte()).put(kind.toByte()).array()
        send(1,packet,0,10)
    }

    private val output = DataOutputStream(sink)
    private fun send(id:Int, bytes:ByteArray, offset:Int, size:Int) = synchronized(output) {
        check(!stopped.get())
        writing = System.nanoTime()
        try {
            output.write(ByteBuffer.allocate(8).putInt(id).putInt(size).array())
            output.write(bytes,offset,size)
            if (size < 8) output.write(ByteArray(8-size))
            output.flush()
        } finally { writing = 0 }
    }

    private inner class Lane(private val id:Int) : Socket() {
        private val packets = ArrayBlockingQueue<ByteArray>(128)
        @Volatile private var timeout = 15000
        @Volatile private var done = false
        private var pending = 0
        @Synchronized fun receive(bytes:ByteArray) {
            if (done) return
            check(pending + bytes.size <= 2097152 && packets.offer(bytes))
            pending += bytes.size
        }
        private val reader = object: InputStream() {
            private var block = ByteArrayInputStream(ByteArray(0))
            override fun read():Int {
                val b = ByteArray(1)
                return if (read(b,0,1) == 1) b[0].toInt() and 255 else -1
            }
            override fun read(b:ByteArray, off:Int, len:Int):Int {
                if (len == 0) return 0
                if (block.available() == 0) {
                    val wait = timeout
                    val bytes = if (wait == 0) packets.take() else
                        packets.poll(wait.toLong(),TimeUnit.MILLISECONDS) ?: throw SocketTimeoutException()
                    if (bytes.isEmpty()) return -1
                    synchronized(this@Lane) { pending -= bytes.size }
                    block = ByteArrayInputStream(bytes)
                }
                return block.read(b,off,len)
            }
        }
        private val writer = object: OutputStream() {
            override fun write(b:Int) = write(byteArrayOf(b.toByte()))
            override fun write(b:ByteArray, off:Int, len:Int) {
                var cursor = 0
                while (cursor < len) {
                    val part = minOf(16384,len-cursor)
                    send(id,b,off+cursor,part)
                    cursor += part
                }
            }
        }
        override fun getInputStream():InputStream = reader
        override fun getOutputStream():OutputStream = writer
        override fun getInetAddress():InetAddress = InetAddress.getByName("127.0.0.1")
        override fun getLocalAddress():InetAddress = inetAddress
        override fun setSoTimeout(value:Int) { timeout = value }
        override fun isClosed() = done
        @Synchronized override fun close() {
            done = true
            packets.clear()
            packets.offer(ByteArray(0))
        }
    }

    override fun close() {
        if (!stopped.compareAndSet(false,true)) return
        for (future in ports.values) {
            if (!future.completeExceptionally(EOFException())) future.thenAccept { it.close() }
        }
        runCatching { input.close() }
        runCatching { sink.close() }
    }
}
