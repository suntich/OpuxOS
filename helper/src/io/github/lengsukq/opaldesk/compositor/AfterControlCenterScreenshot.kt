package io.github.lengsukq.opaldesk.compositor

import android.content.Context
import android.view.Window
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.search.DesktopCommandSpec

/** Owned by the entire panel, not a tab. Never carry a screenshot across a reopen. */
internal class PendingDesktopShot {
    private var request: (() -> Unit)? = null
    fun arm(action: () -> Unit) { request = action }
    fun visibleAgain() { request = null }
    fun consume(open: Boolean): (() -> Unit)? {
        val action = request
        request = null
        return if (open) null else action
    }
}

/** Window capture comes from its own surface. Desktop/region must wait for the overlay to leave. */
internal fun runDesktopScreenshot(
    command: DesktopCommandSpec, ctx: Context, window: Window?, focusedWindowId: Int,
    afterExit: (() -> Unit) -> Unit, dismiss: () -> Unit,
) {
    if (!command.available(focusedWindowId > 0)) return
    val capture = {
        when (command) {
            DesktopCommandSpec.WINDOW -> ControlCenterActions.captureFocusedWindowScreenshot(ctx, focusedWindowId)
            DesktopCommandSpec.DESKTOP -> ControlCenterActions.captureDesktopScreenshot(ctx, window)
            DesktopCommandSpec.REGION -> ControlCenterActions.captureRegionScreenshot(ctx, window)
        }
    }
    if (command.afterOverlayExit) afterExit(capture)
    dismiss()
    if (!command.afterOverlayExit) capture()
}

/** Wait for a clean frame, not an assumed animation duration. Both callbacks are cancellable. */
internal fun afterOverlayFrames(
    postFrame: (() -> Unit) -> Unit, isCurrent: () -> Boolean, capture: () -> Unit,
) {
    postFrame {
        if (isCurrent()) postFrame {
            if (isCurrent()) capture()
        }
    }
}

@Composable
internal fun rememberAfterOverlayExit(isOpen: () -> Boolean): (() -> Unit) -> Unit {
    val ctx = LocalContext.current
    val window = LocalDesktopCaptureWindow.current ?: ControlCenterActions.findActivity(ctx)?.window
    val decor = window?.decorView
    val owner = remember(decor) { PendingDesktopShot() }
    val currentOpen by rememberUpdatedState(isOpen)
    if (isOpen()) SideEffect {
        owner.visibleAgain()
        decor?.setTag(R.id.desktop_shot_owner, owner)
    }
    DisposableEffect(decor) {
        onDispose {
            val request = owner.consume(currentOpen())
            if (request != null) {
                if (decor?.isAttachedToWindow == true) {
                    val display = decor.display
                    afterOverlayFrames(
                        postFrame = { action -> decor.postOnAnimation { action() } },
                        isCurrent = {
                            decor.isAttachedToWindow && decor.display == display && display?.isValid == true &&
                                !currentOpen() && decor.getTag(R.id.desktop_shot_owner) === owner
                        },
                        capture = request,
                    )
                } else {
                    Toast.makeText(ctx.applicationContext, R.string.region_shot_unavailable, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    return owner::arm
}
