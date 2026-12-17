package io.github.lengsukq.opaldesk.update

internal object SemanticVersions {
    fun normalizeVersion(raw: String): String {
        val trimmed = raw.trim().removePrefix("beta-")
        return if (trimmed.startsWith("v", ignoreCase = true)) {
            trimmed.substring(1).trim()
        } else {
            trimmed
        }
    }

    /**
     * Compares two semantic version strings (e.g. "1.0.3" vs "v1.0.2", "1.0.3-beta" vs "1.0.3").
     * Returns positive if [a] > [b], negative if [a] < [b], and 0 if equal.
     */
    fun compareVersions(a: String, b: String): Int {
        val pa = parseSemver(a)
        val pb = parseSemver(b)
        val maxLen = maxOf(pa.nums.size, pb.nums.size)
        for (i in 0 until maxLen) {
            val va = pa.nums.getOrElse(i) { 0 }
            val vb = pb.nums.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return when {
            pa.preRelease.isEmpty() && pb.preRelease.isEmpty() -> 0
            pa.preRelease.isEmpty() -> 1
            pb.preRelease.isEmpty() -> -1
            else -> {
                val aBatch = pa.preRelease.removePrefix("r").toIntOrNull()
                val bBatch = pb.preRelease.removePrefix("r").toIntOrNull()
                if (pa.preRelease.startsWith("r") && pb.preRelease.startsWith("r") && aBatch != null && bBatch != null)
                    aBatch.compareTo(bBatch)
                else pa.preRelease.compareTo(pb.preRelease, ignoreCase = true)
            }
        }
    }

    fun isNewerVersion(currentVersion: String, candidateVersion: String): Boolean {
        if (candidateVersion.isBlank()) return false
        return compareVersions(candidateVersion, currentVersion) > 0
    }

    private data class ParsedSemver(val nums: List<Int>, val preRelease: String)

    private fun parseSemver(raw: String): ParsedSemver {
        val norm = normalizeVersion(raw).substringBefore('+')
        val dash = norm.indexOf('-')
        val mainPart = if (dash >= 0) norm.substring(0, dash) else norm
        val prePart = if (dash >= 0) norm.substring(dash + 1) else ""
        val nums = mainPart.split('.').map { seg ->
            seg.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }
        return ParsedSemver(nums = nums, preRelease = prePart)
    }
}
