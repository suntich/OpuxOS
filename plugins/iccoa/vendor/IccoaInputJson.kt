// Adapted for OpalDesk from FT, Copyright 2026 OneAboveAll1964. Apache-2.0. See NOTICE.
package io.github.lengsukq.opaldesk.extensions.iccoa
import org.json.JSONObject
internal class IccoaInputJson(private val emit: (JSONObject) -> Unit) {
    private val buffer = StringBuilder()

    /** Verifies no trailing partial JSON object remained buffered when the stream closed. */
    fun finish() {
        if (buffer.isNotBlank()) throw java.io.EOFException("Incomplete UIBC JSON")
    }

    /** Appends UTF-8 [bytes] and emits every complete top-level JSON object found. */
    fun accept(bytes: ByteArray) {
        buffer.append(bytes.toString(Charsets.UTF_8))
        require(buffer.length <= 65536) { "UIBC object too large" }
        var depth = 0; var quoted = false; var escaped = false; var start = -1; var consumed = 0
        for (i in buffer.indices) {
            val c = buffer[i]
            if (quoted) {
                // Ignore escaped quotes and braces inside JSON string literals.
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') quoted = false
            } else when (c) {
                '"' -> quoted = true
                '{' -> { if (depth++ == 0) start = i }
                '}' -> if (depth > 0 && --depth == 0) {
                    emit(JSONObject(buffer.substring(start, i + 1))); consumed = i + 1
                }
            }
        }
        if (consumed > 0) buffer.delete(0, consumed)
        // Drop accumulated whitespace/garbage between objects if the buffer grows past 4 KiB.
        if (depth == 0 && buffer.length > 4096) buffer.clear()
    }
}
