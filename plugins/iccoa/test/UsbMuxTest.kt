package io.github.lengsukq.opaldesk.extensions.iccoa

import java.io.*
import java.net.*
import java.nio.ByteBuffer
import java.util.concurrent.*
import org.junit.Assert.*
import org.junit.Test

class UsbMuxTest {
    @Test fun accessoryNegotiatesAuthenticatedControlMediaAndInput() {
        val pool = Executors.newCachedThreadPool()
        val listener = ServerSocket(0,1,InetAddress.getLoopbackAddress())
        val car = Socket(listener.inetAddress,listener.localPort).apply { soTimeout=4500 }
        val phone = listener.accept()
        listener.close()
        val mux = UsbMux(phone.getInputStream(),phone.getOutputStream())
        val received = LinkedBlockingQueue<CarTouch>()
        val errors = LinkedBlockingQueue<String>()
        val session = CarlinkSession(UsbLink(mux),object:CarlinkSession.Media {
            override fun start(config:IccoaVideoConfig,rtp:Socket):Boolean {
                check(config.width == 1280 && config.height == 720)
                val output = BufferedOutputStream(rtp.getOutputStream(),16384)
                val writer = IccoaTsMuxer(output)
                writer.video(byteArrayOf(0,0,0,1,0x65,1),true,1000)
                writer.audio(byteArrayOf(1,2,3),2000)
                return true
            }
            override fun idr() {}
            override fun pause() {}
            override fun resume() {}
            override fun cancel() {}
            override fun touch(event:CarTouch) { received.add(event) }
            override fun key(code:Int) {}
        },errors::add)
        val wire = DataInputStream(car.getInputStream())
        val send = DataOutputStream(car.getOutputStream())
        fun packet(id:Int,bytes:ByteArray) {
            send.writeInt(id)
            send.writeInt(bytes.size)
            send.write(bytes.copyOf(maxOf(bytes.size,8)))
            send.flush()
        }
        fun read(id:Int):ByteArray {
            while (true) {
                val actual = wire.readInt()
                val n = wire.readInt()
                require(n in 1..65536)
                val bytes = ByteArray(maxOf(n,8)).also { wire.readFully(it) }.copyOf(n)
                if (actual == id) return bytes
                check(actual == 2) { "Unexpected channel $actual" }
            }
        }
        try {
            pool.submit { mux.run() }
            val secret = usbSecret("010203040506;00000000;Car;AQIDBAUG;1.2;0000")
            val started = pool.submit { session.start(IccoaAuth(secret,"device","test",usb=true)) {} }
            val channels = mapOf(57219 to 2,7236 to 3,4321 to 5,57229 to 6,57239 to 8,57249 to 9)
            repeat(6) {
                val msg = ByteBuffer.wrap(read(1))
                val port = msg.getInt(0)
                assertEquals(-1,msg.getInt(4))
                packet(1,msg.putInt(4,channels.getValue(port)).put(8,2).array())
            }
            for ((port,id) in listOf(15550 to 4,57209 to 7)) {
                packet(1,ByteBuffer.allocate(10).putInt(port).putInt(-1).put(1).put(2).array())
                assertEquals(id,ByteBuffer.wrap(read(1)).getInt(4))
            }
            val request = IccoaControl.read(read(7).inputStream())
            val response = IccoaAuthTest().response(request.body,pin=secret)
            val reply = IccoaControl.frame(3,2,2,response.bytes,1)
            packet(7,reply.copyOfRange(0,3)) // short USB payload padding must not leak into AUTH
            packet(7,reply.copyOfRange(3,reply.size))
            val confirm = IccoaControl.read(read(7).inputStream())
            val cipher = IccoaControl.Cipher(response.key)
            assertEquals("127.0.0.1:0",cipher.decrypt(IccoaControl.Fields(confirm.body).bytes(1)).decodeToString())
            started.get(3,TimeUnit.SECONDS)

            // The phone writes RTSP headers and bodies separately. Reassemble by Content-Length.
            fun rtsp():IccoaRtsp.Message {
                val header = read(3)
                val size = Regex("Content-Length: ([0-9]+)",RegexOption.IGNORE_CASE)
                    .find(header.decodeToString())?.groupValues?.get(1)?.toInt() ?: 0
                val bytes = if (size > 0 && header.decodeToString().endsWith("\r\n\r\n")) header + read(3) else header
                return IccoaRtsp.read(DataInputStream(bytes.inputStream()))
            }
            fun respond(message:IccoaRtsp.Message,body:String="") {
                packet(3,"RTSP/1.0 200 OK\r\nCSeq: ${message.headers["cseq"]}\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray())
            }
            respond(rtsp())
            packet(3,"OPTIONS * RTSP/1.0\r\nCSeq: 20\r\n\r\n".toByteArray())
            rtsp()
            respond(rtsp(),"wfd_car_display_mode: display=1280:720;dpi=240;fps=30\r\n")
            val setup = rtsp()
            assertTrue(setup.body.contains("15550"))
            assertTrue(setup.body.contains("uibc_encrypted=false"))
            respond(setup)
            respond(rtsp())
            packet(3,"SETUP / RTSP/1.0\r\nCSeq: 21\r\nTransport: RTP/AVP/TCP;unicast\r\n\r\n".toByteArray())
            rtsp()
            packet(3,"PLAY / RTSP/1.0\r\nCSeq: 22\r\n\r\n".toByteArray())
            rtsp()
            repeat(2) {
                val rtp = read(4)
                assertEquals(33,rtp[3].toInt() and 127)
                assertEquals(0x47,rtp[14].toInt())
            }
            packet(5,cipher.encrypt("""{"type":1,"action":0,"x0":123,"y0":45}""".toByteArray()))
            assertEquals(CarTouch(0,123,45,-1,-1,0),received.poll(2,TimeUnit.SECONDS))
            packet(5,cipher.encrypt("""{"type":1,"action":1,"count":0}""".toByteArray()))
            assertEquals(CarTouch(1,123,45,-1,-1,0),received.poll(2,TimeUnit.SECONDS))
            assertTrue(errors.toString(),errors.isEmpty())
        } finally {
            car.close()
            session.close()
            phone.close()
            pool.shutdownNow()
        }
    }

    @Test fun malformedLengthAndUnknownChannelsFailClosed() {
        for ((id,size) in listOf(0 to 1,1 to -1,2 to 1048577,240 to 3)) {
            val frame = ByteBuffer.allocate(16).putInt(id).putInt(size).array()
            val mux = UsbMux(frame.inputStream(),ByteArrayOutputStream())
            assertThrows(RuntimeException::class.java) { mux.run() }
            assertThrows(ExecutionException::class.java) { mux.open(57209) }
        }
    }
}
