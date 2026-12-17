package io.github.lengsukq.opalcast.ui

import io.github.lengsukq.opaldesk.l10n.packString

import io.github.lengsukq.opaldesk.l10n.packText

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opalcast.compat.AndroidApiCompat
import io.github.lengsukq.opalcast.policy.ReceiverPolicy
import io.github.lengsukq.opalcast.prefs.ReceiverPrefs

/**
 * Pure Android Framework View card and selector builders extracted from [CastHomeActivity]:
 * section card chrome, codec/theme/language segmented controls, and the About/Project card.
 */
internal fun buildCastSectionCard(
    context: Context,
    pal: OpalCastPalette,
    title: String,
    subtitle: String,
    headerExtra: ((LinearLayout) -> Unit)? = null,
): LinearLayout {
    val dp = { v: Int -> OpalCastTheme.dp(context, v) }
    val card = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = OpalCastTheme.homeSurface(context, pal)
        elevation = dp(4).toFloat()
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }
    val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val textCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    textCol.addView(TextView(context).apply {
        text = title
        setTextColor(pal.inkPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    })
    if (subtitle.isNotBlank()) {
        textCol.addView(TextView(context).apply {
            text = subtitle
            setTextColor(pal.inkSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(2)
        })
    }
    row.addView(
        textCol,
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) },
    )
    headerExtra?.invoke(row)
    card.addView(row)
    return card
}

internal fun buildCastCodecSelectorRow(
    context: Context,
    pal: OpalCastPalette,
    onChanged: () -> Unit,
): LinearLayout {
    val cur = ReceiverPrefs.getVideoCodecPref(context)
    val items = listOf(
        ReceiverPolicy.CODEC_PREF_AUTO to context.packString(R.string.home_codec_auto),
        ReceiverPolicy.CODEC_PREF_H264 to context.packString(R.string.home_codec_h264),
        ReceiverPolicy.CODEC_PREF_HEVC to context.packString(R.string.home_codec_hevc),
    )
    return OpalCastTheme.buildSegmentedTrack(context, pal, items, cur) { pref ->
        if (ReceiverPrefs.getVideoCodecPref(context) != pref) {
            ReceiverPrefs.setVideoCodecPref(context, pref)
            onChanged()
        }
    }
}

internal fun buildCastBitrateSelectorRow(
    context: Context,
    pal: OpalCastPalette,
    onChanged: () -> Unit,
): LinearLayout {
    val cur = ReceiverPrefs.getPreferredBitrateKbps(context)
    val items = ReceiverPrefs.BITRATE_PRESETS_KBPS.map { kbps ->
        kbps to if (kbps == 0) context.packString(R.string.workspace_auto) else "${kbps / 1000} Mbps"
    }
    val config = context.resources.configuration
    val availableDp = config.screenWidthDp / config.fontScale.coerceAtLeast(1f)
    val columns = if (availableDp < 360) 2 else 4
    return LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        items.chunked(columns).forEachIndexed { index, group ->
            addView(OpalCastTheme.buildSegmentedTrack(context, pal, group, cur) { kbps ->
                if (ReceiverPrefs.getPreferredBitrateKbps(context) != kbps) {
                    ReceiverPrefs.setPreferredBitrateKbps(context, kbps)
                    onChanged()
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (index > 0) topMargin = OpalCastTheme.dp(context, 5)
            })
        }
    }
}

internal fun buildCastThemeSelectorRow(
    context: Context,
    pal: OpalCastPalette,
    onChanged: () -> Unit,
): LinearLayout {
    val cur = ReceiverPrefs.getThemeMode(context)
    val items = listOf(
        ReceiverPrefs.THEME_SYSTEM to context.packString(R.string.home_theme_system),
        ReceiverPrefs.THEME_LIGHT to context.packString(R.string.home_theme_light),
        ReceiverPrefs.THEME_DARK to context.packString(R.string.home_theme_dark),
    )
    return OpalCastTheme.buildSegmentedTrack(context, pal, items, cur) { mode ->
        if (ReceiverPrefs.getThemeMode(context) != mode) {
            ReceiverPrefs.setThemeMode(context, mode)
            onChanged()
        }
    }
}

