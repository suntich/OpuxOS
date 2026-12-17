package io.github.lengsukq.opaldesk.extensions.carplay.protocol

import com.mcarplay.app.airplay.BinaryPlist
import com.mcarplay.app.airplay.StreamFrameCipher
import com.mcarplay.app.video.ExternalVideoFrame
import com.mcarplay.app.video.ExternalVideoSource
import com.mcarplay.app.video.VideoSender
import java.io.IOException
import java.net.Socket
import java.net.DatagramSocket
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Integration of upstream AirPlay SETUP/RECORD shapes and VideoSender.
 * Caller supplies the authenticated RTSP channel, timing service and selected-network socket factory.
 * The host owns the desktop and encoder. Verified reports are forwarded to the input adapter.
 */
class AirPlayVideoSession(
    private val rtsp: AirPlayRtspSession,
    private val dataSocketFactory: () -> Socket,
    private val source: ExternalVideoSource,
    private val screenAllowed: () -> Boolean,
    private val onEnded: () -> Unit = {},
    private val onReport: (ByteArray,ByteArray) -> Unit = { _,_ -> },
) : AutoCloseable {
    data class Display(val uuid: String, val width: Int, val height: Int, val fps: Int)
    private val closed = AtomicBoolean()
    private val events = AtomicReference<AirPlayEvents?>()
    @Volatile private var hid:VerifiedHid? = null
    internal fun knownDescriptor(bytes:ByteArray) = hid?.known(bytes) == true
    private val sender = AtomicReference<VideoSender?>()
    private val audio = AtomicReference<ExternalPcmSender?>()
    private var audioAttempted=false
    private var audioFormats:List<*> = emptyList<Any>()
    private var negotiated: Display? = null
    private var attempted = false
    @Volatile private var active = false
    private val frameLock=Any()
    private var waitingForIdr = true
    private val headers = mapOf("Content-Type" to "application/x-apple-binary-plist")

    private fun request(method: String, path: String, fields: Map<String, Any?>): Map<*, *> {
        val response = rtsp.request(method, path, headers, BinaryPlist.encode(fields))
        return if (response.body().isEmpty()) emptyMap<String,Any?>() else
            BinaryPlist.parse(response.body()) as? Map<*, *> ?: throw IOException("invalid session response")
    }
    private fun port(value: Any?): Int = (value as? Long)?.takeIf { it in 1..65535 }?.toInt()
        ?: throw IOException("invalid receiver port")
    private fun dimension(value: Any?): Int = (value as? Long)?.takeIf { it in 2..4096 && it % 2 == 0L }?.toInt()
        ?: throw IOException("unsupported display dimension")

    /** The host configures its existing H.264 encoder to this exact negotiated size, no second encoder. */
    @Synchronized fun prepare(deviceId: String, wifiMac: String, name: String, timingPort: Int): Display {
        check(!attempted && !closed.get()); attempted = true
        try {
            require(listOf(deviceId,wifiMac).all { it.matches(Regex("[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}")) && it !in setOf("00:00:00:00:00:00","02:00:00:00:00:00") })
            require(name.isNotBlank() && name.length <= 80 && timingPort in 1..65535)
            // Same request shape as upstream buildSessionSetupBody, without unsupported capabilities or false device identity.
            val setup = request("SETUP", "/setup", linkedMapOf("deviceID" to deviceId,"macAddress" to wifiMac,
                "name" to name,"model" to "OpalDesk","osName" to "Android","timingPort" to timingPort.toLong(),
                "sessionUUID" to UUID.randomUUID().toString(),"sessionCorrelationUUID" to UUID.randomUUID().toString(),
                "statsCollectionEnabled" to false,"updateSessionRequest" to false,"keepAliveLowPower" to false,
                "features" to listOf("videoPlayback","sessionManagement")))
            val info = request("GET", "/info", emptyMap())
            val verified = VerifiedHid(info)
            hid = verified
            val eventPort = setup["eventPort"]
            if (eventPort != null && eventPort != 0L) {
                val socket = dataSocketFactory()
                try {
                    socket.connect(java.net.InetSocketAddress(rtsp.peerAddress(),port(eventPort)),5000)
                    socket.tcpNoDelay = true
                    socket.keepAlive = true
                    val keys = rtsp.claimEventKeys()
                    val lane = try {
                        AirPlayEvents(socket,keys[0],keys[1],{ command ->
                            if (active && !closed.get() && screenAllowed()) verified.dispatch(command,onReport)
                        },::close)
                    } finally { keys.forEach { it.fill(0) } }
                    events.set(lane)
                    if (closed.get()) { lane.close(); throw IOException("Session ended") }
                    lane.start()
                } catch (e:Exception) { socket.close(); throw e }
            }
            audioFormats=(info["audioFormats"] as? List<*>)?.take(64) ?: emptyList<Any>()
            val display = (info["displays"] as? List<*>)?.firstOrNull() as? Map<*, *> ?: throw IOException("missing receiver display")
            val uuid = when(val value=display["uuid"] ?: display["UUID"] ?: display["displayUUID"]){
                is String -> value
                is Long -> value.toString()
                else -> throw IOException("missing receiver display identity")
            }
            if(uuid.isBlank() || uuid.length>128)throw IOException("invalid display identity")
            val width=dimension(display["widthPixels"]);val height=dimension(display["heightPixels"])
            if(width.toLong()*height>1920L*1080L)throw IOException("display exceeds initial host budget")
            val maxFps=(display["maxFPS"] as? Long)?.takeIf{it in 1..120} ?: 30L
            return Display(uuid,width,height,minOf(30L,maxFps).toInt()).also { negotiated=it }
        }catch(e:Exception){close();throw e}
    }

    /** Activate after explicit host/receiver screen permission. Key material is unique per stream. */
    @Synchronized fun start(): Boolean {
        val display=negotiated ?: return false
        if(closed.get() || !screenAllowed())return false
        if(active)return true
        try {
            request("RECORD","/",emptyMap())
            val id=SecureRandom().nextLong() and Long.MAX_VALUE or 1L
            val result=request("SETUP","/",linkedMapOf("streams" to listOf(linkedMapOf("type" to 110L,
                "streamConnectionID" to id,"uuid" to display.uuid,"latencyMs" to 25L))))
            val stream=(result["streams"] as? List<*>)?.singleOrNull() as? Map<*, *> ?: throw IOException("missing screen stream")
            if(stream["type"] != null && stream["type"] != 110L)throw IOException("wrong stream type")
            val key=rtsp.claimStreamKey(id)
            val video=VideoSender(rtsp.peerAddress().hostAddress ?: throw IOException("missing peer address"),port(stream["dataPort"]),
                StreamFrameCipher.ChaCha(key),display.width,display.height,display.fps,log={},
                externalVideoSource=source,receiverMaxFps=display.fps,phoneOwnsScreen={ !closed.get() && screenAllowed() },
                onEnded={ close() },dataSocketFactory=dataSocketFactory,allowExternalTranscode=false,
                uptimeMs={System.nanoTime()/1_000_000L})
            if(!sender.compareAndSet(null,video) || closed.get() || !video.start { throw IllegalStateException("host must own encoder") }){
                video.stop();close();return false
            }
            if(closed.get() || !screenAllowed()){close();return false}
            active=true;source.requestKeyFrame();return !closed.get()
        }catch(e:Exception){close();throw e}
    }

    /** Borrowed frame bytes are copied before queueing. Never block the encoder on network I/O. */
    fun submitFrame(data: ByteArray,length: Int,keyFrame: Boolean,timestampUs: Long,sps: ByteArray?=null,pps: ByteArray?=null): Boolean = synchronized(frameLock) {
        if(closed.get() || !active || !screenAllowed()) {waitingForIdr=true;return false}
        if(length !in 1..minOf(data.size,4*1024*1024) || timestampUs<0 || (sps?.size?:0)>65535 || (pps?.size?:0)>65535) {waitingForIdr=true;return false}
        if(waitingForIdr && !keyFrame)return false
        val video=sender.get() ?: return false
        val accepted=video.submitExternalFrame(ExternalVideoFrame(data.copyOf(length),keyFrame,timestampUs,sps?.clone(),pps?.clone()))
        waitingForIdr=!accepted
        accepted
    }
    fun requestKeyFrame(): Boolean = !closed.get() && source.requestKeyFrame()

    /** Optional host PCM stream, negotiated only from the peer's declared type-100 profiles. */
    @Synchronized fun startAudio(sampleRate:Int, socketFactory:()->DatagramSocket, audioAllowed:()->Boolean):Boolean {
        if(closed.get()||!active||audioAttempted||!audioAllowed())return false
        val format=when(sampleRate){48000->1L shl 15;44100->1L shl 11;else->return false}
        val profile=audioFormats.filterIsInstance<Map<*,*>>().firstOrNull { row ->
            row["type"]==100L && row["audioType"] in listOf("media","default","compatibility") &&
                ((row["audioOutputFormats"] as? Long ?: 0L) and format)!=0L
        } ?: return false
        audioAttempted=true
        try {
            val id=SecureRandom().nextLong() and Long.MAX_VALUE or 1L
            val host=rtsp.peerAddress().hostAddress ?: throw IOException("missing peer address")
            val address=if(host.contains(':')) "[${host.replace("%","%25")}]" else host
            val target="rtsp://$address:${rtsp.peerPort()}/"
            val result=request("SETUP",target,mapOf("streams" to listOf(mapOf("type" to 100L,"streamConnectionID" to id,
                "audioFormat" to format,"audioType" to profile["audioType"],"audioLatencyMs" to 250L,
                "input" to false,"supportsRTPPacketRedundancy" to false,"supportsHighAccuracyTimestamps" to false,"spf" to 352L))))
            val stream=(result["streams"] as? List<*>)?.filterIsInstance<Map<*,*>>()?.singleOrNull{it["type"]==100L}
                ?: throw IOException("missing audio stream")
            val key=rtsp.claimStreamKey(id)
            val pcm=try{ExternalPcmSender(rtsp.peerAddress(),port(stream["dataPort"]),port(stream["controlPort"]),sampleRate,key,socketFactory,
                { !closed.get() && audioAllowed() },{ close() })}finally{key.fill(0)}
            if(!audio.compareAndSet(null,pcm)||closed.get()||!pcm.start()){pcm.close();close();return false}
            return true
        }catch(e:Exception){close();throw e}
    }
    fun submitPcm(pcm:ByteArray,length:Int):Boolean = !closed.get() && (audio.get()?.submit(pcm,length) ?: false)

    override fun close(){
        if(!closed.compareAndSet(false,true))return
        // Socket close first prevents control reads from blocking cancellation.
        active=false
        hid = null
        try {
            runCatching { events.getAndSet(null)?.close() }
            runCatching { rtsp.close() }
            runCatching { audio.getAndSet(null)?.close() }
            sender.getAndSet(null)?.stop()
        } finally { onEnded() }
    }
}
