package io.github.lengsukq.opaldesk.settings

import io.github.lengsukq.opaldesk.ui.packText

import io.github.lengsukq.opaldesk.ui.OpalShapes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import io.github.lengsukq.opaldesk.ui.DesktopMotionStyle
import io.github.lengsukq.opaldesk.ui.LocalDesktopChromeAppearance
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import io.github.lengsukq.opaldesk.ui.desktopMotionClick
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.ui.OpalButton
import io.github.lengsukq.opaldesk.ui.OpalGlyphIcon
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.OpalTextInput
import io.github.lengsukq.opaldesk.ui.settingSearchHighlight

@Composable
internal fun DexSettingResultList(results: List<SettingId>, isZh: Boolean, onSelect: (SettingId) -> Unit) {
    if (results.isEmpty()) return
    OpalText(text = packText("ui.dex_settings_components.matching_settings.ebc019ab", "Matching settings", "设置项", isZh), color = OpalPalette.TextMuted, fontSize = 11.sp, modifier = Modifier.padding(6.dp))
    results.forEach { result ->
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(OpalPalette.GlassSurface)
            .desktopMotionClick { onSelect(result) }.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                OpalText(text = result.title(isZh), fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 2)
                OpalText(text = result.category.meta().title(isZh), fontSize = 10.sp, color = OpalPalette.TextMuted, maxLines = 1)
            }
            OpalText(text = "›", color = OpalPalette.AccentBlue, fontSize = 15.sp)
        }
    }
    Spacer(Modifier.height(6.dp))
    DexSettingsDivider()
}

@Composable
internal fun DexSettingsGroupCard(
    title: String,
    subtitle: String = "",
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(12.dp),
    settingId: SettingId? = null,
    initiallyExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val group = settingId?.takeIf { it.disclosureGroup == it }
    val disclosures = LocalDexSettingsDisclosures.current
    val expanded = group == null || disclosures == null || disclosures.expanded(group, initiallyExpanded)
    val shape = OpalShapes.card
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(OpalPalette.GlassSurface)
            .border(0.65.dp, OpalPalette.BorderHairline, shape)
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val header = if (group == null || disclosures == null) Modifier else {
            val isZh = disclosures.isZh
            Modifier.heightIn(min = 44.dp)
                .semantics {
                    role = Role.Button
                    stateDescription = if (isZh) {
                        if (expanded) "已展开" else "已收起"
                    } else if (expanded) "Expanded" else "Collapsed"
                }
                .clip(OpalShapes.compact)
                .desktopMotionClick { disclosures.setExpanded(group, !expanded) }
        }
        Row(
            Modifier.fillMaxWidth().then(header).settingSearchHighlight(settingId),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OpalText(title, Modifier.semantics { heading() }, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                if (subtitle.isNotEmpty()) OpalText(subtitle, fontSize = 12.sp, color = OpalPalette.TextSecondary)
            }
            if (group != null && disclosures != null) {
                val angle by animateFloatAsState(
                    if (expanded) 180f else 0f,
                    DesktopMotionStyle.PANEL_ENTER.spec(LocalDesktopChromeAppearance.current),
                    label = "settingsDisclosure",
                )
                Box(Modifier.size(28.dp).clip(CircleShape).background(OpalPalette.ChipFill), contentAlignment = Alignment.Center) {
                    Box(Modifier.rotate(angle)) {
                        OpalGlyphIcon(ChromeGlyph.CHEVRON_DOWN, tint = OpalPalette.TextSecondary, size = 16.dp)
                    }
                }
            }
        }
        if (expanded) content()
    }
}

@Composable
internal fun DexSettingsDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(0.75.dp)
            .background(OpalPalette.DividerColor),
    )
}

@Composable
internal fun DexSettingsCategoryIconBadge(
    glyph: ChromeGlyph,
    accent: Color,
    size: Dp = 28.dp,
) {
    val shape = RoundedCornerShape(size * 0.30f)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(accent.copy(alpha = if (OpalPalette.isDark) 0.85f else 0.92f))
            .border(0.6.dp, Color.White.copy(alpha = 0.30f), shape),
        contentAlignment = Alignment.Center,
    ) {
        OpalGlyphIcon(glyph = glyph, tint = Color.White, size = size * 0.54f)
    }
}

@Composable
internal fun DexSettingsActionRow(
    title: String,
    subtitle: String,
    actionLabel: String,
    accent: Color = OpalPalette.AccentBlue,
    filled: Boolean = false,
    settingId: SettingId? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            OpalText(text = title, modifier = Modifier.settingSearchHighlight(settingId), fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            if (subtitle.isNotEmpty()) {
                OpalText(text = subtitle, fontSize = 11.5.sp, color = OpalPalette.TextSecondary)
            }
        }
        Spacer(Modifier.width(10.dp))
        OpalButton(
            label = actionLabel,
            enabled = enabled,
            compact = true,
            filled = filled,
            accent = accent,
            onClick = onClick,
        )
    }
}

