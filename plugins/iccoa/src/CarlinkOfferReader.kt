package io.github.lengsukq.opaldesk.extensions.iccoa

import org.json.JSONObject

/** GATT notifications can split a UTF-8 character, quoted brace, or JSON escape anywhere. */
internal class CarlinkOfferReader {
    private val buffer = ByteArray(MAX_OFFER_BYTES)
    private var position = 0
    private var objects = 0
    private var quoted = false
    private var escaped = false

    fun append(fragment: ByteArray): WirelessOffer? {
        require(fragment.size <= buffer.size - position)
        var end = 0
        for (byte in fragment) {
            val token = byte.toInt().toChar()
            if (end > 0) {
                require(token == '\u0000' || token.isWhitespace())
                continue
            }
            if (objects == 0) require(token == '{' || token.isWhitespace())
            buffer[position++] = byte
            when {
                escaped -> escaped = false
                quoted && token == '\\' -> escaped = true
                token == '"' -> quoted = !quoted
                quoted -> continue
                token == '{' -> objects++
                token == '}' && --objects == 0 -> end = position
            }
        }
        if (end == 0) return null
        val json = buffer.decodeToString(0, end, throwOnInvalidSequence = true)
        clear()
        return WirelessOffer(JSONObject(json))
    }

    fun clear() {
        buffer.fill(0, 0, position)
        position = 0
        objects = 0
        quoted = false
        escaped = false
    }

    private companion object { const val MAX_OFFER_BYTES = 4096 }
}

/** Keep valid advertised peer pins, including compact and hyphenated representations. */
internal fun carlinkPeerAddress(raw: String?): String {
    val value = raw?.trim().orEmpty()
    if (value.isEmpty()) return ""
    val hex = when {
        value.matches(HEX_ADDRESS) -> value
        value.matches(SEPARATED_ADDRESS) -> value.filterNot { it == ':' || it == '-' }
        else -> error("Malformed peer address")
    }
    // An unavailable/redacted or broadcast BSSID cannot identify an access point.
    if (hex == "000000000000" || hex == "020000000000" || hex.equals("ffffffffffff", true)) return ""
    require(hex.take(2).toInt(16) and 1 == 0)
    return hex.lowercase().chunked(2).joinToString(":")
}

private val HEX_ADDRESS = Regex("[0-9a-fA-F]{12}")
private val SEPARATED_ADDRESS = Regex("[0-9a-fA-F]{2}([:-])[0-9a-fA-F]{2}(?:\\1[0-9a-fA-F]{2}){4}")