internal fun buildCastLanguageSelectorRow(
    activity: Activity,
    pal: OpalCastPalette,
): LinearLayout {
    return buildReceiverLanguagePacksView(activity, pal)
}

internal fun buildCastProjectAboutCard(
    activity: Activity,
    pal: OpalCastPalette,
): LinearLayout {
    val dp = { v: Int -> OpalCastTheme.dp(activity, v) }
    val card = buildCastSectionCard(
        activity,
        pal,
        activity.packString(R.string.home_about_title),
        activity.packString(R.string.home_about_subtitle),
    )

    // OpalCast receiver version & in-app update box
    val chinese = activity.resources.configuration.locale.language == "zh"
    val updateBox = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = OpalCastTheme.roundedDrawable(activity, pal.bgElevated, 14, pal.border, 0.8f)
        setPadding(dp(12), dp(10), dp(12), dp(10))
    }
    val updateTitleRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    updateTitleRow.addView(
        TextView(activity).apply {
            text = activity.packString(R.string.app_name)
            setTextColor(pal.inkPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) },
    )
    updateTitleRow.addView(
        OpalCastTheme.buildBadge(
            activity,
            "v${io.github.lengsukq.opalcast.BuildConfig.VERSION_NAME}",
            pal.accentSoft,
            pal.accent,
            pal.accentBorder,
        ),
    )
    updateBox.addView(updateTitleRow)
    val updateBtnRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    updateBtnRow.addView(
        OpalCastTheme.buildPillButton(
            activity,
            packText("ui.cast_home_cards.check_for_updates.eefa2e9d", "Check for updates", "检查更新", chinese),
            pal.accent,
            Color.WHITE,
        ) { CastUpdate.check(activity) },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) },
    )
    updateBtnRow.addView(
        OpalCastTheme.buildPillButton(
            activity,
            if (chinese) "安装缓存更新" else "Install cached",
            pal.chipBg,
            pal.inkSecondary,
            pal.border,
            bold = false,
        ) { CastUpdate.installCached(activity) },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
    )
    updateBox.addView(
        updateBtnRow,
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        },
    )
    card.addView(
        updateBox,
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        },
    )

    // Host sender (OpalDesk) introduction box
    val hostBox = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = OpalCastTheme.roundedDrawable(activity, pal.bgElevated, 14, pal.accentBorder, 0.8f)
        setPadding(dp(12), dp(10), dp(12), dp(10))
    }
    val hostTitleRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    hostTitleRow.addView(
        TextView(activity).apply {
            text = activity.packString(R.string.home_about_host_title)
            setTextColor(pal.inkPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) },
    )
    hostTitleRow.addView(
        OpalCastTheme.buildBadge(
            activity,
            activity.packString(R.string.home_about_host_badge),
            pal.accentSoft,
            pal.accent,
            pal.accentBorder,
        ),
    )
    hostBox.addView(hostTitleRow)

    hostBox.addView(
        TextView(activity).apply {
            text = activity.packString(R.string.home_about_host_desc)
            setTextColor(pal.inkSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setLineSpacing(dp(2).toFloat(), 1f)
        },
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        },
    )
    hostBox.addView(
        TextView(activity).apply {
            text = activity.packString(R.string.home_about_host_tip)
            setTextColor(pal.inkMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        },
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(5)
        },
    )
    card.addView(
        hostBox,
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(9)
        },
    )

    // Showcase / Intro page (includes download links)
    card.addView(
        buildCastProjectLinkBlock(
            activity = activity,
            pal = pal,
            title = activity.packString(R.string.home_about_intro_title),
            url = ReceiverPolicy.PROJECT_INTRO_URL,
            openLabel = activity.packString(R.string.home_about_intro_open),
            openBg = pal.accent,
            openText = Color.WHITE,
            openBorder = Color.TRANSPARENT,
        ),
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        },
    )

    // GitHub open-source repository
    card.addView(
        buildCastProjectLinkBlock(
            activity = activity,
            pal = pal,
            title = activity.packString(R.string.home_about_github_title),
            url = ReceiverPolicy.PROJECT_GITHUB_URL,
            openLabel = activity.packString(R.string.home_about_github_open),
            openBg = pal.secondarySoft,
            openText = pal.secondaryAccent,
            openBorder = pal.secondaryAccent,
        ),
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        },
    )

    // QQ community channel entry (matching host OpalDesk app)
    val qqBox = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = OpalCastTheme.roundedDrawable(activity, pal.bgElevated, 14, pal.border, 0.8f)
        setPadding(dp(12), dp(10), dp(12), dp(10))
    }
    qqBox.addView(TextView(activity).apply {
        text = activity.packString(R.string.home_about_qq_title_fmt)
        setTextColor(pal.inkPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    })
    qqBox.addView(
        TextView(activity).apply {
            text = activity.packString(R.string.home_about_qq_subtitle)
            setTextColor(pal.inkMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        },
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(2)
        },
    )
    val qqBtnRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    qqBtnRow.addView(
        OpalCastTheme.buildPillButton(
            activity,
            activity.packString(R.string.home_about_qq_join),
            pal.secondarySoft,
            pal.secondaryAccent,
            pal.secondaryAccent,
        ) {
            joinCastCommunityQqChannel(activity)
        },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) },
    )
    qqBtnRow.addView(
        OpalCastTheme.buildIconButton(
            activity,
            pal,
            OpalCastTheme.CastIcon.COPY,
            activity.packString(R.string.home_about_qq_copy),
            bgColor = pal.chipBg,
            tintColor = pal.inkSecondary,
            borderColor = pal.border,
            sizeDp = 38,
            iconDp = 16,
        ) {
            copyCastTextToClipboard(activity, "OpalDesk QQ Channel", ReceiverPolicy.COMMUNITY_QQ_CHANNEL_URL)
        },
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
    )
    qqBox.addView(
        qqBtnRow,
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        },
    )
    card.addView(
        qqBox,
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        },
    )

    return card
}

