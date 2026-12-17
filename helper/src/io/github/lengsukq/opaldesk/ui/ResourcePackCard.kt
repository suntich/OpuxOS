package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.resourcepacks.AndroidResourcePacks
import io.github.lengsukq.opaldesk.resourcepacks.InstalledResourcePack
import io.github.lengsukq.opaldesk.resourcepacks.ResourcePack
import io.github.lengsukq.opaldesk.widgets.CommunityPackPreview
import io.github.lengsukq.opaldesk.widgets.CommunityTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ResourcePackCard(
    local: InstalledResourcePack?,
    browse: BrowsePack?,
    busy: Boolean,
    zh: Boolean,
    onInstall: () -> Unit,
    onEnable: () -> Unit,
    onRollback: () -> Unit,
    onUninstall: () -> Unit,
) {
    val context = LocalContext.current
    val meta = local?.pack?.metadata ?: browse?.entry?.metadata ?: return
    var expanded by remember(meta.id) { mutableStateOf(false) }
    var confirm by remember(meta.id) { mutableStateOf(false) }
    val update = browse?.entry?.metadata?.versionCode?.let { it > meta.versionCode } == true
    val peek by produceState<ResourcePack?>(null, meta.id, expanded, local) {
        value = null
        if (!expanded || browse?.bundled != true || local != null) return@produceState
        value = withContext(Dispatchers.IO) {
            try { AndroidResourcePacks.previewSample(context, "android-host", meta.id) }
            catch (canceled: CancellationException) { throw canceled }
            catch (_: Exception) { null }
        }
    }
    MacGlassSectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ResourceHeader(meta.type, meta.title, meta.publisher + " · v" + meta.versionCode + " · " +
                if (browse?.bundled == true) (if (zh) "内置样例" else "Bundled sample")
                else (if (zh) "已验证签名" else "Verified signature"))
            if (meta.description.isNotBlank()) OpalText(meta.description, fontSize = 12.sp,
                color = OpalPalette.TextSecondary)
            OpalText(capabilityLabel(meta.type, zh), fontSize = 11.sp, color = OpalPalette.TextSecondary)
            ActionRow {
                if (browse != null && (local == null || update)) {
                    WorkspaceAction(if (update) (if (zh) "验证并更新" else "Verify & update") else
                        (if (zh) "验证并安装" else "Verify & install"), onInstall, enabled = !busy, primary = true)
                }
                if (local != null) {
                    WorkspaceAction(if (zh) "详情" else "Details", { expanded = !expanded })
                    WorkspaceAction(if (local.enabled) (if (zh) "停用" else "Disable") else (if (zh) "启用" else "Enable"),
                        onEnable, enabled = !busy)
                } else if (browse?.bundled == true) {
                    WorkspaceAction(if (zh) "预览" else "Preview", { expanded = !expanded })
                }
            }
            if (local == null) {
                if (expanded && browse?.bundled == true) peek?.let { CommunityPackPreview(it, zh) }
                return@Column
            }
            if (expanded) {
                CommunityPackPreview(local.pack, zh)
                if (local.enabled && meta.type == "theme") {
                    WorkspaceAction(if (zh) "应用外观" else "Apply appearance",
                        { CommunityTheme.select(context, meta.id) }, primary = true, enabled = !busy)
                    WorkspaceAction(if (zh) "使用原有外观" else "Use my own appearance",
                        { CommunityTheme.select(context, null) }, enabled = !busy)
                }
                if (local.canRollback) WorkspaceAction(if (zh) "恢复上一已验证版本" else "Restore last verified version",
                    onRollback, enabled = !busy)
                WorkspaceAction(if (zh) "卸载资源…" else "Uninstall resource…", { confirm = true },
                    enabled = !busy, danger = true)
            }
            if (confirm) {
                OpalText(if (zh) "卸载只移除资源；语言排序和桌面位置保留。" else
                    "Uninstall removes only the resource. Language order and widget positions are kept.",
                    color = OpalPalette.TextSecondary, fontSize = 12.sp)
                ActionRow {
                    WorkspaceAction(if (zh) "确认卸载" else "Uninstall", { confirm = false; onUninstall() },
                        enabled = !busy, primary = true, danger = true)
                    WorkspaceAction(if (zh) "取消" else "Cancel", { confirm = false })
                }
            }
        }
    }
}

private fun capabilityLabel(type: String, zh: Boolean): String = when (type) {
    "language" -> if (zh) "仅翻译文字 · 安装后在语言顺序中选择" else "Text only · Select it in Language order after installing"
    "theme" -> if (zh) "仅外观 · 不改变工具位置或权限" else "Appearance only · No changes to tool positions or permissions"
    else -> if (zh) "由系统渲染 · 不运行第三方代码 · 不读取通知和剪贴板" else
        "Rendered by OpalDesk · No third-party code, notifications or clipboard access"
}

@Composable
internal fun ResourceHeader(type: String, title: String, subtitle: String) {
    val (glyph, color) = when (type) {
        "language" -> ChromeGlyph.KEYBOARD to OpalPalette.AccentBlue
        "theme" -> ChromeGlyph.CONTROL_CENTER to OpalPalette.AccentEmerald
        else -> ChromeGlyph.APPS_GRID to OpalPalette.AccentCyan
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp)) {
        Box(Modifier.size(42.dp).workspaceGlass(OpalShapes.compact, selected = true),
            contentAlignment = Alignment.Center) {
            OpalGlyphIcon(glyph, color, 22.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            OpalText(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            OpalText(subtitle, color = OpalPalette.TextSecondary, fontSize = 12.sp)
        }
    }
}
