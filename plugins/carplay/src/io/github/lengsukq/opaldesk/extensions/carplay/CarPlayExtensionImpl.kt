package io.github.lengsukq.opaldesk.extensions.carplay

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings
import io.github.lengsukq.opaldesk.extensions.carplay.protocol.CarPlayHostMedia
import io.github.lengsukq.opaldesk.extensions.carplay.protocol.AirPlayPairVerify
import io.github.lengsukq.opaldesk.extensions.carplay.protocol.AirPlayRtspSession
import io.github.lengsukq.opaldesk.extensions.carplay.protocol.CarPlayHostBinding
import android.os.ParcelFileDescriptor
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionProvider
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionSession
import io.github.lengsukq.opaldesk.extensions.carplay.protocol.CarPlayDesktop
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings.*
import java.net.InetAddress
import java.net.InetSocketAddress
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionNetwork
import com.mcarplay.app.airplay.TimingServer
import java.security.PrivateKey
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.BooleanSupplier

/** Fixed experimental DEX entry. A host-issued media capability and pinned peer are mandatory. */
class CarPlayExtensionImpl : CarPlayExtension, ProjectionProvider {
    override fun apiVersion()=3
    override fun create(resources:ProjectionProvider.Resources, profile:ProjectionResources.VideoProfile,
        media:ParcelFileDescriptor, control:ParcelFileDescriptor, settings:Map<String,String>,
        drained:java.util.function.Consumer<ProjectionSession>):ProjectionProvider.Session =
        CarPlayDesktop(resources,profile,media,control,settings,drained)
    override fun beginBluetooth(socket:android.bluetooth.BluetoothSocket,selected:android.bluetooth.BluetoothDevice,initiator:Boolean,
        certificatePin:ByteArray,signatureAlgorithm:String,bluetoothMac:String,deviceName:String,
        onWifi:java.util.function.Consumer<com.mcarplay.app.iap2.Iap2SenderSession.WifiConfiguration>,
        onEndpoint:java.util.function.Consumer<com.mcarplay.app.iap2.Iap2SenderSession.CarPlayEndpoint>)=
        io.github.lengsukq.opaldesk.extensions.carplay.protocol.CarPlayBluetoothLink.begin(socket,selected,initiator,certificatePin,signatureAlgorithm,bluetoothMac,deviceName,onWifi,onEndpoint)
    override fun settings() = PluginSettings(listOf(
        Option("accessory_pin",Kind.INPUT,"高级 · 配件证书 SHA-256（选填）","Advanced · certificate SHA-256 (optional)",
            "留空时首次确认车机身份；有厂商提供的可信指纹时建议填写","Leave blank for first-use confirmation; prefer a vendor-provided trusted pin",
            "",emptyList(),0,95,0),
        Option("accessory_peer",Kind.INPUT,"手动指纹适用车机（蓝牙 MAC）","Manual pin receiver (Bluetooth MAC)",
            "指定车机后不影响其他车辆；旧配置留空仍全局生效","Scope to one receiver; blank preserves legacy global pin behavior","",emptyList(),0,17,0),
        Option("algorithm",Kind.SELECT,"高级 · 配件签名算法","Advanced · accessory signature","自动识别；仅手动指纹模式可覆盖","Automatic; override only with a manual pin",
            "auto",listOf(Choice("auto","自动","Automatic"))+listOf("SHA256withECDSA","SHA384withECDSA","SHA256withRSA").map { Choice(it,it,it) },0,0,0),
        Option("wired_peer",Kind.INPUT,"USB 网络车机地址","Wired receiver address",
            "留空自动识别唯一 USB 网络网关；识别失败可手动填写车机 IP","Leave blank to discover a unique USB gateway; enter the receiver IP if needed","",emptyList(),0,64,0),
        Option("airplay_port",Kind.INPUT,"AirPlay 端口","AirPlay port","优先使用车机声明的端口","Used if no port is announced","5000",emptyList(),0,5,0),
        Option("bitrate",Kind.SLIDER,"视频码率 (Mbps)","Video bitrate (Mbps)","","","6",emptyList(),2,12,1),
        Option("audio",Kind.SWITCH,"桌面应用声音","Desktop audio","","","true",emptyList(),0,0,0),
        Option("touch",Kind.SWITCH,"车机反向控制","Head unit input","","","true",emptyList(),0,0,0)
    ))
    override fun pair(network: ProjectionNetwork, peer: InetAddress, controlPort: Int,
                      localId: ByteArray, localKey: PrivateKey, localPublicKey: ByteArray,
                      code: CharArray, authorized: BooleanSupplier): AirPlayPairVerify.TrustedPeer {
        fun checkAuthorization() = check(authorized.asBoolean && network.isAvailable)
        try {
            checkAuthorization()
            requireEndpoint(network, peer, controlPort)
            val identity = AirPlayPairVerify.Identity(localId, localKey)
            network.openTcp().use { socket ->
                socket.connect(InetSocketAddress(peer, controlPort), 5000)
                AirPlayRtspSession(socket, 5000).use { channel ->
                    checkAuthorization()
                    val candidate = channel.setup(identity, localPublicKey, code)
                    checkAuthorization()
                    channel.verify(identity, candidate)
                    checkAuthorization()
                    return candidate
                }
            }
        } finally {
            code.fill(0.toChar())
        }
    }

