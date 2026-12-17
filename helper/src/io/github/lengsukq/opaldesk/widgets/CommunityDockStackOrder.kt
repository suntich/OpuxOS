package io.github.lengsukq.opaldesk.widgets

import io.github.lengsukq.opaldesk.ui.packText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.prefs.DockCustomizationStore
import io.github.lengsukq.opaldesk.ui.OpalButton
import io.github.lengsukq.opaldesk.ui.OpalGlassCard
import io.github.lengsukq.opaldesk.ui.OpalText

@Composable
internal fun CommunityDockStackOrder(ids: List<String>, zh: Boolean) {
    if (ids.none { CommunityWidgetRef.fromDock(it) != null }) return
    val context = LocalContext.current
    val pages = resolveDockStack(ids, rememberCommunityWidgets())
    OpalGlassCard {
        OpalText(packText("ui.community_dock_stack_order.dock_component_order.96735e75", "Dock component order", "Dock 组件顺序", zh), fontSize = 14.sp)
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            pages.forEachIndexed { index, page ->
                val title = page.builtin?.title(zh) ?: page.component?.title
                    ?: (packText("ui.community_dock_stack_order.component_unavailable.3213a08c", "Component unavailable", "组件未安装或未启用", zh))
                OpalText(title, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    OpalButton(packText("ui.community_dock_stack_order.move_up.b1634bb7", "Move up", "上移", zh), {
                        val previous = pages.getOrNull(index - 1)?.id
                        if (previous != null) DockCustomizationStore.moveDockWidget(context, ids.indexOf(page.id), ids.indexOf(previous))
                    }, compact = true, filled = false, enabled = index > 0)
                    OpalButton(packText("ui.community_dock_stack_order.move_down.acd9a5d0", "Move down", "下移", zh), {
                        val next = pages.getOrNull(index + 1)?.id
                        if (next != null) DockCustomizationStore.moveDockWidget(context, ids.indexOf(page.id), ids.indexOf(next))
                    }, compact = true, filled = false, enabled = index < pages.lastIndex)
                    if (page.builtin == null) OpalButton(if (zh) "移除" else "Remove",
                        { DockCustomizationStore.toggleDockWidget(context, page.id) }, compact = true, filled = false)
                }
            }
        }
    }
}
