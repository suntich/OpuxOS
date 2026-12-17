package io.github.lengsukq.opaldesk.extensions.iccoa

import java.util.UUID

internal val CARLINK_SERVICE: UUID = UUID.fromString("2abcc850-9935-4f8a-ba84-123456789100")
private val CARLINK_ADVERTISING_SERVICE = UUID.fromString("0000fcfb-0000-1000-8000-00805f9b34fb")

// Reserve room for actual service advertisements even in a crowded parking area.
internal const val MAX_CANDIDATES = 128
internal const val MAX_GENERIC_CANDIDATES = MAX_CANDIDATES - 16

internal fun isCarlinkService(uuid: UUID) = uuid == CARLINK_SERVICE || uuid == CARLINK_ADVERTISING_SERVICE

/** Display hint only. The user must still choose a peer, which must prove its identity. */
internal fun carlinkLabel(name: String?, address: String, advertised: Boolean): String {
    val label = name.orEmpty()
        .filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
        .map { if (it.isWhitespace()) ' ' else it }.joinToString("").trim().take(48).ifBlank { "Carlink" }
    val display = when {
        advertised -> "ICCOA · $label"
        label.startsWith("ICCOA ·") -> "「$label」"
        else -> label
    }
    return "$display · " + address.takeLast(5)
}

/** Combine advertisement and scan response independently; neither is proof of identity. */
internal class CarlinkScanBook {
    private data class Candidate(val name: String?, val service: Boolean)
    private val devices = mutableMapOf<String, Candidate>()

    fun update(id: String, name: String?, service: Boolean): String? {
        val old = devices[id]
        if (old == null && devices.size >= MAX_CANDIDATES) return null
        val next = Candidate(name?.takeUnless { it.isBlank() } ?: old?.name, service || old?.service == true)
        if (!next.service && (next.name == null || (old == null && devices.size >= MAX_GENERIC_CANDIDATES))) return null
        if (old == next) return null
        devices[id] = next
        return carlinkLabel(next.name, id, next.service)
    }
}
