package io.github.lengsukq.opalcast.ui

import android.content.Context
import android.text.TextUtils
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import io.github.lengsukq.opalcast.prefs.ReceiverPrefs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * OpalCast companion design tokens — Apple/macOS Liquid Frosted Glass (液态毛玻璃) palette,
 * unified with OpalDesk (:helper), desktop, and browser receivers.
 */
data class OpalCastPalette(
    val isDark: Boolean,
    val bgCanvas: Int,
    val bgCard: Int,
    val bgElevated: Int,
    val border: Int,
    val borderStrong: Int,
    val inkPrimary: Int,
    val inkSecondary: Int,
    val inkMuted: Int,
    val accent: Int,
    val accentSoft: Int,
    val accentBorder: Int,
    val secondaryAccent: Int,
    val secondarySoft: Int,
    val amber: Int,
    val amberSoft: Int,
    val danger: Int,
    val dangerSoft: Int,
    val chipBg: Int,
    val inputBg: Int,
    val emerald: Int,
    val emeraldSoft: Int,
    val segmentedTrack: Int,
    val segmentedSelected: Int,
)

object OpalCastTheme {
    enum class CastIcon { DISCOVER, SETTINGS, REFRESH, QR_SCAN, COPY, BACK, LOGS }

    private val Dark = OpalCastPalette(
        isDark = true,
        bgCanvas = 0xFF202124.toInt(),
        bgCard = 0xF2363638.toInt(),
        bgElevated = 0xFF2C2C2E.toInt(),
        border = 0x2EFFFFFF,
        borderStrong = 0x40FFFFFF,
        inkPrimary = 0xFFF5F7FB.toInt(),
        inkSecondary = 0xFFA6AEBC.toInt(),
        inkMuted = 0xFF929EAE.toInt(),
        accent = 0xFF0A84FF.toInt(),
        accentSoft = 0x2E0A84FF,
        accentBorder = 0x660A84FF,
        secondaryAccent = 0xFF64D2FF.toInt(),
        secondarySoft = 0x2464D2FF,
        amber = 0xFFFF9F0A.toInt(),
        amberSoft = 0x29FF9F0A,
        danger = 0xFFFF453A.toInt(),
        dangerSoft = 0x29FF453A,
        chipBg = 0x16FFFFFF,
        inputBg = 0x5E090C14,
        emerald = 0xFF30D158.toInt(),
        emeraldSoft = 0x2930D158,
        segmentedTrack = 0x5A0A0D14,
        segmentedSelected = 0xCC3B4152.toInt(),
    )

    private val Light = OpalCastPalette(
        isDark = false,
        bgCanvas = 0xFFECEDEF.toInt(),
        bgCard = 0xF5FFFFFF.toInt(),
        bgElevated = 0xFFF5F5F7.toInt(),
        border = 0x240F172A,
        borderStrong = 0x380F172A,
        inkPrimary = 0xFF0F172A.toInt(),
        inkSecondary = 0xFF42526B.toInt(),
        inkMuted = 0xFF64748B.toInt(),
        accent = 0xFF005CBF.toInt(),
        accentSoft = 0x1F007AFF,
        accentBorder = 0x52007AFF,
        secondaryAccent = 0xFF0284C7.toInt(),
        secondarySoft = 0x1A0284C7,
        amber = 0xFFD97706.toInt(),
        amberSoft = 0x1CD97706,
        danger = 0xFFDC2626.toInt(),
        dangerSoft = 0x1ADC2626,
        chipBg = 0x120F172A,
        inputBg = 0x8CFFFFFF.toInt(),
        emerald = 0xFF16A34A.toInt(),
        emeraldSoft = 0x1A16A34A,
        segmentedTrack = 0x140F172A,
        segmentedSelected = 0xE0FFFFFF.toInt(),
    )

