package io.github.lengsukq.opaldesk.extensions.carplay.protocol

import com.mcarplay.app.airplay.TimingServer
import com.mcarplay.app.audio.AudioCodec
import com.mcarplay.app.audio.AudioRtpPacketizer
import com.mcarplay.app.audio.AudioSyncPacket
import com.mcarplay.app.audio.ExternalAudioPacer
import com.mcarplay.app.audio.UdpSendGate
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** External host PCM only. Reuses the upstream RTP, pacing, sync and failure policies; no audio capture/volume changes. */
internal class ExternalPcmSender(
    private val peer:InetAddress,private val dataPort:Int,private val syncPort:Int,
    private val sampleRate:Int, key:ByteArray, private val socketFactory:()->DatagramSocket,
    private val allowed:()->Boolean,private val ended:()->Unit,
) : AutoCloseable {
    private val key=key.copyOf()
    private val queue=ArrayBlockingQueue<ByteArray>(12)
    private val closed=AtomicBoolean();private val started=AtomicBoolean()
    @Volatile private var data:DatagramSocket?=null
    @Volatile private var sync:DatagramSocket?=null
    @Volatile private var worker:Thread?=null
    init { require(sampleRate==48000 || sampleRate==44100);require(dataPort in 1..65535 && syncPort in 1..65535 && key.size==32) }
    fun start():Boolean {
        if(closed.get()||!allowed()||!started.compareAndSet(false,true))return false
        try {
            data=socketFactory(); data!!.connect(peer,dataPort)
            sync=socketFactory(); sync!!.connect(peer,syncPort)
            if(closed.get()){data?.close();sync?.close();return false}
            val thread=Thread({sendLoop()},"carplay-host-pcm").apply {isDaemon=true}
            worker=thread;thread.start();return true
        }catch(e:Exception){data?.close();sync?.close();close();return false}
    }
    /** Accept copied s16le stereo chunks; host is responsible for the negotiated sample rate. */
    fun submit(pcm:ByteArray,length:Int):Boolean {
        if(closed.get()||!started.get()||!allowed()||length !in 4..minOf(pcm.size,16384)||length%4!=0)return false
        return queue.offer(pcm.copyOf(length))
    }
    private fun sendLoop(){
        val frame=ByteArray(AudioRtpPacketizer.PCM_BYTES);val silence=ByteArray(frame.size)
        val pacer=ExternalAudioPacer(AudioRtpPacketizer.SAMPLES_PER_PACKET,sampleRate)
        val gate=UdpSendGate();val syncGate=UdpSendGate()
        var carry:ByteArray?=null;var offset=0;var filled=0;var seq=0;var timestamp=0L;var nonce=0L;var marker=true
        var syncSeq=0;var nextSync=0L;var firstSync=true
        fun sendPacket(payload:ByteArray):Boolean {
            if(closed.get()||!allowed()||nonce==Long.MAX_VALUE)return false
            val wire=AudioRtpPacketizer.seal(key,payload,seq,timestamp,nonce++,marker,100L,AudioCodec.PCM)
            seq=(seq+1) and 65535;timestamp+=AudioRtpPacketizer.SAMPLES_PER_PACKET
            val client=data?:return false
            return try {client.send(DatagramPacket(wire,wire.size));marker=false;gate.onSuccess();true}
            catch(_:IOException){gate.onFailure()}
        }
        try {
            while(!closed.get()&&allowed()){
                while(filled<frame.size){
                    val chunk=carry?:queue.poll()?.also {carry=it;offset=0}?:break
                    val n=minOf(frame.size-filled,chunk.size-offset);chunk.copyInto(frame,filled,offset,offset+n);filled+=n;offset+=n
                    if(offset==chunk.size){carry=null;offset=0}
                }
                val now=System.nanoTime()
                when(val step=pacer.next(now,filled==frame.size)){
                    is ExternalAudioPacer.Step.Wait -> {
                        val delay=step.nanos.coerceIn(1,100_000_000L)
                        if(filled==frame.size||carry!=null)TimeUnit.NANOSECONDS.sleep(delay)
                        else queue.poll(delay,TimeUnit.NANOSECONDS)?.let{carry=it;offset=0}
                    }
                    ExternalAudioPacer.Step.Send -> {if(!sendPacket(frame))break;filled=0}
                    ExternalAudioPacer.Step.Fill -> if(!sendPacket(silence))break
                    is ExternalAudioPacer.Step.Skip -> {seq=((seq+step.frames) and 65535).toInt();timestamp+=step.frames*AudioRtpPacketizer.SAMPLES_PER_PACKET}
                }
                if(!marker && now>=nextSync){
                    val packet=AudioSyncPacket.build(syncSeq,(timestamp-AudioRtpPacketizer.SAMPLES_PER_PACKET).coerceAtLeast(0),timestamp,TimingServer.ntpNow(),firstSync)
                    val client=sync?:break
                    try{client.send(DatagramPacket(packet,packet.size));syncGate.onSuccess();firstSync=false;syncSeq=(syncSeq+1) and 65535}
                    catch(_:IOException){if(!syncGate.onFailure())break}
                    nextSync=now+1_000_000_000L
                }
            }
        }catch(_:InterruptedException){Thread.currentThread().interrupt()}
        catch(_:Exception){ /* terminate, do not print peer or media data */ }
        finally {close();key.fill(0);ended()}
    }
    override fun close(){
        if(!closed.compareAndSet(false,true))return
        data?.close();sync?.close();queue.clear();worker?.interrupt()
        if(worker==null)key.fill(0)
    }
}
