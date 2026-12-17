package com.mcarplay.app.audio

import com.mcarplay.app.airplay.AirPlayCrypto

/** Extracted from upstream AudioSender.sealPacket/buildRtpHeader (MIT, see vendor/LICENSE).
 * Both the original sender and OpalDesk external PCM path use this packet layout.
 */
internal object AudioRtpPacketizer {
    const val SAMPLES_PER_PACKET=352
    const val PCM_BYTES=SAMPLES_PER_PACKET*4
    fun seal(key:ByteArray,payload:ByteArray,sequence:Int,timestamp:Long,nonceCounter:Long,
             marker:Boolean,streamType:Long,codec:AudioCodec):ByteArray {
        require(key.size==32 && nonceCounter>=0 && sequence in 0..65535 && payload.isNotEmpty())
        val header=ByteArray(12)
        header[0]=0x80.toByte();header[1]=((if(marker)0x80 else 0) or (streamType.toInt() and 0x7f)).toByte()
        header[2]=(sequence ushr 8).toByte();header[3]=sequence.toByte()
        val ts=timestamp.toInt();for(i in 0..3)header[4+i]=(ts ushr (24-8*i)).toByte()
        // SSRC remains zero, matching upstream's negotiated audio streams.
        val wirePayload=if(codec==AudioCodec.AAC_LC)payload else payload.copyOf().also { bytes ->
            require(bytes.size%2==0);for(i in bytes.indices step 2){val b=bytes[i];bytes[i]=bytes[i+1];bytes[i+1]=b}
        }
        val sealed=AirPlayCrypto.chachaSeal(key,AirPlayCrypto.nonce64(nonceCounter),wirePayload,header.copyOfRange(4,12))
        return header+sealed+ByteArray(8){i->(nonceCounter ushr (8*i)).toByte()}
    }
}
