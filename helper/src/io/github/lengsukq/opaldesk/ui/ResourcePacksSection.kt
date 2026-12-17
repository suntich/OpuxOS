package io.github.lengsukq.opaldesk.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.plugins.PluginChannels
import io.github.lengsukq.opaldesk.resourcepacks.AndroidResourcePacks
import io.github.lengsukq.opaldesk.resourcepacks.InstalledResourcePack
import io.github.lengsukq.opaldesk.resourcepacks.ResourceCatalogEntry
import io.github.lengsukq.opaldesk.resourcepacks.ResourcePackDownloads
import io.github.lengsukq.opaldesk.resourcepacks.ResourcePackStore
import io.github.lengsukq.opaldesk.resourcepacks.ResourcePackVersion
import io.github.lengsukq.opaldesk.update.AppUpdateLogic.UpdateChannel
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val HOST = "android-host"

private data class ResourceLibrary(
    val store: ResourcePackStore,
    val bundled: List<ResourceCatalogEntry>,
    val downloads: ResourcePackDownloads?,
) {
    companion object {
        fun load(context: Context): ResourceLibrary {
            val store = AndroidResourcePacks.get(context, HOST)
            store.load()
            return ResourceLibrary(store, AndroidResourcePacks.samples(context, HOST),
                AndroidResourcePacks.getDownloads(context, HOST))
        }
    }
}

@Composable
internal fun ResourcePacksSection(page: ExtensionPage, zh: Boolean, onOpenWidgets: (() -> Unit)?) {
    val context = LocalContext.current.applicationContext
    var error by remember { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }
    val library by produceState<ResourceLibrary?>(null, context, reload) {
        error = false
        value = withContext(Dispatchers.IO) {
            try { ResourceLibrary.load(context) }
            catch (failure: CancellationException) { throw failure }
            catch (_: Exception) { null }
        }
        error = value == null
    }
    val ready = library
    if (ready == null) {
        if (error) {
            OpalText(if (zh) "未能读取已验证的资源目录，原有功能仍可使用。" else
                "The verified resource catalog could not be read. Built-in features still work.",
                color = OpalPalette.TextSecondary)
            WorkspaceAction(if (zh) "重试" else "Retry", { reload++ })
        } else OpalText(if (zh) "正在读取资源目录…" else "Loading resource catalog…", fontSize = 12.sp)
        return
    }
    ResourcePacksContent(ready, page, zh, onOpenWidgets)
}