    fun resolve(ctx: Context): OpalCastPalette {
        val dark = when (ReceiverPrefs.getThemeMode(ctx)) {
            ReceiverPrefs.THEME_DARK -> true
            ReceiverPrefs.THEME_LIGHT -> false
            else -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
        return if (dark) Dark else Light
    }

    fun dp(ctx: Context, value: Int): Int =
        (value * ctx.resources.displayMetrics.density).roundToInt()

    fun roundedDrawable(
        ctx: Context,
        fillColor: Int,
        radiusDp: Int,
        strokeColor: Int = Color.TRANSPARENT,
        strokeDp: Float = 0f,
    ): GradientDrawable = GradientDrawable().apply {
        setColor(fillColor)
        cornerRadius = dp(ctx, radiusDp).toFloat()
        if (strokeDp > 0f && strokeColor != Color.TRANSPARENT) {
            setStroke(max(1, (strokeDp * ctx.resources.displayMetrics.density).roundToInt()), strokeColor)
        }
    }

    fun ambientCanvasBackground(ctx: Context, pal: OpalCastPalette): Drawable {
        val colors = if (pal.isDark) {
            intArrayOf(0xFF111C2D.toInt(), 0xFF171E2C.toInt(), 0xFF10151F.toInt())
        } else {
            intArrayOf(0xFFDDEAF8.toInt(), 0xFFF0F4FA.toInt(), 0xFFE6EDF7.toInt())
        }
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, colors)
    }

