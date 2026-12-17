package io.github.lengsukq.opaldesk.ui

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.prefs.BackupBusy
import io.github.lengsukq.opaldesk.prefs.BackupDocument
import io.github.lengsukq.opaldesk.prefs.BackupFull
import io.github.lengsukq.opaldesk.prefs.BackupIncompatible
import io.github.lengsukq.opaldesk.prefs.BackupKey
import io.github.lengsukq.opaldesk.prefs.BackupRecoveryRequired
import io.github.lengsukq.opaldesk.prefs.BackupRepository
import io.github.lengsukq.opaldesk.prefs.BackupStoreInvalid
import io.github.lengsukq.opaldesk.prefs.BackupTooLarge
import io.github.lengsukq.opaldesk.prefs.BackupType
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class BackupPreview(val document: BackupDocument, val importing: Boolean)

@Composable
internal fun BackupSettingsPage(zh: Boolean, modifier: Modifier = Modifier) {
    fun text(cn: String, en: String) = if (zh) cn else en
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<BackupPreview?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var pendingExport by remember { mutableStateOf<BackupDocument?>(null) }

    fun report(message: String) {
        status = message
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    fun transfer(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = ""
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report(when (e) {
                    is BackupBusy -> text("请先保存当前修改、处理草稿并退出桌面。", "Save your edits, resolve drafts and exit the desktop first.")
                    is BackupTooLarge -> text("文件超出限制，请分批导出（每份最多 2 MB）。", "Export fewer types per file (2 MB maximum).")
                    is BackupIncompatible -> text("备份版本不兼容，请更新 OpalDesk。", "This backup version needs a newer OpalDesk.")
                    is BackupFull -> text("空间或模板名额不足。未导入，请减少选择。", "Not enough room for all items. Select fewer and retry.")
                    is BackupStoreInvalid -> text("本机原有配置无法读取，已停止导入，未覆盖原文件。", "Local data could not be read. Import stopped without replacing it.")
                    is BackupRecoveryRequired -> text("恢复中断，请释放存储空间后重启应用。", "Recovery interrupted. Free up storage and restart the app.")
                    is IllegalArgumentException, is ClassCastException, is java.nio.charset.CharacterCodingException ->
                        text("文件无效、内容不完整或校验失败。", "Invalid or incomplete backup. Check the file.")
                    else -> text("操作未完成，请检查文件权限和可用空间。", "Could not finish. Check file access and free space.")
                })
            } finally {
                busy = false
            }
        }
    }

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val selection = pendingExport
        pendingExport = null
        if (uri == null) return@rememberLauncherForActivityResult
        if (selection == null) {
            report(text("页面已刷新，请重新勾选导出。", "The page refreshed. Select your data and export again."))
            return@rememberLauncherForActivityResult
        }
        transfer {
            withContext(Dispatchers.IO) { BackupRepository.write(context, uri, selection) }
            preview = null
            report(text("已导出所选数据。", "Selected data exported."))
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) transfer {
            val file = withContext(Dispatchers.IO) { BackupRepository.read(context, uri) }
            preview = BackupPreview(file, importing = true)
        }
    }

    fun launchPicker(document: BackupDocument?) {
        try {
            if (document == null) open.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            else {
                pendingExport = document
                create.launch("OpalDesk-" + LocalDate.now() + ".json")
            }
        } catch (_: ActivityNotFoundException) {
            pendingExport = null
            report(text("系统文件选择器不可用。", "System file picker is unavailable."))
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (status.isNotEmpty() || busy) {
            OpalText(if (busy) text("正在处理…", "Working…") else status,
                fontSize = 13.sp, color = OpalPalette.TextSecondary)
        }
        val current = preview
        if (current == null) {
            MacGlassSectionCard(accentBorder = OpalPalette.AccentBlue) {
                BackupHeading(text("带走你的桌面", "Take your desktop with you"))
                BackupDetail(text("选择要保存的设置与布局，或从已有备份中挑选要还原的内容。",
                    "Choose which settings and layouts to keep, or restore specific items from a backup."))
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorkspaceAction(text("导出备份", "Export backup"), {
                        transfer {
                            val local = withContext(Dispatchers.IO) { BackupRepository.export(context) }
                            preview = BackupPreview(local, importing = false)
                        }
                    }, Modifier.weight(1f), primary = true, enabled = !busy)
                    WorkspaceAction(text("导入备份", "Import backup"), { launchPicker(null) },
                        Modifier.weight(1f), enabled = !busy)
                }
            }
            MacGlassSectionCard {
                BackupHeading(text("只迁移已保存的配置", "Only saved settings transfer"))
                BackupDetail(text("仅限 OpalDesk 主机。不会迁移配对、授权、日志、设备绑定、会话、分身、插件包或媒体文件。在线壁纸只保留编号。",
                    "OpalDesk host only. No pairing, permissions, logs, device bindings, sessions, clones, plugin packages or media. Online wallpapers use IDs only."))
                Spacer(Modifier.height(10.dp))
                BackupDetail(text("备份是明文 JSON。选中应用或布局时可能包含应用包名和自定义名称，请妥善保管，只导入可信文件。",
                    "Plain JSON can include package IDs and custom names. Store it privately and only import files you trust."))
            }
        } else {
            BackupPicker(current, zh, !busy && pendingExport == null, { preview = null; status = "" }) { document ->
                if (!current.importing) launchPicker(document)
                else transfer {
                    withContext(Dispatchers.IO) { BackupRepository.restore(context, document) }
                    preview = null
                    report(text("已导入所选数据。下次启动桌面时使用新配置。", "Selected items restored. Reopen the desktop to use them."))
                }
            }
        }
    }
}

