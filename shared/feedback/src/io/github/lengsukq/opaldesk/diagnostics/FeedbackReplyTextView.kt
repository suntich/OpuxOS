package io.github.lengsukq.opaldesk.diagnostics

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.method.ArrowKeyMovementMethod
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import android.widget.Toast

internal fun FeedbackReplyLink.open(context: Context) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url).normalizeScheme())
        .addCategory(Intent.CATEGORY_BROWSABLE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        context.showBrowserHint()
    } catch (_: SecurityException) {
        context.showBrowserHint()
    }
}

private fun Context.showBrowserHint() {
    val hint = localized("无法打开链接，请复制网址到浏览器。", "Can't open this link. Copy it into a browser.")
    Toast.makeText(this, hint, Toast.LENGTH_LONG).show()
}

internal fun TextView.showDeveloperReply(reply: String, prefix: String = "") {
    val links = FeedbackReplyLink.find(reply)
    val content = SpannableString(prefix + reply)
    for (link in links) {
        val span = object : ClickableSpan() {
            override fun onClick(widget: View) = link.open(widget.context)
        }
        content.setSpan(span, prefix.length + link.start, prefix.length + link.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    setTextIsSelectable(true)
    movementMethod = if (links.isEmpty()) ArrowKeyMovementMethod.getInstance() else ReplyMovement(context)
    text = content
}

/** LinkMovementMethod alone follows ACTION_UP even after a long press. Leave selection to Android. */
private class ReplyMovement(context: Context) : LinkMovementMethod() {
    private val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent) = true
    }).apply { setOnDoubleTapListener(null) }

    override fun canSelectArbitrarily() = true

    override fun onTouchEvent(widget: TextView, buffer: Spannable, event: MotionEvent): Boolean {
        val tapped = taps.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP && tapped) {
            return super.onTouchEvent(widget, buffer, event)
        }
        return ArrowKeyMovementMethod.getInstance().onTouchEvent(widget, buffer, event)
    }
}