@Composable
private fun ResourcePacksContent(library: ResourceLibrary, page: ExtensionPage, zh: Boolean, onOpenWidgets: (() -> Unit)?) {
    val context = LocalContext.current
    val state by library.store.state.collectAsState()
    val session by PluginChannels.observe(context).collectAsState()
    val stable = session.session.feed.track != UpdateChannel.BETA
    val selectedTrack = if (stable) "stable" else "beta"
    var query by remember(page) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun change(action: () -> Unit) {
        if (busy) return
        failure = false
        busy = true
        scope.launch {
            try { withContext(Dispatchers.IO) { action() } }
            catch (canceled: CancellationException) { throw canceled }
            catch (_: Exception) { failure = true }
            finally { busy = false }
        }
    }

    if (page == ExtensionPage.LANGUAGE) {
        MacGlassSectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionLabel(packText("extensions.language_priority", "Language order", "语言优先级", zh))
                LanguagePriorityPanel(zh)
            }
        }
    }
    if (page == ExtensionPage.COMPONENTS) InstalledAppWidgetsLink(zh, onOpenWidgets)
    val downloads = library.downloads
    if (downloads != null) {
        WorkspaceAction(if (zh) "刷新目录" else "Refresh catalog",
            { change { downloads.refresh() } }, enabled = !busy)
    } else OpalText(if (zh) "当前显示应用内置样例。未配置社区目录。" else
        "Showing bundled samples. No community catalog is configured.",
        fontSize = 11.sp, color = OpalPalette.TextSecondary)

    OpalTextInput(query, { query = it.take(80) }, if (zh) "搜索扩展或作者" else "Search extensions or authors",
        Modifier.fillMaxWidth().heightIn(min = 46.dp),
        leading = { OpalGlyphIcon(ChromeGlyph.SEARCH, OpalPalette.TextSecondary, 17.dp) })
    if (busy) OpalText(if (zh) "正在验证资源…" else "Verifying resources…", fontSize = 12.sp)
    if (failure) OpalText(if (zh) "未能完成操作。未通过验证的资源不会启用，原资源保留。" else
        "Couldn't finish. Unverified resources are not activated; existing resources are kept.",
        color = OpalPalette.AccentDanger, fontSize = 12.sp)

    val catalog = state.catalog
    val remote = catalog?.entries.orEmpty().filter { entry ->
        val metadata = entry.metadata
        HOST in metadata.targets && metadata.channel == selectedTrack &&
            ResourcePackVersion(metadata.id, metadata.versionCode) !in catalog?.revoked.orEmpty()
    }
    val browse = (remote.map { BrowsePack(it, false) } + library.bundled.map { BrowsePack(it, true) })
        .distinctBy { it.entry.metadata.id }
    val installed = state.installed.associateBy { it.pack.metadata.id }
    val rows = if (page == ExtensionPage.INSTALLED) {
        state.installed.map { it to browse.firstOrNull { row -> row.entry.metadata.id == it.pack.metadata.id } }
    } else browse.filter { (it.entry.metadata.type == "language") == (page == ExtensionPage.LANGUAGE) }
        .map { installed[it.entry.metadata.id] to it }
    val matched = rows.filter { (local, remote) ->
        val meta = local?.pack?.metadata ?: remote?.entry?.metadata
        val q = query.trim().lowercase(Locale.ROOT)
        meta != null && listOf(meta.title, meta.publisher, meta.id, meta.description).any { it.lowercase(Locale.ROOT).contains(q) }
    }
    if (matched.isEmpty()) OpalText(if (zh) "没有符合筛选条件的资源" else "No matching resources",
        fontSize = 12.sp, color = OpalPalette.TextSecondary)
    matched.forEach { (local, browsePack) ->
        val rowId = local?.pack?.metadata?.id ?: browsePack?.entry?.metadata?.id
        key(rowId) {
            ResourcePackCard(local, browsePack, busy, zh,
                onInstall = { browsePack?.let { pack ->
                    change {
                        if (pack.bundled) AndroidResourcePacks.installSample(context, HOST, pack.entry.metadata.id)
                        else checkNotNull(library.downloads).install(pack.entry, selectedTrack)
                    }
                } },
                onEnable = { local?.let { change { library.store.setEnabled(it.pack.metadata.id, !it.enabled) } } },
                onRollback = { local?.let { change { library.store.rollback(it.pack.metadata.id) } } },
                onUninstall = { local?.let { change { library.store.uninstall(it.pack.metadata.id) } } },
            )
        }
    }
}

internal data class BrowsePack(val entry: ResourceCatalogEntry, val bundled: Boolean)

@Composable
private fun InstalledAppWidgetsLink(zh: Boolean, onOpen: (() -> Unit)?) {
    MacGlassSectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ResourceHeader("widget", packText("extensions.community_widgets", "App widgets", "应用小组件", zh),
                if (zh) "直接使用 Android 已安装应用提供的小组件。绑定走系统授权，不从这里安装应用。" else
                    "Add widgets from installed Android apps. Binding uses Android permission; this page never installs apps.")
            if (onOpen != null) WorkspaceAction(if (zh) "打开组件商店" else "Open widget store", onOpen)
            else OpalText(if (zh) "位置：DeX 设置 → 桌面小组件 → 组件商店。" else
                "Find it in DeX Settings → Desktop Widgets → Widget Store.", fontSize = 12.sp,
                color = OpalPalette.TextSecondary)
        }
    }
}
