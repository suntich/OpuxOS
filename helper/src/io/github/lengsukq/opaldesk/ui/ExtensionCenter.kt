package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class ExtensionPage { OFFICIAL, COMPONENTS, LANGUAGE, INSTALLED }

@Composable
internal fun ExtensionCenter(
    connected: Boolean,
    isZh: Boolean,
    navController: ConsoleNavigationController? = null,
    onOpenMoonlightLab: (() -> Unit)? = null,
    onOpenWidgets: (() -> Unit)? = null,
) {
    var selected by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(ExtensionPage.OFFICIAL) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OpalText(packText("extensions.title", "Extension Center", "扩展中心", isZh), fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
        ExtensionTabs(
            options = listOf(
                packText("extensions.official", "Plugins", "功能插件", isZh),
                packText("extensions.components", "Components", "组件", isZh),
                packText("extensions.languages", "Languages", "语言包", isZh),
                packText("extensions.installed", "Installed", "已安装", isZh),
            ),
            selectedIndex = selected.ordinal,
            onSelect = { selected = ExtensionPage.entries[it] },
        )
        if (selected == ExtensionPage.OFFICIAL || selected == ExtensionPage.INSTALLED) {
            OfficialPluginsSection(connected, isZh, navController, onOpenMoonlightLab,
                installedOnly = selected == ExtensionPage.INSTALLED)
        }
        if (selected != ExtensionPage.OFFICIAL) {
            ResourcePacksSection(selected, isZh, onOpenWidgets)
        }
    }
}

@Composable
private fun ExtensionTabs(options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val longest = options.maxOf { it.length }
        val columns = if (maxWidth >= (if (longest > 5) 384.dp else 280.dp) * scale) 4 else 2
        Column(Modifier.selectableGroup().workspaceGlass(OpalShapes.card).padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            options.chunked(columns).forEachIndexed { row, labels ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    labels.forEachIndexed { column, label ->
                        val index = row * columns + column
                        val selected = index == selectedIndex
                        val face = if (selected) Modifier.workspaceGlass(OpalShapes.control, selected = true) else Modifier
                        Box(Modifier.weight(1f).then(face)
                            .selectable(selected, role = Role.Tab) { onSelect(index) }
                            .heightIn(min = 48.dp).padding(4.dp), contentAlignment = Alignment.Center) {
                            OpalText(label, fontSize = 13.sp, textAlign = TextAlign.Center,
                                color = if (selected) OpalPalette.TextPrimary else OpalPalette.TextSecondary,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}
