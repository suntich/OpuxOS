package io.github.lengsukq.opalcast.ui

import io.github.lengsukq.opaldesk.l10n.packString

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opalcast.compat.AndroidApiCompat
import io.github.lengsukq.opalcast.net.UsbTetherDiscovery
import io.github.lengsukq.opalcast.prefs.ReceiverLocalePolicy
import io.github.lengsukq.opalcast.prefs.ReceiverPrefs

internal const val REQ_CAST_LABS = 203
private const val EXTRA_LAB_TARGET = "lab_target"

internal enum class CastLabTarget { OVERVIEW, USB, AV1 }

@Suppress("DEPRECATION") // Activity results support the receiver's Android 5 minimum.
internal fun CastHomeActivity.openCastLabs(target: CastLabTarget) {
    startActivityForResult(
        Intent(this, CastLabsActivity::class.java).putExtra(EXTRA_LAB_TARGET, target.name),
        REQ_CAST_LABS,
    )
}

internal fun CastHomeActivity.buildCastLabsLink(pal: OpalCastPalette, target: CastLabTarget): View {
    val (title, subtitle) = when (target) {
        CastLabTarget.OVERVIEW -> R.string.labs_title to R.string.labs_home_hint
        CastLabTarget.USB -> R.string.labs_usb_title to R.string.labs_destination
        CastLabTarget.AV1 -> R.string.home_codec_av1 to R.string.labs_destination
    }
    val row = buildSectionCard(pal, getString(title), getString(subtitle)) {
        it.addView(TextView(this).apply { text = "›"; setTextColor(pal.inkSecondary); textSize = 21f })
    }
    row.background = OpalCastTheme.homeSurface(this, pal, interactive = true)
    row.minimumHeight = dp(48)
    row.isFocusable = true
    row.setOnClickListener { openCastLabs(target) }
    return row
}