@Composable
private fun BackupPicker(
    preview: BackupPreview, zh: Boolean, enabled: Boolean,
    cancel: () -> Unit, submit: (BackupDocument) -> Unit,
) {
    fun text(cn: String, en: String) = if (zh) cn else en
    val document = preview.document
    val keys = document.entries.keys
    val types = remember(preview) { BackupType.entries.filter { type -> keys.any { it.type == type } } }
    var chosen by remember(preview) { mutableStateOf(emptySet<BackupKey>()) }
    var confirm by remember { mutableStateOf(false) }
    val count = chosen.distinctBy { it.type }.size
    val title = if (preview.importing) text("预览备份", "Backup preview") else text("选择导出内容", "Choose what to export")
    val action = if (preview.importing) text("核对并导入", "Review import") else text("选择保存位置", "Choose destination")
    val proceed = { if (preview.importing) confirm = true else submit(document.selected(chosen)) }
    MacGlassSectionCard(accentBorder = OpalPalette.AccentBlue) {
        BackupHeading(title)
        val total = types.size
        BackupDetail(text("已选 $count / $total 类。只列出可用数据，数字对应槽位，可单独点选。",
            "$count of $total types selected. Only available data is shown. Tap slot numbers individually."))
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WorkspaceAction(text("取消", "Cancel"), cancel, enabled = enabled)
            WorkspaceAction(action, proceed, Modifier.weight(1f), primary = true, enabled = enabled && chosen.isNotEmpty())
        }
    }
    ActionRow {
        val all = chosen.size == keys.size
        WorkspaceAction(if (all) text("取消全选", "Clear all") else text("全选", "Select all"),
            { chosen = if (all) emptySet() else keys.toSet() }, enabled = enabled)
        WorkspaceAction(text("只选基础设置", "Basics only"),
            { chosen = keys.filterNot { it.type.personal }.toSet() }, enabled = enabled && keys.any { !it.type.personal })
    }
    val groups = listOf(
        text("全局设置", "General settings") to types.filter { !it.perSlot && !it.personal },
        text("应用与模板", "Apps & templates") to types.filter { !it.perSlot && it.personal },
        text("槽位偏好", "Slot settings") to types.filter { it.perSlot && it < BackupType.APP_DPI },
        text("应用记忆与布局", "App settings & layouts") to types.filter { it.perSlot && it >= BackupType.APP_DPI },
    )
    groups.filter { it.second.isNotEmpty() }.forEach { (name, group) ->
        MacGlassSectionCard(contentPadding = PaddingValues(12.dp)) {
            BackupHeading(name)
            group.forEach { type ->
                val options = keys.filter { it.type == type }.sortedBy { it.slot }
                BackupRow(zh, type, options, chosen, enabled) { affected, checked ->
                    chosen = if (checked) chosen + affected else chosen - affected.toSet()
                }
            }
        }
    }
    WorkspaceAction("$action · $count", proceed, Modifier.fillMaxWidth(), primary = true, enabled = enabled && chosen.isNotEmpty())
    if (confirm) MemorySheet("backup-confirm", { confirm = false }) {
        BackupHeading(text("确认导入这 $count 类数据？", if (count == 1) "Restore this data type?" else "Restore $count selected types?"))
        for ((type, items) in chosen.groupBy { it.type }) {
            val scope = if (!type.perSlot) "" else items.map { it.slot + 1 }.sorted().joinToString(", ", text("  ·  槽位 ", "  ·  slots "))
            OpalText(type.label(zh) + scope, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        BackupDetail(text("所选设置、同编号槽位的对应布局会被替换。按应用合并，模板只新增，未选内容保留。",
            "Selected settings and corresponding layouts in matching slots are replaced. Apps merge and templates are added. Other data stays unchanged."))
        if (chosen.any { it.type in listOf(BackupType.DESKTOP_LAYOUT, BackupType.STAGE_GROUPS, BackupType.MULTITASK_LAYOUT) }) {
            BackupDetail(text("不会启动应用。替换的上次布局如曾自动恢复，将改为手动恢复。",
                "No apps will open. Replaced last layouts switch from automatic to manual restore."))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WorkspaceAction(text("返回修改", "Go back"), { confirm = false }, Modifier.weight(1f))
            WorkspaceAction(text("确认导入", "Restore now"), {
                confirm = false
                submit(document.selected(chosen))
            }, Modifier.weight(1f), primary = true, enabled = enabled)
        }
    }
}

@Composable
private fun BackupRow(
    zh: Boolean, type: BackupType, options: List<BackupKey>, chosen: Set<BackupKey>, enabled: Boolean,
    change: (List<BackupKey>, Boolean) -> Unit,
) {
    val state = when (options.count { it in chosen }) {
        0 -> ToggleableState.Off
        options.size -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }
    val label = type.label(zh)
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth().workspaceGlass(selected = state != ToggleableState.Off)
        .triStateToggleable(state, enabled, Role.Checkbox) { change(options, state != ToggleableState.On) }
        .heightIn(min = 50.dp).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        when (state) {
            ToggleableState.On -> WorkspaceCheck()
            ToggleableState.Off -> Box(Modifier.size(20.dp).border(1.dp, OpalPalette.TextMuted, CircleShape))
            ToggleableState.Indeterminate -> OpalGlyphIcon(ChromeGlyph.MINIMIZE, OpalPalette.AccentBlue, 20.dp)
        }
        OpalText(label, Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
    if (type.perSlot) ActionRow {
        options.forEach { key ->
            val index = key.slot + 1
            val active = key in chosen
            Box(Modifier.size(48.dp).semantics { contentDescription = if (zh) "$label，槽位 $index" else "$label, slot $index" }
                .toggleable(active, enabled, Role.Checkbox) { change(listOf(key), it) }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp).workspaceGlass(CircleShape, selected = active), contentAlignment = Alignment.Center) {
                    OpalText(index.toString(), color = if (active) OpalPalette.AccentBlue else OpalPalette.TextSecondary,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, fontSize = 14.sp)
                }
                if (active) Box(Modifier.align(Alignment.BottomEnd)) { WorkspaceCheck() }
            }
        }
    }
}

