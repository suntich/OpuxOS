package io.github.lengsukq.opaldesk.extensions.carplay.protocol

import com.mcarplay.app.airplay.BinaryPlist
import java.net.*
import java.util.concurrent.*
import org.junit.Assert.*
import org.junit.Test

class AirPlayEventsTest {
    @Test fun fragmentedCommandsAreAuthenticatedAndAcknowledgedOnce() {
        val read = ByteArray(32) { it.toByte() }
        val write = ByteArray(32) { (255-it).toByte() }
        val commands = LinkedBlockingQueue<Map<*,*>>()
        val ended = CountDownLatch(1)
        val loop = InetAddress.getLoopbackAddress()
        ServerSocket(0,1,loop).use { server ->
            Socket(loop,server.localPort).use { phone ->
                server.accept().use { car ->
                    car.soTimeout = 2500
                    AirPlayEvents(phone,read,write,commands::add,ended::countDown).use { events ->
                        events.start()
                        val payload = BinaryPlist.encode(mapOf("type" to "hidSendReport",
                            "params" to mapOf("uuid" to "0","hidReport" to byteArrayOf(1,2,3,4,5))))
                        val msg = ("RTSP/1.0 200 OK\r\nCSeq: 6\r\n\r\n" +
                            "POST /command RTSP/1.0\r\nCSeq: 7\r\nContent-Length: ${payload.size}\r\n\r\n").toByteArray() + payload
                        AirPlayControlRecords.Writer(read).use { encoder ->
                            encoder.write(car.getOutputStream(),msg.copyOfRange(0,50))
                            encoder.write(car.getOutputStream(),msg.copyOfRange(50,msg.size))
                        }
                        AirPlayControlRecords.Reader(write).use { decoder ->
                            val ack = decoder.read(car.getInputStream()).decodeToString()
                            assertTrue(ack.contains("CSeq: 7\r\n"))
                        }
                        assertEquals("hidSendReport",commands.poll(2,TimeUnit.SECONDS)?.get("type"))
                        AirPlayControlRecords.Writer(write).use { it.write(car.getOutputStream(),msg) }
                        assertTrue(ended.await(2,TimeUnit.SECONDS))
                        assertTrue(commands.isEmpty())
                    }
                }
            }
        }
    }
}
