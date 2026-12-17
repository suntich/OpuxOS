package io.github.lengsukq.opaldesk

import android.content.ContentResolver
import android.net.Uri
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol

/** One capture, one Binder and one clipboard owner. Never resolve a URI from a peer or the clipboard. */
internal class ScreenshotClipboardTarget private constructor(
    private val binder: IBinder,
    private val session: Int,
    private val expiresAt: Long,
) {
    companion object {
        private const val DELIVERY_WINDOW_MS = 15_000L

        fun capture(): ScreenshotClipboardTarget? {
            val binder = BridgeClient.currentBinderFast() ?: return null
            val owner = BridgeClient.transact(binder, BridgeProtocol.Tx.CLIPBOARD_OWNER, false, {}) {
                it.readInt()
            } ?: return null
            if (owner <= 0) return null
            return ScreenshotClipboardTarget(binder, owner, SystemClock.elapsedRealtime() + DELIVERY_WINDOW_MS)
        }
    }

    private fun current() = BridgeClient.isCurrentBinderFast(binder) && SystemClock.elapsedRealtime() < expiresAt

    fun offerSavedScreenshot(resolver: ContentResolver, uri: Uri) {
        // Only called with the row just inserted and published by ControlCenterActions.
        if (!uri.toString().matches(Regex("content://media/external_primary/images/media/[1-9][0-9]{0,18}"))) return
        BridgeClient.companionSyncExec.execute {
            if (!current()) return@execute
            try {
                if (resolver.getType(uri) != "image/png") return@execute
                resolver.openFileDescriptor(uri, "r")?.use { png ->
                    if (!current()) return@use
                    BridgeClient.transact(binder, BridgeProtocol.Tx.SCREENSHOT_CLIP, false, {
                        it.writeInt(session)
                        it.writeString(uri.toString())
                        it.writeFileDescriptor(png.fileDescriptor)
                    }) { it.readInt() }
                }
            } catch (failure: Exception) {
                Log.w(BridgeClient.TAG, "Screenshot stayed local: " + failure.javaClass.simpleName)
            }
        }
    }
}
