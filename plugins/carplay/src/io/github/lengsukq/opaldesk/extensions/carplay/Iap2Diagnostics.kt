package io.github.lengsukq.opaldesk.extensions.carplay

import com.mcarplay.app.diagnostics.ConnectionMilestone
import com.mcarplay.app.iap2.AccessoryIdentityException
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.security.GeneralSecurityException
import java.util.concurrent.TimeoutException

internal class Iap2LinkFailure(val code: String) : IOException(code)

internal fun accessoryFailureCode(failure: AccessoryIdentityException): String? = when (failure.reason) {
    "certificate_changed", "certificate_mismatch", "certificate_algorithm", "timeout_PAIRING" -> failure.reason
    else -> null
}

/** Short diagnostic codes only. Never consume the upstream log callback or copy exception messages. */
internal class Iap2Diagnostics {
    private enum class Stage(val code: String) {
        SOCKET("socket"), LINK("link"), IDENTIFICATION("identify"), VERIFICATION("verify"), HANDOFF("handoff")
    }
    private var stage = Stage.SOCKET

    fun negotiatingLink() { stage = Stage.LINK }

    fun reached(milestone: ConnectionMilestone) {
        stage = when (milestone) {
            ConnectionMilestone.BT_LINK -> Stage.IDENTIFICATION
            ConnectionMilestone.IAP2_IDENTIFIED -> Stage.VERIFICATION
            ConnectionMilestone.IAP2_AUTHENTICATED -> Stage.HANDOFF
            else -> return
        }
    }

    fun failureCode(error: Exception, linkEnded: Boolean): String {
        if (error is AccessoryIdentityException) accessoryFailureCode(error)?.let { return it }
        val category = when {
            error is SecurityException -> "permission"
            error is SocketTimeoutException || error is TimeoutException -> "timeout"
            linkEnded || error is EOFException -> "closed"
            error is InterruptedException || error is InterruptedIOException -> "interrupted"
            error is GeneralSecurityException -> "crypto"
            error is IllegalArgumentException -> "invalid"
            error is IOException -> "io"
            else -> "other"
        }
        return "iap2_${stage.code}_$category"
    }
}
