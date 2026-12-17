package io.github.lengsukq.opalcast.ui

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.lengsukq.opaldesk.l10n.packString
import kotlin.math.min

/**
 * Unified Apple/macOS Liquid Glass dialog for OpalCast (pure Android Framework Views, minSdk 21).
 * Drop-in replacement for native AlertDialog across all receiver flows.
 */
class OpalCastDialog private constructor(
    context: Context,
    private val pal: OpalCastPalette,
) : Dialog(context) {
    private var messageView: TextView? = null
    private var positiveButton: TextView? = null
    private var negativeButton: TextView? = null
    private var neutralButton: TextView? = null

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
    }

    override fun show() {
        super.show()
        val dm = context.resources.displayMetrics
        val maxWidth = min(dm.widthPixels - OpalCastTheme.dp(context, 32), OpalCastTheme.dp(context, 420))
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(if (pal.isDark) 0.58f else 0.32f)
            setGravity(Gravity.CENTER)
            setLayout(maxWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    fun setMessage(message: CharSequence?) {
        val view = messageView ?: return
        view.text = message ?: ""
        view.visibility = if (message.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    fun getButton(whichButton: Int): TextView? = when (whichButton) {
        DialogInterface.BUTTON_POSITIVE -> positiveButton
        DialogInterface.BUTTON_NEGATIVE -> negativeButton
        DialogInterface.BUTTON_NEUTRAL -> neutralButton
        else -> null
    }

    private class MaxHeightScrollView(context: Context, private val maxHeightPx: Int) : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val capped = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, capped)
        }
    }

    private data class ButtonSpec(
        val which: Int,
        val text: CharSequence,
        val listener: DialogInterface.OnClickListener?,
    )

    class Builder(private val context: Context) {
        private var title: CharSequence? = null
        private var message: CharSequence? = null
        private var customView: View? = null
        private var items: Array<out CharSequence>? = null
        private var itemsListener: DialogInterface.OnClickListener? = null
        private var positive: ButtonSpec? = null
        private var negative: ButtonSpec? = null
        private var neutral: ButtonSpec? = null
        private var positiveDanger = false
        private var cancelable = true
        private var onCancelListener: DialogInterface.OnCancelListener? = null
        private var onDismissListener: DialogInterface.OnDismissListener? = null

        fun setTitle(title: CharSequence?): Builder = apply { this.title = title }
        fun setTitle(titleResId: Int): Builder = apply { this.title = context.packString(titleResId) }

        fun setMessage(message: CharSequence?): Builder = apply { this.message = message }
        fun setMessage(messageResId: Int): Builder = apply { this.message = context.packString(messageResId) }

        fun setView(view: View?): Builder = apply { this.customView = view }

        fun setItems(items: Array<out CharSequence>, listener: DialogInterface.OnClickListener?): Builder = apply {
            this.items = items
            this.itemsListener = listener
        }

        fun setPositiveButton(text: CharSequence?, listener: DialogInterface.OnClickListener? = null): Builder = apply {
            positive = text?.let { ButtonSpec(DialogInterface.BUTTON_POSITIVE, it, listener) }
        }

        fun setPositiveButton(textResId: Int, listener: DialogInterface.OnClickListener? = null): Builder =
            setPositiveButton(context.packString(textResId), listener)

        fun setPositiveDanger(danger: Boolean = true): Builder = apply { positiveDanger = danger }

        fun setNegativeButton(text: CharSequence?, listener: DialogInterface.OnClickListener? = null): Builder = apply {
            negative = text?.let { ButtonSpec(DialogInterface.BUTTON_NEGATIVE, it, listener) }
        }

        fun setNegativeButton(textResId: Int, listener: DialogInterface.OnClickListener? = null): Builder =
            setNegativeButton(context.packString(textResId), listener)

        fun setNeutralButton(text: CharSequence?, listener: DialogInterface.OnClickListener? = null): Builder = apply {
            neutral = text?.let { ButtonSpec(DialogInterface.BUTTON_NEUTRAL, it, listener) }
        }

        fun setNeutralButton(textResId: Int, listener: DialogInterface.OnClickListener? = null): Builder =
            setNeutralButton(context.packString(textResId), listener)

        fun setCancelable(cancelable: Boolean): Builder = apply { this.cancelable = cancelable }

        fun setOnCancelListener(listener: DialogInterface.OnCancelListener?): Builder = apply {
            this.onCancelListener = listener
        }

        fun setOnDismissListener(listener: DialogInterface.OnDismissListener?): Builder = apply {
            this.onDismissListener = listener
        }

        fun create(): OpalCastDialog {
            val pal = OpalCastTheme.resolve(context)
            val dp = { v: Int -> OpalCastTheme.dp(context, v) }
            val dialog = OpalCastDialog(context, pal)
            dialog.setCancelable(cancelable)
            dialog.setCanceledOnTouchOutside(cancelable)
            onCancelListener?.let(dialog::setOnCancelListener)
            onDismissListener?.let(dialog::setOnDismissListener)

            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = OpalCastTheme.floatingBarSurface(context, pal, radiusDp = 26)
                elevation = dp(if (pal.isDark) 24 else 18).toFloat()
                setPadding(dp(22), dp(20), dp(22), dp(18))
            }

            val hasTitle = !title.isNullOrBlank()
            if (hasTitle) {
                root.addView(TextView(context).apply {
                    text = title
                    setTextColor(pal.inkPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 18.5f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setLineSpacing(dp(2).toFloat(), 1f)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }

            val maxBodyHeight = (context.resources.displayMetrics.heightPixels * 0.56f).toInt().coerceAtLeast(dp(180))
            val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

            val msgText = message
            if (msgText != null) {
                val msgView = TextView(context).apply {
                    text = msgText
                    setTextColor(pal.inkSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setLineSpacing(dp(3).toFloat(), 1f)
                    visibility = if (msgText.isEmpty()) View.GONE else View.VISIBLE
                }
                dialog.messageView = msgView
                body.addView(msgView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }

            val listItems = items
            if (listItems != null && listItems.isNotEmpty()) {
                val listBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                listItems.forEachIndexed { index, itemText ->
                    val row = TextView(context).apply {
                        text = itemText
                        setTextColor(pal.inkPrimary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        minHeight = dp(48)
                        isClickable = true
                        isFocusable = true
                        background = OpalCastTheme.homeSurface(context, pal, interactive = true)
                        setPadding(dp(14), dp(11), dp(14), dp(11))
                        setOnClickListener {
                            itemsListener?.onClick(dialog, index)
                            dialog.dismiss()
                        }
                    }
                    listBox.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        if (index > 0) topMargin = dp(8)
                    })
                }
                body.addView(listBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (msgText != null) topMargin = dp(10)
                })
            }

            val extraView = customView
            val hasBodyContent = body.childCount > 0
            if (hasBodyContent) {
                val scroller = MaxHeightScrollView(context, maxBodyHeight).apply {
                    isVerticalScrollBarEnabled = true
                    addView(body)
                }
                root.addView(scroller, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (hasTitle) topMargin = dp(10)
                })
            }

            if (extraView != null) {
                val wrapped = if (extraView is ScrollView) {
                    extraView.apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    }
                    MaxHeightScrollView(context, maxBodyHeight).apply {
                        val child = extraView.getChildAt(0)
                        if (child != null) {
                            extraView.removeView(child)
                            addView(child)
                        } else {
                            addView(extraView)
                        }
                    }
                } else {
                    MaxHeightScrollView(context, maxBodyHeight).apply {
                        isFillViewport = false
                        addView(extraView)
                    }
                }
                root.addView(wrapped, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (hasTitle || hasBodyContent) topMargin = dp(12)
                })
            }

            val buttons = listOfNotNull(negative, neutral, positive)
            if (buttons.isNotEmpty()) {
                fun makeButton(spec: ButtonSpec): TextView {
                    val isPrimary = spec.which == DialogInterface.BUTTON_POSITIVE
                    val bg = when {
                        isPrimary && positiveDanger -> pal.danger
                        isPrimary -> pal.accent
                        else -> pal.chipBg
                    }
                    val fg = if (isPrimary) Color.WHITE else pal.inkPrimary
                    val border = if (isPrimary) Color.TRANSPARENT else pal.border
                    return OpalCastTheme.buildPillButton(
                        context,
                        spec.text.toString(),
                        bg,
                        fg,
                        border,
                        bold = isPrimary,
                    ) {
                        spec.listener?.onClick(dialog, spec.which)
                        dialog.dismiss()
                    }.apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }
                }

                val posView = positive?.let(::makeButton)?.also { dialog.positiveButton = it }
                val negView = negative?.let(::makeButton)?.also { dialog.negativeButton = it }
                val neuView = neutral?.let(::makeButton)?.also { dialog.neutralButton = it }

                val stacked = buttons.size >= 3
                val actionBar = LinearLayout(context).apply {
                    orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                if (stacked) {
                    listOfNotNull(posView, negView, neuView).forEachIndexed { idx, btn ->
                        actionBar.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            if (idx > 0) topMargin = dp(6)
                        })
                    }
                } else {
                    val ordered = listOfNotNull(negView, neuView, posView)
                    ordered.forEachIndexed { idx, btn ->
                        actionBar.addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (idx > 0) marginStart = dp(10)
                        })
                    }
                }
                root.addView(actionBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(16)
                })
            }

            dialog.setContentView(root)
            return dialog
        }

        fun show(): OpalCastDialog = create().also { it.show() }
    }

    companion object {
        fun styledInput(
            context: Context,
            pal: OpalCastPalette = OpalCastTheme.resolve(context),
            hintText: String = "",
            singleLine: Boolean = true,
        ): EditText {
            val dp = { v: Int -> OpalCastTheme.dp(context, v) }
            return EditText(context).apply {
                hint = hintText
                setSingleLine(singleLine)
                if (!singleLine) {
                    minLines = 3
                    gravity = Gravity.TOP or Gravity.START
                } else {
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                }
                minHeight = dp(48)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(pal.inkPrimary)
                setHintTextColor(pal.inkMuted)
                background = OpalCastTheme.roundedDrawable(context, pal.inputBg, 14, pal.border, 1f)
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }
        }
    }
}