internal fun joinCastCommunityQqChannel(activity: Activity) {
    val channelUrl = ReceiverPolicy.COMMUNITY_QQ_CHANNEL_URL
    runCatching {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("OpalDesk QQ Channel", channelUrl))
    }
    val uri = Uri.parse(channelUrl)
    val launched = runCatching {
        activity.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
    val msg = if (launched) {
        activity.packString(R.string.home_about_qq_opening_fmt)
    } else {
        activity.packString(R.string.home_about_qq_copied_fmt)
    }
    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
}

private fun buildCastProjectLinkBlock(
    activity: Activity,
    pal: OpalCastPalette,
    title: String,
    url: String,
    openLabel: String,
    openBg: Int,
    openText: Int,
    openBorder: Int,
): LinearLayout {
    val dp = { v: Int -> OpalCastTheme.dp(activity, v) }
    val box = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = OpalCastTheme.roundedDrawable(activity, pal.bgElevated, 14, pal.border, 0.8f)
        setPadding(dp(12), dp(10), dp(12), dp(10))
    }
    box.addView(TextView(activity).apply {
        text = title
        setTextColor(pal.inkPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    })
    box.addView(
        TextView(activity).apply {
            text = url
            setTextColor(pal.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        },
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(2)
        },
    )
    val btnRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    btnRow.addView(
        OpalCastTheme.buildPillButton(activity, openLabel, openBg, openText, openBorder) {
            openCastExternalUrl(activity, url)
        },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) },
    )
    btnRow.addView(
        OpalCastTheme.buildIconButton(
            activity,
            pal,
            OpalCastTheme.CastIcon.COPY,
            activity.packString(R.string.home_about_copy_url),
            bgColor = pal.chipBg,
            tintColor = pal.inkSecondary,
            borderColor = pal.border,
            sizeDp = 38,
            iconDp = 16,
        ) {
            copyCastTextToClipboard(activity, title, url)
        },
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
    )
    box.addView(
        btnRow,
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        },
    )
    return box
}

private fun openCastExternalUrl(activity: Activity, url: String) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(intent)
    } catch (_: Throwable) {
        copyCastTextToClipboard(activity, activity.packString(R.string.home_about_link_label), url)
        Toast.makeText(activity, activity.packString(R.string.home_about_no_browser_toast), Toast.LENGTH_LONG).show()
    }
}

private fun copyCastTextToClipboard(context: Context, label: String, text: String) {
    try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, context.packString(R.string.common_copied_fmt, text), Toast.LENGTH_SHORT).show()
    } catch (_: Throwable) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }
}