@Composable
internal fun DexSettingsInlineChip(
    label: String,
    selected: Boolean,
    accent: Color = OpalPalette.AccentBlue,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = CircleShape
    val bg = if (selected) {
        accent.copy(alpha = if (OpalPalette.isDark) 0.28f else 0.16f)
    } else {
        OpalPalette.ChipFill
    }
    val borderCol = if (selected) {
        accent.copy(alpha = if (OpalPalette.isDark) 0.54f else 0.40f)
    } else {
        OpalPalette.BorderHairline
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(0.8.dp, borderCol, shape)
            .semantics { this.selected = selected; role = Role.RadioButton }
            .desktopMotionClick(onClick = onClick)
            .heightIn(min = 40.dp)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        OpalText(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) accent else OpalPalette.TextSecondary,
            maxLines = 1,
        )
    }
}

internal fun settingsNavigationGroups(
    categories: List<DexSettingsCategory>, isZh: Boolean, customOrder: Boolean = false,
): List<Pair<String, List<DexSettingsCategory>>> =
    if (customOrder && categories.isNotEmpty()) listOf((packText("ui.dex_settings_components.categories.97e0e19c", "Categories", "分类", isZh)) to categories)
    else listOf(
        (packText("ui.dex_settings_components.desktop.89c05ec0", "Desktop", "桌面", isZh)) to listOf(DexSettingsCategory.APPEARANCE, DexSettingsCategory.THEME, DexSettingsCategory.DOCK, DexSettingsCategory.WINDOWS),
        (packText("ui.dex_settings_components.connections_input.133bfdf5", "Connections & input", "连接与输入", isZh)) to listOf(DexSettingsCategory.DISPLAY_CAST, DexSettingsCategory.INPUT_IME, DexSettingsCategory.AUDIO),
        (packText("ui.dex_settings_components.system.6a4eb8f6", "System", "系统", isZh)) to listOf(DexSettingsCategory.LABS, DexSettingsCategory.PLUGINS, DexSettingsCategory.SYSTEM_DIAG, DexSettingsCategory.ABOUT),
    ).map { (heading, entries) -> heading to entries.filter { it in categories } }.filter { it.second.isNotEmpty() }

@Composable
internal fun SettingsSearchField(query: String, onChange: (String) -> Unit, isZh: Boolean) {
    OpalTextInput(value = query, onValueChange = onChange,
        placeholder = packText("ui.dex_settings_components.search_settings.3673f6c8", "Search settings", "搜索设置", isZh), modifier = Modifier.fillMaxWidth(),
        leading = { OpalGlyphIcon(ChromeGlyph.SEARCH, tint = OpalPalette.TextMuted, size = 15.dp) },
        trailing = if (query.isEmpty()) null else ({
            Box(Modifier.size(32.dp).clip(CircleShape)
                .semantics { contentDescription = if (isZh) "清空搜索" else "Clear search"; role = Role.Button }
                .desktopMotionClick { onChange("") }, contentAlignment = Alignment.Center) {
                OpalGlyphIcon(ChromeGlyph.CLOSE, tint = OpalPalette.TextSecondary, size = 14.dp)
            }
        }),
    )
}

@Composable
internal fun SettingsNavRow(category: DexSettingsCategory, isZh: Boolean, selected: Boolean, compact: Boolean, onClick: () -> Unit) {
    val meta = category.meta()
    val fill by animateColorAsState(if (selected) OpalPalette.ChipActiveFill else Color.Transparent, DesktopMotionStyle.PANEL_ENTER.spec(LocalDesktopChromeAppearance.current), label = "settingsNavSelection")
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).background(fill)
        .semantics { this.selected = selected }.desktopMotionClick(onClick = onClick).padding(horizontal = 9.dp, vertical = if (compact) 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        DexSettingsCategoryIconBadge(meta.glyph, meta.badgeColor, if (compact) 25.dp else 32.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            OpalText(meta.title(isZh), fontSize = if (compact) 13.sp else 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 2)
            if (!compact) OpalText(meta.subtitle(isZh), fontSize = 11.sp, color = OpalPalette.TextSecondary, maxLines = 2)
        }
        if (!compact) OpalText("›", color = OpalPalette.TextMuted, fontSize = 18.sp)
    }
}

@Composable
internal fun SettingsPageHeader(category: DexSettingsCategory, isZh: Boolean, onBack: (() -> Unit)? = null) {
    val meta = category.meta()
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp)) {
        if (onBack != null) {
            OpalButton(packText("ui.dex_settings_components.settings.8bad9b63", "← Settings", "← 设置", isZh), onClick = onBack, compact = true, filled = false)
        } else DexSettingsCategoryIconBadge(meta.glyph, meta.badgeColor, 36.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            OpalText(meta.title(isZh), Modifier.semantics { heading() }, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (onBack == null) OpalText(meta.subtitle(isZh), fontSize = 12.sp, color = OpalPalette.TextSecondary, maxLines = 2)
        }
    }
}
