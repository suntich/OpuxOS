package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.ui.packText

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.ui.ConsoleSectionKeys as Keys
import io.github.lengsukq.opaldesk.search.SpotlightItem

internal enum class ConsoleSettingsPage(val zh: String, val en: String, vararg val sections: String) {
    DESKTOP("桌面与启动", "Desktop & startup", Keys.STARTUP_APPS, Keys.SYSTEM_HOME, Keys.SLOTS_AUTO_LAYOUT),
    MEDIA("音频与媒体", "Audio & media", Keys.AUDIO_MEDIA),
    COMPANION("通知与设备协同", "Notifications & devices", Keys.NOTIFICATIONS_COMPANION),
    BACKUP("备份与恢复", "Backup & restore", Keys.BACKUP),
    LABS("实验室", "Labs", Keys.LABS, Keys.USB_TETHER_BETA, Keys.LABS_AV1, Keys.LABS_GESTURES, Keys.LABS_PERIPHERAL, Keys.LABS_MOONLIGHT),
    LANGUAGE("语言", "Language", Keys.LANGUAGE),
    ADVANCED("高级设置与自动化", "Advanced & automation", Keys.ENGINE_LOWLEVEL, Keys.AUTOMATION),
    MAINTENANCE("诊断与维护", "Diagnostics & maintenance", Keys.MAINTENANCE),
    ABOUT("关于与更新", "About & updates", Keys.APP_UPDATE_GUIDE);

    fun title(isZh: Boolean) = packText("console.settings." + name.lowercase(java.util.Locale.ROOT), en, zh, isZh)

    companion object {
        fun forSection(key: String) = entries.firstOrNull { key in it.sections }
    }
}

@Composable
internal fun SettingsLink(
    icon: ChromeGlyph,
    label: String,
    summary: String = "",
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(OpalShapes.control)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(32.dp).clip(OpalShapes.control).background(OpalPalette.AccentBlue.copy(alpha = .11f)),
            contentAlignment = Alignment.Center) {
            OpalGlyphIcon(icon, OpalPalette.AccentBlue, 18.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            OpalText(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (summary.isNotBlank()) OpalText(summary, fontSize = 12.sp, color = OpalPalette.TextSecondary)
        }
        if (icon != ChromeGlyph.BACK) OpalText("›", fontSize = 20.sp, color = OpalPalette.TextMuted)
    }
}

internal fun SpotlightItem.withSettingsDestination(zh: Boolean): SpotlightItem {
    val key = sectionKey ?: return this
    val page = ConsoleSettingsPage.forSection(key)
    val english = when (key) {
        Keys.SYSTEM_HOME -> "Default home app"
        Keys.STARTUP_APPS -> "Startup & app list"
        Keys.SLOTS_AUTO_LAYOUT -> "Profiles & automatic layout"
        Keys.ENGINE_LOWLEVEL -> "Input routing & display limits"
        Keys.AUTOMATION -> "MCP automation"
        Keys.MAINTENANCE -> "Close windows, stop engine or uninstall"
        Keys.AUDIO_MEDIA -> "Audio routing, microphone & camera"
        Keys.NOTIFICATIONS_COMPANION -> "Notifications, calls & Bluetooth"
        Keys.APP_UPDATE_GUIDE -> "Updates, guides & FAQ"
        Keys.LANGUAGE -> "Language"
        Keys.BACKUP -> "Backup & restore"
        Keys.LABS -> "Labs"
        Keys.USB_TETHER_BETA -> "USB tethering (Beta)"
        Keys.LABS_AV1 -> "Prefer AV1 when receiving"
        Keys.LABS_GESTURES -> "External navigation gestures"
        Keys.LABS_PERIPHERAL -> "Native peripheral routing"
        Keys.LABS_MOONLIGHT -> "Moonlight streaming"
        Keys.FPS_DPI -> "Frame rate, DPI & display quality"
        Keys.CUSTOM_RESOLUTION -> "Custom resolution"
        Keys.PER_APP_DPI -> "Per-app DPI"
        Keys.PERIPHERALS_WALLPAPER -> "Peripherals & wallpaper"
        Keys.EXTERNAL_DISPLAY -> "External display"
        Keys.APPEARANCE -> "Appearance"
        Keys.DEX_IME -> "Keyboard & input method"
        Keys.KEYBOARD_SHORTCUTS -> "Keyboard shortcuts"
        else -> return this
    }
    val path = if (page == null) {
        packText("ui.console_settings_page.display_peripherals.bd9d30b0", "Display & peripherals", "显示与外设", zh)
    } else if (zh) "设置 › ${page.zh}" else "Settings › ${page.en}"
    return copy(
        title = if (zh) title else english,
        subtitle = if (zh) "$path · $subtitle" else path,
        badge = if (zh || badge.all { it.code < 128 }) badge else "",
        keywords = keywords + listOf(title, english, page?.zh.orEmpty(), page?.en.orEmpty()).filter { it.isNotEmpty() },
    )
}
