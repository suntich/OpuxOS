package io.github.lengsukq.opaldesk.protocol

/** Exact lease/task pair, not a package identifier. Never submit an unverified close. */
internal data class VerifiedWindowCloseTarget(val displayId: Int, val taskId: Int, val uniqueId: String)