    private fun requireEndpoint(network: ProjectionNetwork, peer: InetAddress, port: Int) {
        require(port in 1024..65535 && !peer.isAnyLocalAddress && !peer.isMulticastAddress &&
            peer != network.localAddress())
    }

    override fun open(resources:ProjectionResources,audioUids:Collection<Int>,network:ProjectionNetwork,peer:InetAddress,controlPort:Int,
        localId:ByteArray,localKey:PrivateKey,trustedPeerId:ByteArray,trustedPeerKey:ByteArray,
        authorized:BooleanSupplier,lifecycle:Executor):CarPlayExtension.Session {
        var rtsp:AirPlayRtspSession?=null
        val timing=TimingServer(socketFactory={network.openUdp()},peerAllowed={it==peer})
        val networkAlive=AtomicBoolean(network.isAvailable)
        // No ConnectivityManager binder call on encoder, PCM or HID callbacks.
        val permitted={authorized.asBoolean && networkAlive.get()}
        val watch=Executors.newSingleThreadScheduledExecutor { r -> Thread(r,"carplay-link-watch").apply{isDaemon=true} }
        try {
            check(permitted()){ "host authorization and selected network required" }
            requireEndpoint(network, peer, controlPort)
            val control=network.openTcp()
            control.connect(InetSocketAddress(peer,controlPort),5000)
            rtsp=AirPlayRtspSession(control,5000)
            rtsp.verify(AirPlayPairVerify.Identity(localId,localKey),AirPlayPairVerify.TrustedPeer(trustedPeerId,trustedPeerKey))
            check(permitted()){ "host authorization revoked" }
            val host=CarPlayHostMedia(resources,BooleanSupplier(permitted),audioUids,lifecycle)
            val binding=CarPlayHostBinding(host,rtsp,{network.openTcp()},permitted,lifecycle){watch.shutdownNow();timing.stop();network.close()}
            watch.scheduleWithFixedDelay({
                try{if(!network.isAvailable||!authorized.asBoolean){networkAlive.set(false);binding.close()}}
                catch(_:RuntimeException){networkAlive.set(false);binding.close()}
            },1,1,TimeUnit.SECONDS)
            return object:CarPlayExtension.Session {
                override fun start(deviceId:String,wifiMac:String,name:String,bitrateKbps:Int):Boolean {
                    if(!permitted()||!timing.start()){binding.close();return false}
                    return binding.start(deviceId,wifiMac,name,timing.port,bitrateKbps).also{if(!it)binding.close()}
                }
                override fun startAudio(allowed:BooleanSupplier)=binding.startAudio({network.openUdp()},allowed::getAsBoolean)
                override fun touch(report:ByteArray,descriptor:ByteArray)=binding.touch(report,descriptor)
                override fun isPlaying()=binding.isPlaying()
                override fun projectionGeometry():ProjectionResources.Geometry?=if(binding.isPlaying())resources.geometry() else null
                override fun awaitDrained(millis:Long)=binding.awaitDrained(millis)
                override fun syncAudioUids(){} // This candidate receives a fixed, host-approved UID scope.
                override fun close()=binding.close()
            }
        }catch(e:Exception){try{rtsp?.close()}finally{watch.shutdownNow();timing.stop();network.close();lifecycle.execute{resources.close()}};throw e}
    }
}