    private fun specularGlassDrawable(
        ctx: Context,
        pal: OpalCastPalette,
        radiusDp: Int,
        fillColors: IntArray,
        strokeColor: Int? = null,
        strokeWidthDp: Int = 1,
    ): Drawable {
        val radius = dp(ctx, radiusDp).toFloat()
        val rimColors = if (pal.isDark) {
            intArrayOf(0x5CFFFFFF, 0x1EFFFFFF, 0x26FFFFFF)
        } else {
            intArrayOf(0xFCFFFFFF.toInt(), 0x9CFFFFFF.toInt(), 0x5294A3B8)
        }
        val rim = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, rimColors).apply {
            cornerRadius = radius
            if (strokeColor != null) {
                setStroke(dp(ctx, strokeWidthDp).coerceAtLeast(1), strokeColor)
            }
        }
        val body = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, fillColors).apply {
            cornerRadius = (radius - dp(ctx, 1)).coerceAtLeast(0f)
        }
        val inset = dp(ctx, 1).coerceAtLeast(1)
        return LayerDrawable(arrayOf(rim, body)).apply {
            setLayerInset(1, inset, inset, inset, inset)
        }
    }

    /** Unified frosted-glass dialog builder matching OpalCast's Liquid Glass theme. */
    fun dialogBuilder(ctx: Context): OpalCastDialog.Builder = OpalCastDialog.Builder(ctx)

    /** Emphasized glass for screen headers and the active navigation destination. */
    fun featureSurface(ctx: Context, pal: OpalCastPalette, radiusDp: Int = 28): Drawable {
        val fill = if (pal.isDark) {
            intArrayOf(0xFF2A3C55.toInt(), 0xEF192536.toInt())
        } else {
            intArrayOf(0xFFFFFFFF.toInt(), 0xF0DDEBFE.toInt())
        }
        return specularGlassDrawable(ctx, pal, radiusDp, fill)
    }

    /** High-opacity tinted glass keeps controls legible above arbitrarily bright video. */
    fun videoChromeSurface(ctx: Context, radiusDp: Int = 22): Drawable =
        floatingBarSurface(ctx, Dark, radiusDp)

    private fun withPressFeedback(content: Drawable, tint: Int): Drawable =
        RippleDrawable(ColorStateList.valueOf(tint), content, null)

    /** Translucent frosted glass with specular rim sits on the home canvas, never on the video surface. */
    fun homeSurface(ctx: Context, pal: OpalCastPalette, interactive: Boolean = false): Drawable {
        val radiusDp = if (interactive) 20 else 26
        val fillColors = if (pal.isDark) {
            intArrayOf(0xD62B344B.toInt(), 0xD2141926.toInt())
        } else {
            intArrayOf(0xE8FFFFFF.toInt(), 0xBDEAF1FD.toInt())
        }
        fun pane(outline: Int? = null, emphasized: Boolean = false): Drawable =
            specularGlassDrawable(ctx, pal, radiusDp, fillColors, outline, if (emphasized) 2 else 1)

        if (!interactive) return pane()
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), pane(pal.accent, true))
            addState(intArrayOf(android.R.attr.state_pressed), pane(pal.accentBorder, true))
            addState(intArrayOf(), pane())
        }
        return withPressFeedback(states, pal.accentSoft)
    }

    /** Floating bottom capsule dock or wide sidebar rail matching OpalDesk's OpalConsoleBottomBar. */
    fun floatingBarSurface(ctx: Context, pal: OpalCastPalette, radiusDp: Int = 30): Drawable {
        val fillColors = if (pal.isDark) {
            intArrayOf(0xEE1D2434.toInt(), 0xE6131824.toInt())
        } else {
            intArrayOf(0xF5FFFFFF.toInt(), 0xEBF4F7FC.toInt())
        }
        return specularGlassDrawable(ctx, pal, radiusDp, fillColors)
    }

    /** Apple Settings-style section title placed outside grouped glass cards. */
    fun buildSectionTitle(ctx: Context, pal: OpalCastPalette, title: String): TextView = TextView(ctx).apply {
        text = title
        setTextColor(pal.inkSecondary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setPadding(dp(ctx, 5), dp(ctx, 9), dp(ctx, 5), dp(ctx, 2))
    }

    /** Frosted capsule status pill with leading dot, matching HostConsoleStatusPill. */
    fun buildStatusPill(
        ctx: Context,
        pal: OpalCastPalette,
        label: String,
        toneColor: Int,
        onClick: (() -> Unit)? = null,
    ): LinearLayout {
        val softBg = (toneColor and 0x00FFFFFF) or (if (pal.isDark) 0x28000000 else 0x1A000000)
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ctx, 36)
            background = roundedDrawable(ctx, softBg, 99)
            setPadding(dp(ctx, 12), dp(ctx, 6), dp(ctx, 12), dp(ctx, 6))
            if (onClick != null) {
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }
            addView(
                View(ctx).apply {
                    background = roundedDrawable(ctx, toneColor, 99)
                },
                LinearLayout.LayoutParams(dp(ctx, 6), dp(ctx, 6)).apply { marginEnd = dp(ctx, 6) },
            )
            addView(TextView(ctx).apply {
                text = label
                setTextColor(pal.inkPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            })
        }
    }

    /** Segmented pill track with elevated active thumb, replacing touching pill buttons. */
    fun <T> buildSegmentedTrack(
        ctx: Context,
        pal: OpalCastPalette,
        items: List<Pair<T, String>>,
        selectedValue: T,
        onSelect: (T) -> Unit,
    ): LinearLayout {
        val pad = dp(ctx, 3)
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedDrawable(ctx, pal.segmentedTrack, 99, pal.border, 0.7f)
            setPadding(pad, pad, pad, pad)
            items.forEachIndexed { idx, (value, label) ->
                val selected = value == selectedValue
                val itemView = TextView(ctx).apply {
                    text = label
                    setTextColor(if (selected) pal.inkPrimary else pal.inkSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = Typeface.create("sans-serif-medium", if (selected) Typeface.BOLD else Typeface.NORMAL)
                    gravity = Gravity.CENTER
                    minHeight = dp(ctx, 48)
                    isSelected = selected
                    isClickable = true
                    isFocusable = true
                    setPadding(dp(ctx, 5), dp(ctx, 4), dp(ctx, 5), dp(ctx, 4))
                    fun applyBg(focused: Boolean) {
                        background = when {
                            selected -> roundedDrawable(
                                ctx,
                                pal.segmentedSelected,
                                99,
                                if (focused) pal.accent else pal.border,
                                if (focused) 2f else 0.7f,
                            )
                            focused -> roundedDrawable(ctx, pal.chipBg, 99, pal.accent, 1.5f)
                            else -> null
                        }
                    }
                    applyBg(false)
                    if (selected) elevation = dp(ctx, 1).toFloat()
                    setOnFocusChangeListener { _, hasFocus -> applyBg(hasFocus) }
                    setOnClickListener { onSelect(value) }
                }
                addView(
                    itemView,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx > 0) marginStart = dp(ctx, 3)
                    },
                )
            }
        }
    }

    /** Crisp density-independent vector icon rendered via Canvas, matching OpalDesk's ConsoleNavIcon. */
    fun buildIconView(
        ctx: Context,
        icon: CastIcon,
        tintColor: Int,
        sizeDp: Int = 16,
    ): View {
        val px = dp(ctx, sizeDp)
        return object : View(ctx) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = tintColor
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                setMeasuredDimension(px, px)
            }
            override fun onDraw(canvas: Canvas) {
                val w = width.toFloat()
                val h = height.toFloat()
                paint.strokeWidth = (w * 0.095f).coerceAtLeast(2f)
                paint.style = Paint.Style.STROKE
                when (icon) {
                    CastIcon.DISCOVER -> {
                        val gap = w * 0.12f
                        val cell = (w - w * 0.16f - gap) / 2f
                        val r = w * 0.10f
                        val o = w * 0.08f
                        canvas.drawRoundRect(o, o, o + cell, o + cell, r, r, paint)
                        canvas.drawRoundRect(o + cell + gap, o, o + cell * 2 + gap, o + cell, r, r, paint)
                        canvas.drawRoundRect(o, o + cell + gap, o + cell, o + cell * 2 + gap, r, r, paint)
                        canvas.drawRoundRect(o + cell + gap, o + cell + gap, o + cell * 2 + gap, o + cell * 2 + gap, r, r, paint)
                    }
                    CastIcon.SETTINGS -> {
                        val ys = floatArrayOf(h * 0.25f, h * 0.50f, h * 0.75f)
                        val txs = floatArrayOf(w * 0.35f, w * 0.68f, w * 0.42f)
                        val r = w * 0.10f
                        for (i in 0..2) {
                            canvas.drawLine(w * 0.10f, ys[i], txs[i] - r, ys[i], paint)
                            canvas.drawLine(txs[i] + r, ys[i], w * 0.90f, ys[i], paint)
                            canvas.drawCircle(txs[i], ys[i], r, paint)
                        }
                    }
                    CastIcon.REFRESH -> {
                        val inset = w * 0.16f
                        val rect = RectF(inset, inset, w - inset, h - inset)
                        canvas.drawArc(rect, -55f, 285f, false, paint)
                        val ax = w * 0.72f
                        val ay = h * 0.20f
                        canvas.drawLine(ax, ay - h * 0.08f, ax + w * 0.12f, ay + h * 0.06f, paint)
                        canvas.drawLine(ax + w * 0.12f, ay + h * 0.06f, ax - w * 0.08f, ay + h * 0.10f, paint)
                    }
                    CastIcon.QR_SCAN -> {
                        val o = w * 0.14f
                        val c = w * 0.22f
                        canvas.drawLine(o, o + c, o, o, paint); canvas.drawLine(o, o, o + c, o, paint)
                        canvas.drawLine(w - o - c, o, w - o, o, paint); canvas.drawLine(w - o, o, w - o, o + c, paint)
                        canvas.drawLine(o, h - o - c, o, h - o, paint); canvas.drawLine(o, h - o, o + c, h - o, paint)
                        canvas.drawLine(w - o - c, h - o, w - o, h - o, paint); canvas.drawLine(w - o, h - o - c, w - o, h - o, paint)
                        canvas.drawLine(w * 0.24f, h * 0.50f, w * 0.76f, h * 0.50f, paint)
                    }
                    CastIcon.COPY -> {
                        val r = w * 0.10f
                        canvas.drawRoundRect(w * 0.32f, h * 0.16f, w * 0.84f, h * 0.68f, r, r, paint)
                        canvas.drawRoundRect(w * 0.16f, h * 0.32f, w * 0.68f, h * 0.84f, r, r, paint)
                    }
                    CastIcon.LOGS -> {
                        canvas.drawRoundRect(w * .18f, h * .1f, w * .82f, h * .9f, w * .1f, w * .1f, paint)
                        for (i in 0..2) {
                            val y = h * (.32f + i * .18f)
                            canvas.drawLine(w * .32f, y, w * .68f, y, paint)
                        }
                    }
                    CastIcon.BACK -> {
                        canvas.drawLine(w * 0.65f, h * 0.22f, w * 0.32f, h * 0.50f, paint)
                        canvas.drawLine(w * 0.32f, h * 0.50f, w * 0.65f, h * 0.78f, paint)
                    }
                }
            }
        }
    }

    /** Compact rounded icon button for refresh, QR scan, copy, and back actions. */
    fun buildIconButton(
        ctx: Context,
        pal: OpalCastPalette,
        icon: CastIcon,
        contentDesc: String,
        bgColor: Int = pal.chipBg,
        tintColor: Int = pal.inkPrimary,
        borderColor: Int = pal.border,
        sizeDp: Int = 36,
        iconDp: Int = 16,
        onClick: () -> Unit,
    ): LinearLayout = LinearLayout(ctx).apply {
        val sz = dp(ctx, sizeDp.coerceAtLeast(48))
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        contentDescription = contentDesc
        isClickable = true
        isFocusable = true
        minimumWidth = sz
        minimumHeight = sz
        fun iconBackground(focused: Boolean): Drawable = withPressFeedback(InsetDrawable(
            roundedDrawable(ctx, bgColor, 15, if (focused) pal.accent else borderColor,
                if (focused) 2f else if (borderColor != Color.TRANSPARENT) 0.8f else 0f),
            dp(ctx, 5),
        ), pal.accentSoft)
        background = iconBackground(false)
        setOnFocusChangeListener { _, focused -> background = iconBackground(focused) }
        addView(buildIconView(ctx, icon, tintColor, iconDp))
        setOnClickListener { onClick() }
    }

    fun buildBadge(
        ctx: Context,
        text: String,
        bgColor: Int,
        textColor: Int,
        borderColor: Int = Color.TRANSPARENT,
    ): TextView = TextView(ctx).apply {
        this.text = text
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        background = roundedDrawable(ctx, bgColor, 99, borderColor, if (borderColor != Color.TRANSPARENT) 0.8f else 0f)
        setPadding(dp(ctx, 7), dp(ctx, 2), dp(ctx, 7), dp(ctx, 2))
    }

    fun buildPillButton(
        ctx: Context,
        label: String,
        bgColor: Int,
        textColor: Int,
        borderColor: Int = Color.TRANSPARENT,
        bold: Boolean = true,
        onClick: () -> Unit,
    ): TextView = TextView(ctx).apply {
        text = label
        val palette = resolve(ctx)
        setTextColor(textColor)
        minHeight = dp(ctx, 48)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        isClickable = true
        isFocusable = true
        // 42dp visual control inside a 48dp touch and keyboard-focus target.
        fun buttonBackground(focused: Boolean): Drawable = withPressFeedback(InsetDrawable(
            roundedDrawable(ctx, bgColor, 18, if (focused) palette.accent else borderColor,
                if (focused) 2f else if (borderColor != Color.TRANSPARENT) 0.9f else 0f),
            0, dp(ctx, 3), 0, dp(ctx, 3),
        ), palette.accentSoft)
        background = buttonBackground(false)
        setOnFocusChangeListener { _, focused -> background = buttonBackground(focused) }
        setPadding(dp(ctx, 14), dp(ctx, 9), dp(ctx, 14), dp(ctx, 9))
        setOnClickListener { onClick() }
    }

    /** Commands wrap into spacious paired cells with consistent row and column spacing. */
    fun buildCommandGrid(ctx: Context, vararg commands: View): LinearLayout {
        val config = ctx.resources.configuration
        val columns = if (config.screenWidthDp / config.fontScale.coerceAtLeast(1f) >= 325) 2 else 1
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            commands.asList().chunked(columns).forEachIndexed { rowIndex, group ->
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                group.forEachIndexed { index, command ->
                    row.addView(command, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (index > 0) marginStart = dp(ctx, 10)
                    })
                }
                if (group.size < columns) {
                    row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(ctx, 10) })
                }
                addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (rowIndex > 0) topMargin = dp(ctx, 6)
                })
            }
        }
    }

    /** Responsive action strip: prevents 3+ buttons from squeezing on phone widths. */
    fun buildActionStrip(ctx: Context, vararg actions: View): LinearLayout {
        val config = ctx.resources.configuration
        val available = config.screenWidthDp / config.fontScale.coerceAtLeast(1f)
        val singleRow = when {
            actions.size <= 2 -> available >= 310
            else -> available >= 460 && (config.screenWidthDp < 720 || config.screenWidthDp >= 1000)
        }
        if (singleRow) {
            return LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                actions.forEachIndexed { index, action ->
                    addView(action, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (index > 0) marginStart = dp(ctx, 10)
                    })
                }
            }
        }
        if (actions.size == 3 && available >= 310) {
            return LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(actions[0], LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                val secondaryRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(actions[1], LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(actions[2], LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(ctx, 10)
                    })
                }
                addView(secondaryRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(ctx, 6)
                })
            }
        }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            actions.forEachIndexed { index, action ->
                addView(action, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (index > 0) topMargin = dp(ctx, 6)
                })
            }
        }
    }
}
