package io.github.lengsukq.opaldesk.extensions.carplay.protocol

import com.mcarplay.app.input.TouchReports
import com.mcarplay.app.video.ExternalVideoSource
import java.net.DatagramSocket
import java.net.Socket
import java.util.concurrent.Executor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** One authorized host capability for one verified media session. No acquisition of daemon privileges here. */
class CarPlayHostBinding(
    private val host:CarPlayMediaEndpoint,
    rtsp:AirPlayRtspSession,
    dataSocketFactory:()->Socket,
    private val authorized:()->Boolean,
    private val lifecycle:Executor,
    private val transportCleanup:()->Unit={},
) : AutoCloseable {
    private val closed=AtomicBoolean()
    private val drained=CountDownLatch(1)
    @Volatile private var playing=false
    fun isPlaying()=playing&&!closed.get()&&authorized()
    fun awaitDrained(millis:Long):Boolean=try { drained.await(millis,TimeUnit.MILLISECONDS) } catch(e:InterruptedException){Thread.currentThread().interrupt();false}
    private val media=AirPlayVideoSession(rtsp,dataSocketFactory,object:ExternalVideoSource{
        override fun requestKeyFrame():Boolean = !closed.get() && host.requestIdr()
    }, { !closed.get() && authorized() }, { close() }, { report, descriptor -> touch(report,descriptor) })
    private val sink=object:CarPlayMediaEndpoint.Sink {
        override fun video(annexB:ByteArray,length:Int,keyFrame:Boolean,timestampUs:Long,csdAnnexB:ByteArray?):Boolean {
            if(closed.get()||!authorized()||length !in 1..minOf(annexB.size,4*1024*1024))return false
            // Existing encoder emits CSD separately. Reattach it to IDRs for the upstream sender's avcC builder.
            if(keyFrame && csdAnnexB!=null && csdAnnexB.isNotEmpty()){
                if(csdAnnexB.size>65536 || length+csdAnnexB.size>4*1024*1024)return false
                val data=ByteArray(csdAnnexB.size+length)
                csdAnnexB.copyInto(data);annexB.copyInto(data,csdAnnexB.size,0,length)
                return media.submitFrame(data,data.size,true,timestampUs)
            }
            return media.submitFrame(annexB,length,keyFrame,timestampUs)
        }
        override fun pcm(samples:ByteArray,length:Int):Boolean = !closed.get()&&authorized()&&media.submitPcm(samples,length)
        override fun ended(){close()}
    }
    fun start(deviceId:String,wifiMac:String,name:String,timingPort:Int,bitrateKbps:Int=6000):Boolean {
        if(closed.get()||!authorized())return false
        try{
            val display=media.prepare(deviceId,wifiMac,name,timingPort)
            val profile=CarPlayMediaEndpoint.Profile(display.width,display.height,display.fps,bitrateKbps)
            if(!host.prepare(profile,sink)||!authorized()||!media.start()||!host.activate()){close();return false}
            playing=!closed.get();return playing
        }catch(e:Exception){close();throw e}
    }
    fun startAudio(socketFactory:()->DatagramSocket,audioAllowed:()->Boolean):Boolean {
        if(closed.get()||!authorized()||!audioAllowed())return false
        try{
            // Host capture is fixed at 48 kHz. No silent resample or all-device capture fallback.
            if(!media.startAudio(48000,socketFactory,{!closed.get()&&authorized()&&audioAllowed()}))return false
            if(!host.startPcm()){close();return false}
            return !closed.get()
        }catch(e:Exception){close();throw e}
    }
    /** Only a known descriptor/UUID from the authenticated peer may call this adapter. */
    fun touch(report:ByteArray,descriptor:ByteArray):Boolean {
        if(!isPlaying() || !media.knownDescriptor(descriptor)){host.cancelTouch();return false}
        val contacts=CarPlayHidContacts.decode(report,descriptor) ?: run{host.cancelTouch();return false}
        return host.touch(contacts)
    }
    override fun close(){
        if(!closed.compareAndSet(false,true))return
        // Never join host encoder/audio threads from their callbacks. Host lifecycle owns cleanup.
        playing=false
        lifecycle.execute {
            try { media.close() } finally { try { transportCleanup() } finally { try { host.close() } finally { drained.countDown() } } }
        }
    }
}

internal object CarPlayHidContacts {
    fun decode(report:ByteArray,descriptor:ByteArray):List<CarPlayMediaEndpoint.Contact>? {
        if(descriptor.size !in 1..4096)return null
        val format=TouchReports.formatFromDescriptor(descriptor) ?: return null
        val range=TouchReports.coordinateRange(descriptor) ?: return null
        if(!range.isValid)return null
        val expected=if(format==TouchReports.Format.SINGLE_ABSOLUTE)5 else 12
        if(report.size!=expected)return null
        if(format==TouchReports.Format.MULTI_SLOT && (0..1).any{(report[it*6+1].toInt() and 255) !in 0..1})return null
        val contacts=TouchReports.signedContacts(TouchReports.parse(report,format) ?: return null,range).filter{it.down}
        if(contacts.any{it.xPixels !in range.minX..range.maxX || it.yPixels !in range.minY..range.maxY})return null
        return contacts.map{
            CarPlayMediaEndpoint.Contact(it.slot,((it.xPixels.toLong()-range.minX)/(range.maxX.toLong()-range.minX).toDouble()).toFloat(),
                ((it.yPixels.toLong()-range.minY)/(range.maxY.toLong()-range.minY).toDouble()).toFloat())
        }
    }
}