/** Independent receiver preferences. No host settings or active sessions are modified here. */
class CastLabsActivity : Activity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(ReceiverLocalePolicy.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_OK) // Refresh discovery and the effective codec when returning.
        val targetName = intent.getStringExtra(EXTRA_LAB_TARGET)
        val target = CastLabTarget.entries.firstOrNull { it.name == targetName } ?: CastLabTarget.OVERVIEW
        render(target)
    }

    private fun render(target: CastLabTarget, scrollY: Int? = null) {
        val pal = OpalCastTheme.resolve(this)
        AndroidApiCompat.applyHomeEdgeToEdge(this, pal.isDark, pal.bgCanvas)
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val shell = FrameLayout(this).apply { background = OpalCastTheme.ambientCanvasBackground(this@CastLabsActivity, pal) }
        AndroidApiCompat.applySafeAreaPadding(shell)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(12), px(16), px(24))
        }
        val contentWidth = minOf(resources.configuration.screenWidthDp, 620)
        shell.addView(scroll, FrameLayout.LayoutParams(px(contentWidth), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        scroll.addView(content)
        content.addView(labHeader(pal), margins())
        val intro = buildCastSectionCard(this, pal, packString(R.string.labs_intro), packString(R.string.labs_scope)) { row ->
            row.addView(OpalCastTheme.buildBadge(this, "Beta", pal.amberSoft, pal.inkPrimary, pal.amber))
        }
        intro.background = OpalCastTheme.featureSurface(this, pal)
        content.addView(intro, margins())
        val labView = addExperimentCards(content, pal, scroll, target)
        setContentView(shell)
        scroll.post {
            if (scrollY != null) {
                scroll.scrollTo(0, scrollY)
            } else if (labView != null) {
                val rect = Rect(0, 0, labView.width, labView.height)
                content.offsetDescendantRectToMyCoords(labView, rect)
                scroll.scrollTo(0, (rect.top - px(8)).coerceAtLeast(0))
            }
        }
    }

    private fun labHeader(pal: OpalCastPalette): View {
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(OpalCastTheme.buildIconButton(
                this@CastLabsActivity, pal, OpalCastTheme.CastIcon.BACK,
                packString(R.string.labs_back), sizeDp = 48, iconDp = 18, onClick = { finish() },
            ))
            addView(TextView(this@CastLabsActivity).apply {
                text = packString(R.string.labs_title)
                textSize = 28f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(pal.inkPrimary)
                if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = px(10) })
        }
    }

    private fun addExperimentCards(
        content: LinearLayout,
        pal: OpalCastPalette,
        scroll: ScrollView,
        target: CastLabTarget,
    ): View? {
        val reset = OpalCastTheme.buildPillButton(this, packString(R.string.labs_restore), pal.chipBg, pal.inkPrimary, pal.border) {
            OpalCastTheme.dialogBuilder(this)
                .setTitle(R.string.labs_restore)
                .setMessage(R.string.labs_restore_hint)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    ReceiverPrefs.resetLabExperiments(this)
                    UsbTetherDiscovery.stop()
                    render(target, scroll.scrollY)
                }.show()
        }
        reset.minimumHeight = px(48)
        fun updateReset() {
            reset.isEnabled = ReceiverPrefs.isUsbTetherEnabled(this) || ReceiverPrefs.isAv1ExperimentEnabled(this)
            reset.alpha = if (reset.isEnabled) 1f else .48f
        }
        val usb = labSwitchCard(
            pal, R.string.labs_connection, R.string.labs_usb_title, R.string.labs_usb_hint,
            checked = ReceiverPrefs.isUsbTetherEnabled(this),
        ) {
            ReceiverPrefs.setUsbTetherEnabled(this, it)
            if (!it) UsbTetherDiscovery.stop()
            updateReset()
        }
        val av1Supported = AndroidApiCompat.probeLocalHardwareDecoders().hasHardwareAv1
        val av1Enabled = ReceiverPrefs.isAv1ExperimentEnabled(this)
        val av1 = labSwitchCard(
            pal, R.string.labs_video, R.string.home_codec_av1,
            when {
                av1Supported -> R.string.labs_av1_hint
                av1Enabled -> R.string.labs_av1_saved_unavailable
                else -> R.string.labs_av1_unavailable
            },
            checked = av1Enabled, canEnable = av1Supported,
        ) {
            if (!it || av1Supported) ReceiverPrefs.setAv1ExperimentEnabled(this, it)
            if (!av1Supported) render(target, scroll.scrollY) else updateReset()
        }
        content.addView(usb, margins())
        content.addView(av1, margins())
        content.addView(reset, margins())
        updateReset()
        return when (target) {
            CastLabTarget.OVERVIEW -> null
            CastLabTarget.USB -> usb
            CastLabTarget.AV1 -> av1
        }
    }

    private fun labSwitchCard(
        pal: OpalCastPalette,
        title: Int,
        name: Int,
        hint: Int,
        checked: Boolean,
        canEnable: Boolean = true,
        onToggle: (Boolean) -> Unit,
    ): View = buildCastSectionCard(this, pal, getString(title), "").apply {
        addView(Switch(this@CastLabsActivity).apply {
            text = getString(name)
            textSize = 14f
            setTextColor(pal.inkPrimary)
            showText = false
            minHeight = px(48)
            isChecked = checked
            isEnabled = canEnable || checked
            if (Build.VERSION.SDK_INT >= 23) {
                thumbTintList = ColorStateList.valueOf(Color.WHITE)
                trackTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(pal.accent, pal.borderStrong),
                )
            }
            setOnCheckedChangeListener { _, value ->
                onToggle(value)
                isEnabled = canEnable || value
            }
        }, margins())
        addView(TextView(this@CastLabsActivity).apply {
            text = getString(hint)
            textSize = 12f
            setTextColor(pal.inkSecondary)
        })
    }

    private fun px(dp: Int): Int = OpalCastTheme.dp(this, dp)
    private fun margins() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = px(10)
    }
}
