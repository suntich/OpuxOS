package io.github.lengsukq.opaldesk.widgets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import io.github.lengsukq.opaldesk.l10n.AndroidPackLocale
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.ui.OpalButton
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.resourcepacks.ResourcePack
import io.github.lengsukq.opaldesk.ui.packText

private const val METRIC_INTERVAL_SECONDS = 30
private val extensionLanguageKeys = linkedSetOf(
    "extensions.title", "extensions.official", "extensions.components", "extensions.languages",
    "extensions.installed", "extensions.language_priority", "extensions.community_widgets",
    "language.follow_system", "language.priority_first", "language.priority_second", "language.priority_third",
)

@Composable
internal fun CommunityDesktopWidget(
    instance: DesktopWidgetInstance,
    apps: List<WidgetAppShortcut>,
    callbacks: DesktopWidgetCallbacks,
    editing: Boolean,
    zh: Boolean,
) {
    val config = remember(instance.configJson) { instance.options() }
    val widgets = rememberCommunityWidgets()
    val definition = widgets[CommunityWidgetRef.fromConfig(config)]?.takeIf { it.canAddDesktop }
    if (definition == null) {
        MissingCommunityWidget(zh)
        return
    }
    if (definition.action == "none") {
        CommunityWidgetBody(definition, zh)
        return
    }
    val currentEditing = rememberUpdatedState(editing)
    val currentConfig = rememberUpdatedState(instance.configJson)
    val currentApps = rememberUpdatedState(apps)
    val selected = remember(config, definition, apps) { configuredCommunityApps(config, definition, apps) }
    val stillAllowed = {
        !currentEditing.value && currentConfig.value == instance.configJson &&
            definition.isActionCurrent(AndroidPackLocale.current()?.currentVerifiedPacks())
    }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        OpalText(definition.title, fontSize = 14.sp, maxLines = 2, fontWeight = FontWeight.SemiBold)
        val ready = definition.actionSlots == 0 || selected.size == definition.actionSlots
        val actionLabel = when (definition.action) {
            "open_settings" -> packText("ui.community_widget_views.open_settings.d279b744", "Open settings", "打开设置", zh)
            "launch_group" -> packText("ui.community_widget_views.launch_group.cc5de183", "Launch group", "启动应用组合", zh)
            else -> packText("ui.community_widget_views.launch_selected_app.867e6ccf", "Launch selected app", "启动所选应用", zh)
        }
        OpalButton(actionLabel, {
            if (!stillAllowed()) return@OpalButton
            if (definition.action == "open_settings") callbacks.onOpenSettings()
            else configuredCommunityApps(config, definition, currentApps.value)
                .takeIf { it.size == definition.actionSlots && it.isNotEmpty() }
                ?.let { callbacks.onLaunchCommunityApps(it, stillAllowed) }
        }, compact = true, enabled = ready && !editing)
        if (!ready) OpalText(packText("ui.community_widget_views.edit_to_choose_applications.b3b9bd86", "Edit to choose applications", "进入编辑后选择应用", zh),
            fontSize = 11.sp, color = OpalPalette.TextSecondary)
    }
}

@Composable
internal fun CommunityWidgetBody(widget: CommunityWidget, zh: Boolean, dock: Boolean = false, preview: Boolean = false) {
    if (widget.action != "none") {
        OpalText(widget.title, fontSize = 13.sp, maxLines = 2)
        return
    }
    val time = if (preview) DockTelemetrySnapshot.previewSample()
        else if (widget.bindings.any { it == "clock" || it == "date" })
            rememberWidgetReading(WidgetFeed.CLOCK, METRIC_INTERVAL_SECONDS).dock else null
    val charge = if (preview) DockTelemetrySnapshot.previewSample()
        else if ("battery" in widget.bindings) rememberWidgetReading(WidgetFeed.BATTERY, METRIC_INTERVAL_SECONDS).dock else null
    val color = widget.accent.color(OpalPalette.isDark, 0)
    Column(modifier = Modifier.padding(if (dock) 4.dp else 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (!dock) OpalText(widget.title, fontSize = 12.sp, maxLines = 2, color = OpalPalette.TextSecondary)
        BoxWithConstraints {
            val labels = widget.bindings.map { binding -> when (binding) {
                "clock" -> time?.timeText.orEmpty()
                "date" -> if (zh) time?.dateShortZh.orEmpty() else time?.dateShortEn.orEmpty()
                "battery" -> charge?.batteryText.orEmpty()
                else -> ""
            } }
            if (maxWidth < 96.dp && labels.size > 1)
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    labels.forEach { label -> OpalText(label, fontSize = 11.sp, maxLines = 1, color = color) }
                }
            else Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                labels.forEach { label -> OpalText(label, fontSize = if (dock) 11.sp else 17.sp,
                    maxLines = 1, color = color, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

@Composable
internal fun MissingCommunityWidget(zh: Boolean) {
    OpalText(packText("extensions.widget_missing", "Component unavailable", "组件未安装或未启用", zh),
        fontSize = 11.sp, maxLines = 2, color = OpalPalette.TextSecondary)
}

@Composable
internal fun CommunityPackPreview(pack: ResourcePack, zh: Boolean) {
    when (pack.metadata.type) {
        "theme" -> CommunityTheme.appearance(pack)?.let {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.foundation.layout.Box(
                    Modifier.size(22.dp).clip(CircleShape).background(it.accent.color(OpalPalette.isDark, 0)))
                OpalText(it.glass.name + " · " + it.icons.name, fontSize = 12.sp, color = OpalPalette.TextSecondary)
            }
        }
        "language" -> {
            val messages = pack.content.getJSONObject("messages")
            val count = messages.keys().asSequence().count { it.startsWith("android-host.") }
            OpalText(pack.content.getString("nativeName") + " · " +
                packText("ui.community_widget_views.arg1_host_translations.bac1d9aa", "{arg1} host translations", "主端 {arg1} 条译文", zh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(count))),
                fontSize = 12.sp, color = OpalPalette.TextSecondary)
            val missing = extensionLanguageKeys.count { messages.optString("android-host.$it").isBlank() }
            if (missing > 0) OpalText(packText("ui.community_widget_views.arg1_extension_center_labels_use.a70b7452", "{arg1} Extension Center labels use the next language.", "扩展中心基础词条缺 {arg1} 项，将按优先顺序回退。", zh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(missing))), fontSize = 11.sp,
                color = OpalPalette.TextMuted)
        }
        else -> communityWidgets(pack).take(6).forEach { widget ->
            if (widget.canAddDesktop || widget.canAddDock) CommunityWidgetBody(widget, zh, preview = true)
        }
    }
}
