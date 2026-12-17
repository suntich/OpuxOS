package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.l10n.AndroidLanguageSnapshot
import io.github.lengsukq.opaldesk.l10n.AndroidPackLocale
import io.github.lengsukq.opaldesk.l10n.LanguagePriority

private val builtinLanguageNames = linkedMapOf("en" to "English", "zh-CN" to "简体中文")

private fun names(snapshot: AndroidLanguageSnapshot): Map<String, String> =
    builtinLanguageNames + snapshot.dictionaries.associate { it.tag to it.name }

@Composable
internal fun LanguagePrioritySummary(isZh: Boolean): String {
    val language = AndroidPackLocale.current() ?: return if (isZh) "跟随系统" else "Follow System"
    val snapshot by language.state.collectAsState()
    return if (snapshot.priority.followsSystem)
        language.text("language.follow_system", "Follow System", "跟随系统")
    else snapshot.priority.tags.joinToString(" › ") { names(snapshot)[it] ?: it }
}

@Composable
internal fun LanguagePriorityPanel(isZh: Boolean) {
    val language = AndroidPackLocale.current() ?: return
    val snapshot by language.state.collectAsState()
    val names = names(snapshot)
    val priority = snapshot.priority
    val ordered = priority.requested(snapshot.systemTags)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OpalText(
            language.text("language.fallback_help",
                "Choose up to three languages. Missing text uses the next choice.",
                "最多选择三种语言。某段文案缺翻译时，会依次使用下一种语言。"),
            fontSize = 12.sp,
            color = OpalPalette.TextSecondary,
        )
        WorkspaceAction(
            label = language.text("language.follow_system", "Follow System", "跟随系统"),
            onClick = { language.setPriority(LanguagePriority.of(emptyList())) },
            enabled = !priority.followsSystem,
        )
        ordered.forEachIndexed { index, tag ->
            val title = names[tag] ?: namesOfVariant(tag, names) ?: tag
            val missing = tag !in names && namesOfVariant(tag, names) == null
            val orderName = when (index) {
                0 -> language.text("language.priority_first", "First language", "第一语言")
                1 -> language.text("language.priority_second", "Second language", "第二语言")
                else -> language.text("language.priority_third", "Third language", "第三语言")
            }
            LanguagePriorityRow(title, orderName, missing, isZh, index, ordered.lastIndex,
                !priority.followsSystem,
                onMove = { direction -> language.setPriority(priority.move(index, direction)) },
                onRemove = { language.setPriority(priority.remove(tag)) })
        }
        if (priority.tags.size < LanguagePriority.MAX) {
            ActionRow {
                names.filterKeys { it !in priority.tags }.forEach { (tag, name) ->
                    WorkspaceAction(label = language.text("language.add", "Add {name}", "添加 {name}", mapOf("name" to name)),
                        onClick = { language.setPriority(priority.add(tag)) })
                }
            }
        }
    }
}

private fun namesOfVariant(tag: String, names: Map<String, String>): String? =
    LanguagePriority.variants(tag).firstNotNullOfOrNull { candidate ->
        names[candidate] ?: LanguagePriority.builtin(candidate)?.let(names::get)
    }

@Composable
private fun LanguagePriorityRow(
    title: String,
    orderName: String,
    missing: Boolean,
    isZh: Boolean,
    index: Int,
    last: Int,
    editable: Boolean,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().workspaceGlass(selected = index == 0)
        .padding(horizontal = 12.dp, vertical = 7.dp)) {
        val titleWidth = 96.dp * LocalDensity.current.fontScale
        if (maxWidth < titleWidth + 144.dp && editable) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PriorityLabel(title, orderName, missing, isZh)
                PriorityControls(isZh, index, last, onMove, onRemove)
            }
        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { PriorityLabel(title, orderName, missing, isZh) }
            if (editable) PriorityControls(isZh, index, last, onMove, onRemove)
        }
    }
}

@Composable
private fun PriorityLabel(title: String, order: String, missing: Boolean, isZh: Boolean) {
    Column {
        OpalText(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        OpalText(
            if (missing) order + if (isZh) " · 未安装，将继续回退" else " · Not installed; using fallback"
            else order,
            color = OpalPalette.TextSecondary,
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun PriorityControls(isZh: Boolean, index: Int, last: Int, onMove: (Int) -> Unit, onRemove: () -> Unit) {
    Row {
        PriorityIcon(ChromeGlyph.CHEVRON_UP, if (isZh) "上移" else "Move up", index > 0) { onMove(-1) }
        PriorityIcon(ChromeGlyph.CHEVRON_DOWN, if (isZh) "下移" else "Move down", index < last) { onMove(1) }
        PriorityIcon(ChromeGlyph.CLOSE, if (isZh) "移除" else "Remove", true, onRemove)
    }
}

@Composable
private fun PriorityIcon(glyph: ChromeGlyph, label: String, enabled: Boolean, click: () -> Unit) {
    Box(Modifier.size(48.dp).semantics { role = Role.Button; contentDescription = label }
        .desktopMotionClick(enabled, click), contentAlignment = Alignment.Center) {
        val ink = if (enabled) OpalPalette.TextPrimary else OpalPalette.TextSecondary.copy(alpha = .40f)
        OpalGlyphIcon(glyph, ink, 16.dp)
    }
}