@Composable
private fun BackupHeading(label: String) {
    OpalText(label, Modifier.semantics { heading() }.padding(vertical = 4.dp), fontSize = 17.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun BackupDetail(label: String) {
    OpalText(label, fontSize = 13.sp, color = OpalPalette.TextSecondary)
}

private fun BackupType.label(zh: Boolean): String {
    fun text(cn: String, en: String) = if (zh) cn else en
    return when (this) {
        BackupType.THEME -> text("配色、图标、壁纸预设与缩放", "Colors, icons, wallpaper preset and scale")
        BackupType.MOTION -> text("窗口动效与玻璃质感", "Window motion and glass")
        BackupType.DOCK -> text("Dock 外观与自动隐藏", "Dock style and auto-hide")
        BackupType.DESKTOP -> text("桌面入口与窗口按钮位置", "Desktop icons and window controls")
        BackupType.CAST_VIDEO -> text("投屏视频码率", "Cast video bitrate")
        BackupType.LANGUAGE -> text("语言优先顺序", "Language order")
        BackupType.SHORTCUTS -> text("桌面快捷应用", "Desktop shortcuts")
        BackupType.PINNED -> text("Dock 固定应用", "Pinned Dock apps")
        BackupType.TEMPLATES -> text("任务布局模板库", "Saved layout templates")
        BackupType.STARTUP -> text("槽位名称与启动模式", "Slot names and startup modes")
        BackupType.DISPLAY -> text("DPI、缩放、帧率与窗口上限", "DPI, scale, frame rate and window limit")
        BackupType.SOUND_AND_TOUCH -> text("音频码率与触控板灵敏度", "Audio bitrate and trackpad sensitivity")
        BackupType.APPEARANCE -> text("窗口导航、栏图标与壁纸样式", "Window controls, bar icons and wallpaper style")
        BackupType.STAGE_RAIL -> text("台前调度侧栏与显隐设置", "Stage rail and visibility")
        BackupType.MULTITASK_GRID -> text("多任务布局预设与分屏比例", "Multitask presets and split ratios")
        BackupType.APP_DPI -> text("单应用显示倍率", "Per-app display scale")
        BackupType.APP_CROP -> text("单应用顶部裁切", "Per-app top cropping")
        BackupType.WINDOW_POSITIONS -> text("窗口大小与位置", "Window sizes and positions")
        BackupType.SAVED_DESKTOP -> text("手动保存的 DeX 窗口", "Manually saved DeX windows")
        BackupType.SAVED_STAGE -> text("手动保存的台前任务组", "Manually saved Stage groups")
        BackupType.DESKTOP_LAYOUT -> text("上次的 DeX 桌面布局", "Last DeX desktop layout")
        BackupType.STAGE_GROUPS -> text("上次的台前调度任务组", "Last Stage task groups")
        BackupType.MULTITASK_LAYOUT -> text("上次的多任务工作区", "Last multitask workspace")
    }
}
