package io.github.lengsukq.opaldesk.extensions.carplay.protocol

import com.mcarplay.app.airplay.AirPlayCrypto
import com.mcarplay.app.airplay.BinaryPlist
import com.mcarplay.app.video.ExternalVideoSource
import java.io.*
import java.net.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class AirPlayVideoSessionTest {
    private fun response(seq:String,body:ByteArray):ByteArray =
        "RTSP/1.0 200 OK\r\nCSeq: $seq\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray(Charsets.US_ASCII)+body
    private fun readExact(input:InputStream,count:Int):ByteArray {
        require(count in 0..4194304)
        return input.readNBytes(count).also { if(it.size!=count)throw EOFException() }
    }
    @Test fun verifiedSetupRecordAndActualUpstreamEncryptedVideoAndAudio() = exercise(false)
    @Test fun hostEndpointCallbacksFeedActualEncryptedMedia() = exercise(true)
    private fun exercise(useHost:Boolean) {
        val loop=InetAddress.getLoopbackAddress();val pool=Executors.newSingleThreadExecutor()
        val identity=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();val peer=AirPlayPairVerifyTest.Peer(identity)
        val requests=AtomicInteger();val allowed=AtomicBoolean(false);val ended=AtomicInteger()
        val sps=byteArrayOf(0x67,0x42,0,0x1f);val pps=byteArrayOf(0x68,0xce.toByte(),6,0xe2.toByte());val nal=byteArrayOf(0x65,0x37)
        val frame=listOf(sps,pps,nal).fold(ByteArray(0)){a,b->a+byteArrayOf(0,0,0,1)+b}
        try {
            ServerSocket(0,1,loop).use { control -> ServerSocket(0,1,loop).use { media ->
            DatagramSocket(0,loop).use { audioData -> DatagramSocket(0,loop).use { audioSync ->
                control.soTimeout=5000;media.soTimeout=5000
                audioData.soTimeout=5000;audioSync.soTimeout=5000
                val task=pool.submit<Unit> {
                    control.accept().use { socket ->
                        socket.soTimeout=5000;val wire=BufferedInputStream(socket.getInputStream());val output=socket.getOutputStream();val parser=RtspMessageReader()
                        repeat(2) { val msg=parser.read(wire);output.write(response(msg.headers()["cseq"]!!,peer.exchange(msg.body())));output.flush() }
                        AirPlayControlRecords.Reader(AirPlayPairVerify.derive(peer.secret,"Control-Salt","Control-Write-Encryption-Key")).use { read ->
                            AirPlayControlRecords.Writer(AirPlayPairVerify.derive(peer.secret,"Control-Salt","Control-Read-Encryption-Key")).use { write ->
                                val clear=object:InputStream(){var data=ByteArray(0);var offset=0
                                    override fun read():Int { if(offset==data.size){data=read.read(wire)?:return -1;offset=0};return data[offset++].toInt() and 255 }
                                }
                                fun respond(method:String,body:Map<String,Any?>):RtspMessageReader.Message {
                                    val msg=parser.read(clear);assertEquals(method,msg.firstLine());write.write(output,response(msg.headers()["cseq"]!!,BinaryPlist.encode(body)));return msg
                                }
                                respond("SETUP /setup RTSP/1.0",emptyMap())
                                respond("GET /info RTSP/1.0",mapOf("displays" to listOf(mapOf("uuid" to "lab-display","widthPixels" to 1280L,"heightPixels" to 720L,"maxFPS" to 30L)),
                                    "audioFormats" to listOf(mapOf("type" to 100L,"audioType" to "media","audioOutputFormats" to (1L shl 15)))))
                                respond("RECORD / RTSP/1.0",emptyMap())
                                val setup=respond("SETUP / RTSP/1.0",mapOf("streams" to listOf(mapOf("type" to 110L,"dataPort" to media.localPort.toLong()))))
                                val stream=((BinaryPlist.parse(setup.body()) as Map<*,*>)["streams"] as List<*>).single() as Map<*,*>
                                assertEquals("lab-display",stream["uuid"]);val id=stream["streamConnectionID"] as Long
                                val key=AirPlayPairVerify.derive(peer.secret,"DataStream-Salt$id","DataStream-Output-Encryption-Key")
                                media.accept().use { car ->
                                    val audioSetup=parser.read(clear);assertTrue(audioSetup.firstLine().startsWith("SETUP rtsp://"))
                                    val audioStream=((BinaryPlist.parse(audioSetup.body()) as Map<*,*>)["streams"] as List<*>).single() as Map<*,*>
                                    assertEquals(100L,audioStream["type"]);assertEquals(352L,audioStream["spf"])
                                    val audioId=audioStream["streamConnectionID"] as Long
                                    val audioKey=AirPlayPairVerify.derive(peer.secret,"DataStream-Salt$audioId","DataStream-Output-Encryption-Key")
                                    assertFalse(audioKey.contentEquals(key))
                                    write.write(output,response(audioSetup.headers()["cseq"]!!,BinaryPlist.encode(mapOf("streams" to listOf(mapOf("type" to 100L,"dataPort" to audioData.localPort.toLong(),"controlPort" to audioSync.localPort.toLong()))))))
                                    val audioPacket=DatagramPacket(ByteArray(4096),4096);audioData.receive(audioPacket)
                                    val wireAudio=audioPacket.data.copyOf(audioPacket.length);assertEquals(0xe4,wireAudio[1].toInt() and 255)
                                    val decoded=AirPlayCrypto.chachaOpen(audioKey,AirPlayCrypto.nonce64(0),wireAudio.copyOfRange(12,wireAudio.size-8),wireAudio.copyOfRange(4,12))
                                    assertEquals(1408,decoded.size);assertEquals(0x12,decoded[0].toInt());assertEquals(0x34,decoded[1].toInt())
                                    val syncPacket=DatagramPacket(ByteArray(64),64);audioSync.receive(syncPacket);assertEquals(20,syncPacket.length);assertEquals(0xd4,syncPacket.data[1].toInt() and 255)
                                    car.soTimeout=5000;val input=car.getInputStream();var config=false
                                    repeat(8){
                                        val header=readExact(input,128);val size=ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).int;val body=readExact(input,size)
                                        when(header[4].toInt() and 255){
                                            1 -> config=true
                                            0 -> { assertTrue(config);val plain=AirPlayCrypto.chachaOpen(key,AirPlayCrypto.nonce64(0),body,header);assertEquals(0x37,plain.last().toInt());return@submit }
                                        }
                                    };error("no video frame")
                                }
                            }
                        }
                    }
                }
                AirPlayRtspSession(Socket(loop,control.localPort),5000).use { rtsp ->
                    rtsp.verify(AirPlayPairVerify.Identity("test-controller".toByteArray(),identity.private),peer.trust())
                    if(useHost){
                        val lifecycle=Executors.newSingleThreadExecutor()
                        val released=CountDownLatch(1)
                        lateinit var sink:CarPlayMediaEndpoint.Sink
                        val host=object:CarPlayMediaEndpoint {
                            var active=false;var prepared=false;var audio=false
                            override fun prepare(profile:CarPlayMediaEndpoint.Profile,target:CarPlayMediaEndpoint.Sink):Boolean {
                                assertEquals(1280,profile.width());assertEquals(720,profile.height());assertEquals(30,profile.fps())
                                sink=target;prepared=true;return true
                            }
                            override fun activate():Boolean {assertTrue(prepared);active=true;return requestIdr()}
                            override fun requestIdr():Boolean {if(!active)return false;requests.incrementAndGet();return true}
                            override fun startPcm():Boolean {assertTrue(active);audio=true;return true}
                            override fun touch(contacts:List<CarPlayMediaEndpoint.Contact>):Boolean = active
                            override fun cancelTouch(){}
                            override fun close(){active=false;ended.incrementAndGet();released.countDown()}
                        }
                        try{
                            CarPlayHostBinding(host,rtsp,{Socket()},allowed::get,lifecycle).use { binding ->
                                assertFalse(binding.start("12:34:56:78:9A:BC","12:34:56:78:9A:BD","LabPhone",12345))
                                allowed.set(true);assertTrue(binding.start("12:34:56:78:9A:BC","12:34:56:78:9A:BD","LabPhone",12345))
                                assertEquals(1,requests.get());assertTrue(binding.startAudio({DatagramSocket(0,loop)},allowed::get));assertTrue(host.audio)
                                val pcm=ByteArray(1408).apply{this[0]=0x34;this[1]=0x12}
                                assertTrue(sink.pcm(pcm,pcm.size))
                                // Actual sink contract emits SPS/PPS separately and uses pooled data with an explicit valid length.
                                val csd=listOf(sps,pps).fold(ByteArray(0)){a,b->a+byteArrayOf(0,0,0,1)+b}
                                val idr=byteArrayOf(0,0,0,1)+nal
                                val pooled=idr+ByteArray(128){0x7f}
                                assertTrue(sink.video(pooled,idr.size,true,2,csd))
                                pooled.fill(0);pcm.fill(0)
                                task.get(8,TimeUnit.SECONDS)
                            }
                            assertTrue(released.await(5,TimeUnit.SECONDS));assertEquals(1,ended.get())
                        }finally{lifecycle.shutdownNow()}
                    }else AirPlayVideoSession(rtsp,{Socket()},object:ExternalVideoSource{override fun requestKeyFrame():Boolean{requests.incrementAndGet();return true}},allowed::get,{ended.incrementAndGet()}).use { video ->
                        assertFalse(video.submitFrame(frame,frame.size,true,1))
                        assertEquals(AirPlayVideoSession.Display("lab-display",1280,720,30),video.prepare("12:34:56:78:9A:BC","12:34:56:78:9A:BD","LabPhone",12345))
                        assertFalse(video.start());allowed.set(true);assertTrue(video.start());assertEquals(1,requests.get())
                        assertFalse(video.startAudio(44100,{DatagramSocket(0,loop)},allowed::get))
                        assertTrue(video.startAudio(48000,{DatagramSocket(0,loop)},allowed::get))
                        val pcm=ByteArray(1408).apply{this[0]=0x34;this[1]=0x12}
                        assertTrue(video.submitPcm(pcm,pcm.size))
                        assertTrue(video.submitFrame(frame,frame.size,true,2,sps,pps))
                        task.get(8,TimeUnit.SECONDS)
                    };assertEquals(1,ended.get())
                }
            }}}}
        }finally{pool.shutdownNow()}
    }
}
