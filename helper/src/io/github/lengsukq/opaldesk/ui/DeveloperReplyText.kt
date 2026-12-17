package io.github.lengsukq.opaldesk.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.diagnostics.FeedbackReplyLink
import io.github.lengsukq.opaldesk.diagnostics.localized
import io.github.lengsukq.opaldesk.diagnostics.open

@Composable
internal fun DeveloperReplyText(reply: String) {
    val context = LocalContext.current
    val text = stringResource(R.string.feedback_dev_reply, reply)
    val accent = OpalPalette.AccentBlue
    val foreground = OpalPalette.TextPrimary
    val annotated = remember(text, reply, accent, foreground, context) {
        val styles = TextLinkStyles(
            style = SpanStyle(
                color = lerp(accent, foreground, 0.36f),
                fontWeight = FontWeight.SemiBold,
                textDecoration = TextDecoration.Underline,
            ),
            pressedStyle = SpanStyle(background = accent.copy(alpha = 0.18f)),
            focusedStyle = SpanStyle(background = accent.copy(alpha = 0.15f)),
        )
        buildAnnotatedString {
            append(text)
            val offset = text.lastIndexOf(reply)
            if (offset < 0) return@buildAnnotatedString
            for (link in FeedbackReplyLink.find(reply)) {
                val annotation = LinkAnnotation.Url(link.url, styles) { link.open(context) }
                addLink(annotation, offset + link.start, offset + link.end)
            }
        }
    }
    val layout = remember(annotated) { mutableStateOf<TextLayoutResult?>(null) }
    SelectionContainer {
        BasicText(
            annotated,
            style = TextStyle(color = foreground, fontSize = 13.sp, lineHeight = 19.sp),
            onTextLayout = { layout.value = it },
            modifier = Modifier.copyHeldLink(context, layout),
        )
    }
}

// Compose's inline links otherwise still open on release after a long press.
private fun Modifier.copyHeldLink(context: Context, layout: State<TextLayoutResult?>) = pointerInput(context, layout) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val result = layout.value ?: return@awaitEachGesture
        val line = result.getLineForVerticalPosition(down.position.y)
        if (down.position.x !in result.getLineLeft(line)..result.getLineRight(line)) return@awaitEachGesture
        val offset = result.getOffsetForPosition(down.position)
        val text = result.layoutInput.text
        if (offset >= text.length) return@awaitEachGesture
        val link = text.getLinkAnnotations(offset, offset + 1).firstOrNull()?.item as? LinkAnnotation.Url
            ?: return@awaitEachGesture
        val up = waitForUpOrCancellation(PointerEventPass.Initial) ?: return@awaitEachGesture
        if (up.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) return@awaitEachGesture
        up.consume()
        if ((up.position - down.position).getDistance() <= viewConfiguration.touchSlop) {
            copyReplyAddress(context, link.url)
        }
    }
}

private fun copyReplyAddress(context: Context, address: String) {
    try {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        if (clipboard == null) {
            Toast.makeText(context, R.string.common_copy_failed, Toast.LENGTH_SHORT).show()
            return
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("URL", address))
        if (Build.VERSION.SDK_INT < 33) {
            Toast.makeText(context, context.localized("链接已复制", "Link copied"), Toast.LENGTH_SHORT).show()
        }
    } catch (_: SecurityException) {
        Toast.makeText(context, R.string.common_copy_failed, Toast.LENGTH_SHORT).show()
    }
}
