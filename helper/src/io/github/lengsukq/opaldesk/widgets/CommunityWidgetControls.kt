package io.github.lengsukq.opaldesk.widgets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.ui.packText
import io.github.lengsukq.opaldesk.prefs.DockCustomizationStore
import io.github.lengsukq.opaldesk.ui.OpalButton
import io.github.lengsukq.opaldesk.ui.OpalGlassCard
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.OpalTextInput
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun CommunityWidgetStore(query: String, zh: Boolean, onOpenExtensionCenter: (() -> Unit)? = null) {
    val context = LocalContext.current
    val dock by DockCustomizationStore.observe(context).collectAsState()
    val widgets = rememberCommunityWidgets().values.filter { it.title.contains(query.trim(), ignoreCase = true) }
    var rejected by remember { mutableStateOf(false) }
    if (widgets.isEmpty()) {
        OpalText(packText("extensions.no_widget", "No installed community components", "还没有已安装的社区组件", zh),
            color = OpalPalette.TextSecondary, fontSize = 12.sp)
        if (onOpenExtensionCenter != null)
            OpalButton(packText("ui.community_widget_controls.open_extension_center.51cca3b8", "Open Extension Center", "前往扩展中心", zh), onOpenExtensionCenter, compact = true)
        return
    }
    if (rejected) OpalText(packText("ui.community_widget_controls.could_not_add_to_the.ab60fd21", "Could not add to the current desktop. Check the active slot or layout.", "无法添加至当前桌面。请检查槽位或已有布局。", zh), color = OpalPalette.AccentDanger)
    widgets.forEach { widget ->
        OpalGlassCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OpalText(widget.title, fontSize = 14.sp)
                CommunityWidgetBody(widget, zh, preview = true)
                if (widget.canAddDesktop) OpalButton(
                    packText("ui.community_widget_controls.add_to_desktop.04d9d5c2", "Add to desktop", "添加到桌面", zh),
                    {
                        rejected = DesktopWidgetStore.addWidget(context, DesktopWidgetType.COMMUNITY_COMPONENT,
                            widget.ref.configJson(), expectedSlot = DesktopWidgetStore.activeSlotId()) == null
                    },
                    compact = true,
                )
                if (widget.canAddDock) {
                    val active = widget.ref.dockId in dock.dockWidgetIds
                    OpalButton(if (active) (if (zh) "从 Dock 移除" else "Remove from Dock")
                        else (packText("ui.community_widget_controls.add_to_dock.c84c3268", "Add to Dock", "添加到 Dock", zh)),
                        { DockCustomizationStore.toggleDockWidget(context, widget.ref.dockId) },
                        compact = true, filled = false)
                }
            }
        }
    }
}

@Composable
internal fun CommunityWidgetSettings(
    config: JSONObject,
    apps: List<WidgetAppShortcut>,
    zh: Boolean,
    onChange: ((JSONObject) -> Unit) -> Unit,
) {
    val widget = rememberCommunityWidgets()[CommunityWidgetRef.fromConfig(config)]
    if (widget == null) { MissingCommunityWidget(zh); return }
    if (widget.actionSlots == 0) return
    val slots = widget.actionSlots
    val stored = config.optJSONArray("apps")
    val available = remember(apps) { apps.map { it.appKey }.toSet() }
    val selected = if (config.optString("boundAction") == widget.action && stored != null)
        (0 until minOf(slots, stored.length())).map { stored.optString(it) }.filter(available::contains).distinct()
    else emptyList()
    var search by remember { mutableStateOf("") }
    OpalText(packText("ui.community_widget_controls.only_the_apps_you_choose.948ed7d8", "Only the apps you choose here can launch.", "仅启动你在此选中的应用。", zh),
        color = OpalPalette.TextSecondary, fontSize = 12.sp)
    OpalTextInput(search, { search = it.take(60) }, packText("ui.community_widget_controls.find_an_app.081f05bf", "Find an app", "搜索应用", zh))
    apps.filter { it.label.contains(search.trim(), ignoreCase = true) || it.packageName.contains(search.trim(), true) }
        .take(30).forEach { app ->
            val key = app.appKey
            val picked = key in selected
            Row {
                OpalButton(app.label + if (app.userId == 0) "" else " · " + app.profileType, {
                    val next = if (picked) selected - key
                        else if (slots == 1) listOf(key) else (selected + key).takeLast(slots)
                    onChange { it.put("boundAction", widget.action).put("apps", JSONArray(next)) }
                }, compact = true, filled = picked)
            }
        }
}
