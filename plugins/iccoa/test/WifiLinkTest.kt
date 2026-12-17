package io.github.lengsukq.opaldesk.extensions.iccoa

import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.net.*
import java.util.concurrent.*

class WifiLinkTest {
    @Test fun selectedInterfaceAndAuthenticatedPeerCarryEncryptedControl() {
        val local = InetAddress.getByName("127.0.0.1")
        val peer = InetAddress.getByName("127.0.0.2")
        // Both endpoints use loopback, so this also works on macOS without alias configuration.
        val car = ServerSocket(0,1,local)
        val pool = Executors.newSingleThreadExecutor()
        val answer = pool.submit<Boolean> {
            car.accept().use { server ->
                server.soTimeout = 3000
                val req = IccoaControl.read(server.getInputStream())
                val reply = IccoaAuthTest().response(req.body)
                server.getOutputStream().write(IccoaControl.frame(3,2,2,reply.bytes,1))
                val ack = IccoaControl.read(server.getInputStream())
                val address = IccoaControl.Cipher(reply.key).decrypt(IccoaControl.Fields(ack.body).bytes(1))
                address.decodeToString() == "127.0.0.1:0"
            }
        }
        val sockets = mutableListOf<Socket>()
        val link = WifiLink(io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionTransport(local,peer) {
            object:Socket() {
                override fun connect(endpoint:SocketAddress,timeout:Int) {
                    require((endpoint as InetSocketAddress).address == peer && endpoint.port == 57209)
                    super.connect(InetSocketAddress(local,car.localPort),timeout)
                }
            }.also { sockets.add(it) }
        })
        try {
            var bound = false
            authenticate(link,IccoaAuth("012345","phone","test")) { bound = true }
            assertTrue(bound)
            assertTrue(answer.get(3,TimeUnit.SECONDS))
            assertEquals(local,sockets.single().localAddress)
            link.close()
            assertTrue(sockets.single().isClosed)
            assertThrows(IOException::class.java) { link.connect(57209) }
        } finally {
            link.close()
            car.close()
            pool.shutdownNow()
        }
    }
}
