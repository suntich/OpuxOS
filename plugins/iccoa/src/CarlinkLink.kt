package io.github.lengsukq.opaldesk.extensions.iccoa

import java.io.Closeable
import java.net.*
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionTransport

/** Port semantics belong to Carlink. No global routing or wildcard listeners. */
internal interface CarlinkLink : Closeable {
    val usb: Boolean
    val local: String
    fun connect(port: Int): Socket
    fun listen(port: Int): () -> Socket
    fun stalled(): Boolean = false
}

internal class WifiLink(private val transport:ProjectionTransport) : CarlinkLink {
    override val usb = false
    override val local = transport.localAddress()
    override fun connect(port:Int) = transport.connect(port)
    override fun listen(port:Int) = transport.listen(port)::accept
    override fun close() = transport.close()
}

internal class UsbLink(private val mux: UsbMux) : CarlinkLink {
    override val usb = true
    override val local = "127.0.0.1"
    override fun connect(port:Int) = mux.open(port)
    override fun listen(port:Int): () -> Socket = { mux.open(port).apply { soTimeout = 0 } }
    override fun stalled() = mux.stalled()
    override fun close() = mux.close()
}

/** Only publish listeners after the peer has proved possession of the pairing secret. */
internal fun authenticate(link: CarlinkLink, auth:IccoaAuth, bind:(IccoaControl.Cipher) -> Unit) {
    link.connect(57209).let { socket ->
        val output = socket.getOutputStream()
        output.write(IccoaControl.frame(3,1,1,auth.request(),1))
        output.flush()
        val response = IccoaControl.read(socket.getInputStream())
        if (response.category != 3 || response.format != 1) {
            throw IccoaHandshakeException(IccoaHandshakeException.Reason.RESPONSE_LANE)
        }
        val cipher = auth.accept(response.body)
        bind(cipher)
        output.write(IccoaControl.frame(3,3,0,auth.confirm(cipher,link.local),2))
        output.flush()
    }
}
