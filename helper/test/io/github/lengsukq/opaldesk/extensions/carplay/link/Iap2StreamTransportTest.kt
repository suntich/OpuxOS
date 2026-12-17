package io.github.lengsukq.opaldesk.extensions.carplay.link

import com.mcarplay.app.transport.Iap2LinkChannel
import com.mcarplay.app.transport.StreamDuplexStream

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import org.junit.Assert.*
import org.junit.Test

class Iap2StreamTransportTest {
    @Test fun linkAndControlDataAcrossRealTcpStreams() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
            listener.soTimeout = 5000
            Socket(InetAddress.getLoopbackAddress(), listener.localPort).use { a ->
                listener.accept().use { b ->
                    Iap2LinkChannel(StreamDuplexStream(a.getInputStream(), a.getOutputStream()) { a.close() }).use { left ->
                        Iap2LinkChannel(StreamDuplexStream(b.getInputStream(), b.getOutputStream()) { b.close() }).use { right ->
                            assertTrue(left.awaitReady(5000)); assertTrue(right.awaitReady(5000))
                            assertTrue(left.sendControl(byteArrayOf(1,2,3)))
                            assertArrayEquals(byteArrayOf(1,2,3), right.recvControl(5000))
                            assertTrue(right.sendControl(byteArrayOf(4,5)))
                            assertArrayEquals(byteArrayOf(4,5), left.recvControl(5000))
                            left.close(); assertFalse(left.sendControl(byteArrayOf(1)))
                        }
                    }
                }
            }
        }
    }
}
