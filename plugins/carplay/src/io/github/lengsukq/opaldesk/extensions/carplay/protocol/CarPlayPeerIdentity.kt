package io.github.lengsukq.opaldesk.extensions.carplay.protocol

/** The encrypted store commits the entire wireless identity as one record. */
internal object CarPlayPeerIdentity {
    private val magic = byteArrayOf(0x43, 0x50, 0x49, 1)
    data class Record(val pin: ByteArray, val airPlay: ByteArray)

    fun encode(pin: ByteArray, airPlay: ByteArray): ByteArray {
        require(pin.size == 32 && airPlay.size in 65..319)
        return magic + pin + airPlay
    }

    fun decode(bytes: ByteArray): Record {
        try {
            require(bytes.size in 101..355 && bytes.copyOfRange(0, 4).contentEquals(magic))
            return Record(bytes.copyOfRange(4, 36), bytes.copyOfRange(36, bytes.size))
        } finally { bytes.fill(0) }
    }
}
