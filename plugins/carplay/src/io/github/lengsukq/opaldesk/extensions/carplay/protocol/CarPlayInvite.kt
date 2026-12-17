package io.github.lengsukq.opaldesk.extensions.carplay.protocol

import android.content.Context
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionTransport
import java.io.*
import java.net.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean

/** An invitation signals receiver readiness only. It cannot replace Pair Verify or change peer. */
internal class CarPlayInvite(private val context:Context, private val network:Network,
                            private val transport:ProjectionTransport) : Closeable {
    private val manager = context.getSystemService(NsdManager::class.java)
    private val server = ServerSocket()
    private val closed = AtomicBoolean()
    private val services = CarPlayServices<NsdServiceInfo>(::resolve)
    private val discovery = object:NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type:String) {}
        override fun onDiscoveryStopped(type:String) {}
        override fun onStartDiscoveryFailed(type:String,code:Int) {}
        override fun onStopDiscoveryFailed(type:String,code:Int) {}
        override fun onServiceLost(info:NsdServiceInfo) { services.lost(info.serviceName) }
        override fun onServiceFound(info:NsdServiceInfo) {
            if (!closed.get()) services.offer(info.serviceName, info)
        }
    }

    @Suppress("DEPRECATION")
    private fun resolve(info: NsdServiceInfo, report: (Int?) -> Unit) {
        manager.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, code: Int) = report(null)
            override fun onServiceResolved(info: NsdServiceInfo) {
                val selectedNetwork = Build.VERSION.SDK_INT < 33 || info.network == network
                val selectedPeer = if (Build.VERSION.SDK_INT >= 34) transport.peer() in info.hostAddresses
                    else info.host == transport.peer()
                report(info.port.takeIf { !closed.get() && selectedNetwork && selectedPeer })
            }
        })
    }
    private val listener = object:NsdManager.RegistrationListener {
        override fun onServiceRegistered(info:NsdServiceInfo) { if (closed.get()) unregister() }
        override fun onServiceUnregistered(info:NsdServiceInfo) {}
        override fun onRegistrationFailed(info:NsdServiceInfo,code:Int) {}
        override fun onUnregistrationFailed(info:NsdServiceInfo,code:Int) {}
    }
    fun start(deviceId:String) {
        server.bind(InetSocketAddress(transport.local(),0),3)
        val service = NsdServiceInfo().apply {
            serviceName = "OpalDesk"
            serviceType = "_carplay-ctrl._tcp"
            this.port = server.localPort
            setAttribute("id",deviceId)
            setAttribute("srcvers","950.7.1")
            if (Build.VERSION.SDK_INT >= 33) setNetwork(this@CarPlayInvite.network)
        }
        runCatching { manager.registerService(service,NsdManager.PROTOCOL_DNS_SD,listener) }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33)
                manager.discoverServices("_airplay._tcp",NsdManager.PROTOCOL_DNS_SD,network,context.mainExecutor,discovery)
            else manager.discoverServices("_airplay._tcp",NsdManager.PROTOCOL_DNS_SD,discovery)
        }
        Thread({
            while (!closed.get()) {
                val client = try { server.accept() } catch (_:IOException) { break }
                runCatching {
                    client.use {
                        if (it.inetAddress != transport.peer()) return@use
                        it.soTimeout = 2500
                        answer(it.getInputStream().buffered(),it.getOutputStream())
                    }
                }
            }
        },"CarPlay-ctrl").start()
    }
    fun port(announced: CompletableFuture<Int>, fallback: String?): Int? =
        services.port(announced, fallback)
    private fun unregister() { runCatching { manager.unregisterService(listener) } }
    override fun close() {
        if (!closed.compareAndSet(false,true)) return
        services.close()
        runCatching { manager.stopServiceDiscovery(discovery) }
        server.close()
        unregister()
    }
    companion object {
        fun answer(input:InputStream,output:OutputStream):Boolean {
            val request = RtspMessageReader().read(input)
            val parts = request.firstLine().split(' ')
            val path = parts.getOrNull(1)?.substringBefore('?').orEmpty()
            val valid = parts.size == 3 && parts[0] == "GET" && parts[2] in setOf("HTTP/1.0","HTTP/1.1") &&
                path.startsWith("/ctrl-int/") && request.body().isEmpty()
            val status = if (valid) "200 OK" else "400 Bad Request"
            output.write("HTTP/1.1 $status\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".toByteArray())
            output.flush()
            return valid && path == "/ctrl-int/1/connect"
        }
    }
}
