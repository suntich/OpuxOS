package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.settings.SettingId
import android.view.Display
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.update.AppUpdateLogic.UpdateChannel
import io.github.lengsukq.opaldesk.plugins.PluginChannels
import kotlinx.coroutines.coroutineScope
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.compositor.openConsoleSectionAction
import io.github.lengsukq.opaldesk.OfficialPluginState
import io.github.lengsukq.opaldesk.officialPluginState
import io.github.lengsukq.opaldesk.installOfficialPlugin
import io.github.lengsukq.opaldesk.verifyOfficialPluginManifest
import io.github.lengsukq.opaldesk.uninstallOfficialPlugin
import io.github.lengsukq.opaldesk.plugins.OfficialPluginCatalog
import io.github.lengsukq.opaldesk.plugins.ProjectionConnectionService
import io.github.lengsukq.opaldesk.plugins.OfficialPluginDownloads
import io.github.lengsukq.opaldesk.plugins.OfficialPluginImport
import io.github.lengsukq.opaldesk.plugins.OfficialPluginUpdateChecker
import io.github.lengsukq.opaldesk.plugins.OfficialPluginVersion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shows official plugins and explicit preview build capabilities. */
@Composable
internal fun OfficialPluginsSection(
    connected: Boolean,
    isZh: Boolean,
    navController: ConsoleNavigationController? = null,
    onOpenMoonlightLab: (() -> Unit)? = null,
    installedOnly: Boolean = false,
) {
    val openMoonlightLab = onOpenMoonlightLab ?: navController?.let { controller ->
        { controller.jumpToSection(2, ConsoleSectionKeys.LABS_MOONLIGHT) }
    }
    val ctx = LocalContext.current
    val onPrimaryDisplay = LocalView.current.display?.displayId == Display.DEFAULT_DISPLAY
    val hasResultOwner = LocalActivityResultRegistryOwner.current != null
    val onPhone = onPrimaryDisplay && hasResultOwner
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(OfficialPluginState()) }
    val busy by OfficialPluginUpdateChecker.activeOperation.collectAsState()
    val projection by ProjectionConnectionService.status.collectAsState()
    val directory by remember(ctx) { PluginChannels.observe(ctx) }.collectAsState()
    val session = directory.session
    val route = session.feed.route
    val track = session.feed.track
    val releases = directory.releases
    var operationJob by remember { mutableStateOf<Job?>(null) }
    var installing by remember { mutableStateOf(false) }
    val remote by BridgeClient.remoteStatusFlow.collectAsState()
    var progress by remember { mutableStateOf<Int?>(null) }
    var message by remember(session) { mutableStateOf("") }
    val plugins = OfficialPluginCatalog.entries.filter {
        (!it.localOnly || it.supported(state)) && (!installedOnly || it.version(state) > 0 || it.bundled(state))
    }
    var expanded by remember { mutableStateOf<String?>(null) }
    var confirmRemove by remember(session) { mutableStateOf<String?>(null) }
    val candidates = plugins.filter { it.supported(state) && !it.bundled(state) }
    val ids = candidates.map { it.id }
    var checking by remember(session) { mutableStateOf(false) }
    var checkRequest by remember(session) { mutableIntStateOf(0) }
    LaunchedEffect(session) {
        if (!installing) operationJob?.cancel()
    }
    LaunchedEffect(connected, ids, checkRequest, session) {
        if (!connected || ids.isEmpty()) return@LaunchedEffect
        var manual = checkRequest > 0
        while (true) {
            checking = true
            try {
                coroutineScope {
                    ids.forEach { id -> launch { OfficialPluginUpdateChecker.check(ctx, session, id, force = manual) } }
                }
            } finally { checking = false }
            manual = false
            val failed = ids.any { (PluginChannels.published(session, it)?.version ?: -1L) < 0L }
            kotlinx.coroutines.delay(if (failed) 60_000L else 6 * 60 * 60 * 1000L)
        }
    }

    LaunchedEffect(connected) {
        if (!connected) { state = OfficialPluginState(); return@LaunchedEffect }
        while (true) {
            val latest = withContext(Dispatchers.IO) { BridgeClient.officialPluginState() }
            if (busy == null) state = latest
            kotlinx.coroutines.delay(3000)
        }
    }

    fun operation(id: String, remove: Boolean, localUri: Uri? = null) {
        if (!PluginChannels.active(ctx, session)) return
        val descriptor = OfficialPluginCatalog.find(id) ?: return
        if (ProjectionConnectionService.status.value.owns(descriptor.key)) return
        if (busy != null || !connected || !onPhone || !descriptor.supported(state) ||
            (if (remove) descriptor.removalBlocked(state) else descriptor.updateBlocked(state, remote))) return
        val release = if (remove || localUri != null) null else releases[id] ?: return
        val header = release?.header()
        if (!remove && localUri == null && (header == null || release.channel?.track != track ||
                release.route != route || release.version <= descriptor.version(state))) return
        if (!OfficialPluginUpdateChecker.tryBeginOperation(id)) return
        progress = null
        message = ""
        installing = remove
        operationJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                val result = withContext(Dispatchers.IO) {
                    if (remove) BridgeClient.uninstallOfficialPlugin(id)
                    else {
                        val file = if (localUri != null) OfficialPluginImport.copy(ctx, id, localUri)
                            else OfficialPluginDownloads.download(ctx, id, requireNotNull(release?.channel), requireNotNull(release).route) { progress = it }
                        try {
                            currentCoroutineContext().ensureActive()
                            val signedHeader = file.inputStream().use { OfficialPluginImport.header(it, id, track) }
                            if (localUri == null && !signedHeader.contentEquals(header)) return@withContext "release_changed"
                            val candidate = BridgeClient.verifyOfficialPluginManifest(id, signedHeader)
                            if (candidate !in 1..OfficialPluginVersion.MAX_CODE) return@withContext "invalid_package"
                            val installed = BridgeClient.officialPluginState()[descriptor.key]
                            if (installed.version > candidate) return@withContext "downgrade"
                            if (installed.version == candidate && installed.beta != (track == UpdateChannel.BETA)) {
                                return@withContext "channel_conflict"
                            }
                            currentCoroutineContext().ensureActive()
                            if (!PluginChannels.active(ctx, session)) return@withContext "wrong_channel"
                            installing = true
                            BridgeClient.installOfficialPlugin(id, file, signedHeader)
                        }
                        finally { file.delete() }
                    }
                }
                message = when (result) {
                    "" -> if (isZh) "操作完成" else "Completed"
                    "restart_required" -> if (isZh) "请先重启引擎" else "Restart the engine first"
                    "disable_required" -> if (isZh) "请先关闭公网远程控制" else "Disable public remote access first"
                    "release_changed" -> if (isZh) "发布版本已变化，请重新检查更新" else "Release changed; check for updates again"
                    "wrong_channel" -> if (isZh) "插件渠道已切换，请重新选择" else "Plugin channel changed. Select the package again."
                    "channel_conflict" -> if (isZh) "渠道不同，请选择更高版本" else "Switching channels requires a newer version."
                    "downgrade" -> if (isZh) "不允许安装低于当前版本的插件" else "Plugin downgrade is not allowed"
                    else -> if (isZh) "插件验证或安装失败" else "Plugin verification or installation failed"
                }
                if (result == "release_changed") checkRequest++
            } catch (e: CancellationException) {
                message = if (isZh) "下载已取消" else "Download cancelled"
                throw e
            }
            catch (e: Exception) {
                message = if (e is OfficialPluginImport.ChannelMismatch) {
                    if (isZh) "插件包与所选渠道不符，已取消安装" else "Package channel mismatch. Installation cancelled."
                } else if (e is OfficialPluginImport.UnsupportedApi) {
                    if (isZh) "该插件与当前宿主版本不兼容" else "This plugin is incompatible with this host."
                } else if (e.message == "release_changed") {
                    checkRequest++
                    if (isZh) "发布版本已变化，请重新检查更新" else "Release changed; check for updates again"
                } else if (e.message == "not_published") {
                    if (isZh) "官方插件尚未发布" else "Official plugin has not been published"
                } else if (localUri != null) {
                    if (isZh) "读取或验证失败，请选择所选渠道的官方签名包" else "Local plugin invalid; choose a matching official signed package"
                } else if (isZh) "下载失败，请检查网络或切换上方下载线路" else "Download failed; check your network or switch the download route above"
            } finally {
                OfficialPluginUpdateChecker.endOperation()
                progress = null
                installing = false
            }
            state = withContext(Dispatchers.IO) {
                BridgeClient.refreshRemoteStatus()
                BridgeClient.officialPluginState()
            }
        }
    }

    var importId by androidx.compose.runtime.saveable.rememberSaveable(session) { mutableStateOf<String?>(null) }
    val importLauncher = if (onPhone) rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = importId
        importId = null
        if (uri != null && id != null && PluginChannels.active(ctx, session)) operation(id, false, uri)
    } else null
    Column(
        modifier = Modifier.fillMaxWidth().consoleSearchAnchor(navController, ConsoleSectionKeys.PLUGINS),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val updateCount = plugins.count { it.supported(state) && OfficialPluginVersion.hasUpdate(it.version(state), releases[it.id]?.version ?: -1) }
        val isDark = OpalPalette.isDark

        // Header Frosted Glass Card
        MacGlassSectionCard(
            modifier = Modifier.fillMaxWidth(),
            accentBorder = if (updateCount > 0) OpalPalette.AccentBlue else null,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    OpalText(
                        text = if (isZh) "官方插件中心" else "Official plugins",
                        modifier = Modifier.weight(1f).settingSearchHighlight(SettingId.PLUGIN_CENTER),
                        fontSize = 16.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                    )
                    OpalButton(
                        label = if (checking) { if (isZh) "检查中…" else "Checking…" }
                        else if (isZh) "检查更新" else "Check updates",
                        compact = true,
                        filled = updateCount > 0,
                        enabled = connected && ids.isNotEmpty() && !checking && busy == null,
                        onClick = { checkRequest++ },
                    )
                }
                if (session.allowBeta) {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val wide = maxWidth >= 390.dp
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            if (wide) OpalText(
                                text = if (isZh) "插件渠道" else "Plugin channel",
                                fontSize = 13.sp,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            OpalSegmentedRow(
                                options = listOf(if (isZh) "正式版" else "Stable", if (isZh) "测试版" else "Beta"),
                                selectedIndex = track.ordinal,
                                disabledIndices = if (busy == null) emptySet() else setOf(1 - track.ordinal),
                                onSelect = { index -> PluginChannels.choose(ctx, UpdateChannel.entries[index]) },
                                modifier = if (wide) Modifier.width(230.dp) else Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                val available = ids.map { releases[it]?.version }
                val networkFailure = OfficialPluginVersion.UNKNOWN in available
                val emptyBeta = track == UpdateChannel.BETA && ids.isNotEmpty() &&
                    available.all { it == OfficialPluginVersion.NOT_PUBLISHED }
                val directoryHint = when {
                    checking -> if (isZh) "正在检查所选渠道的插件…" else "Checking the selected channel…"
                    networkFailure -> if (isZh) "部分插件检查失败，请重试或切换下载线路。"
                        else "Some checks failed. Retry or change the download route."
                    emptyBeta -> if (isZh) "暂未发布测试插件，可切换到正式版。"
                        else "No beta plugins published yet. Switch to Stable to browse releases."
                    updateCount > 0 -> if (isZh) "$updateCount 项可更新，需手动安装。"
                        else "$updateCount updates available. Install individually."
                    session.allowBeta -> if (isZh) "切换只改变更新来源，不会替换已安装的插件。"
                        else "Changing the source leaves installed plugins untouched."
                    else -> if (isZh) "按需扩展公网访问、串流与车机连接。" else "Add remote access, streaming and in-car connections."
                }
                OpalText(
                    text = directoryHint,
                    fontSize = 12.sp,
                    color = if (networkFailure && !checking) OpalPalette.AccentAmber else OpalPalette.TextSecondary,
                )
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GitHubRoutePicker(
                    selected = route,
                    enabled = busy == null,
                    onSelect = { AppPrefs.setUpdateDownloadRoute(ctx, it.index) },
                )
                OpalText(text = if (isZh) "与应用更新共用线路，用于插件检查和下载。"
                    else "Shared with app updates; used for plugin checks and downloads.",
                    fontSize = 11.sp, color = OpalPalette.TextMuted)
            }
        }

        if (!connected || !onPhone) {
            MacGlassSectionCard(
                modifier = Modifier.fillMaxWidth(),
                accentBorder = OpalPalette.AccentAmber.copy(alpha = 0.45f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!connected) {
                        OpalText(
                            text = if (isZh) "连接主机引擎后即可管理插件。" else "Connect the host engine to manage plugins.",
                            fontSize = 12.5.sp,
                            color = OpalPalette.TextPrimary,
                        )
                    }
                    if (!onPhone) {
                        OpalText(
                            text = if (isZh) "请在手机主屏安装、更新或卸载插件。" else "Install, update or uninstall plugins on the phone.",
                            fontSize = 12.5.sp,
                            color = OpalPalette.TextSecondary,
                        )
                        OpalButton(
                            label = if (isZh) "在手机主屏打开插件中心" else "Open plugins on phone",
                            compact = true, filled = false,
                            onClick = { openConsoleSectionAction(ctx, !onPrimaryDisplay, null, 4, ConsoleSectionKeys.PLUGINS) },
                        )
                    }
                }
            }
        }

        val vehicles = plugins.filter {
            it.key.connector != null && it.key != io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id.AIRPLAY &&
                it.supported(state) && it.version(state) > 0
        }
        val canConnect = connected && onPhone && busy == null && !projection.active
        val usbPrompt = if (connected && onPhone && vehicles.isNotEmpty()) {
            VehicleUsbPrompt(vehicles.associate { it.key to it.version(state) }, canConnect, isZh) { id ->
                val plugin = vehicles.first { it.key == id }
                expanded = plugin.id
                ProjectionConnectionService.start(ctx, id, plugin.version(state), true)
            }
        } else false
        if (canConnect && expanded == null && !usbPrompt) {
            NearbyVehicles(vehicles.map { it.key }.toSet(), isZh) { peer ->
                val plugin = vehicles.first { it.key == peer.plugin }
                expanded = plugin.id
                ProjectionConnectionService.start(ctx, peer.plugin, plugin.version(state), false, peer.address)
            }
        }
        val sessionPlugin = plugins.find { it.key == projection.id && (projection.active || it.id == expanded) }
        if (connected && onPhone && sessionPlugin != null && sessionPlugin.version(state) > 0) {
            MacGlassSectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OpalText(sessionPlugin.title(isZh))
                    ProjectionPanel(sessionPlugin.key, sessionPlugin.version(state), isZh)
                }
            }
        }
        plugins.forEach { plugin ->
            key(plugin.id) {
                val inUse = projection.owns(plugin.key)
                val version = plugin.version(state)
                val bundled = plugin.bundled(state)
                val supported = plugin.supported(state)
                val latest = releases[plugin.id]?.version ?: OfficialPluginVersion.UNKNOWN
                val hasUpdate = OfficialPluginVersion.hasUpdate(version, latest)
                val note = when {
                    plugin.key == io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id.AIRPLAY ->
                        if (isZh) "实验插件，支持局域网 AirPlay / 乐播兼容接收端，需与接收端位于同一 Wi-Fi。"
                        else "Experimental plugin for LAN AirPlay and HappyCast-compatible receivers on the same Wi-Fi."
                    plugin.key.connector != null -> if (isZh) "实验插件，尚未完成原厂车机兼容性验证，请在驻车时配对和操作。" else "Experimental plugin; OEM head unit compatibility is unverified. Pair and interact only while parked."
                    plugin.localOnly -> if(isZh) "实验包仅供安装验证，暂不支持连接原厂车机。" else "Lab package for installation verification; vehicle connection is not available."
                    plugin.id == "moonlight" && state.restartRequired ->
                        if (isZh) "原生库已加载，更新或卸载前请重启引擎。" else "Restart the engine before updating or removing the loaded library."
                    plugin.id == "ipv6" && remote.isPublicIpv6Enabled ->
                        if (isZh) "更新前请关闭公网访问；卸载只断开公网连接。" else "Disable public access before updating; uninstall disconnects public peers only."
                    !supported && !bundled && connected && state.ipv6Bundled ->
                        if (isZh) "当前为预览构建，未配置官方插件通道。请安装正式构建。" else "Preview build without the official plugin channel. Install an official build."
                    !supported && !bundled && connected && plugin.id == "moonlight" && state.ipv6Supported ->
                        if (isZh) "Moonlight 插件仅支持 arm64-v8a 设备。" else "Moonlight requires an arm64-v8a device."
                    !supported && !bundled && connected ->
                        if (isZh) "当前构建或设备暂不支持此插件。" else "This build or device does not support this plugin."
                    else -> ""
                }
                MacGlassSectionCard(
                    modifier = Modifier.fillMaxWidth().settingSearchHighlight(
                        when (plugin.id) {
                            "moonlight" -> SettingId.MOONLIGHT
                            "ipv6" -> SettingId.IPV6
                            else -> null
                        },
                    ),
                    accentBorder = when {
                        version == -2L -> OpalPalette.AccentDanger
                        hasUpdate -> OpalPalette.AccentBlue
                        else -> null
                    },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OfficialPluginRow(
                            plugin.title(isZh), version, latest, plugin.description(isZh), note, isZh,
                            connected && onPhone && busy == null && supported && !inUse && !plugin.updateBlocked(state, remote),
                            connected && onPhone && busy == null && supported && !inUse && !plugin.removalBlocked(state),
                            { operation(plugin.id, false) }, { confirmRemove = plugin.id },
                            bundled = bundled, supported = supported, installedBeta = state[plugin.key].beta,
                            track = track, checking = checking && releases[plugin.id] == null,
                        )
                        if (connected && importLauncher != null && supported && !bundled) {
                            OpalButton(
                                label = if (isZh) "导入本地插件包" else "Import local plugin",
                                compact = true, filled = false,
                                enabled = busy == null && importId == null && !inUse && !plugin.updateBlocked(state, remote),
                                onClick = {
                                    importId = plugin.id
                                    try {
                                        importLauncher.launch(arrayOf("*/*"))
                                    } catch (_: Exception) {
                                        importId = null
                                        message = if (isZh) "无法打开文件选择器，请重试" else "Unable to open file picker; please try again"
                                    }
                                },
                            )
                        }
                        if (plugin.id == "moonlight" && connected) {
                            OpalText(text = if (isZh) {
                                if (version > 0 || bundled) "在实验室启用 Moonlight；连接与配对仍在本页管理。"
                                else "使用 Moonlight 前请先安装插件，再从实验室启用服务。"
                            } else {
                                if (version > 0 || bundled) "Enable Moonlight in Labs; manage connections and pairing here."
                                else "Install the plugin before enabling the Moonlight service in Labs."
                            }, fontSize = 11.5.sp, color = OpalPalette.TextSecondary)
                        }
                        if (connected && (version > 0 || bundled)) {
                            OpalButton(
                                label = if (expanded == plugin.id) {
                                    if (isZh) "收起配置" else "Hide settings"
                                } else if (plugin.id == "moonlight") {
                                    if (isZh) "Moonlight 设置" else "Moonlight settings"
                                } else if (isZh) "插件设置" else "Plugin settings",
                                compact = true,
                                filled = false,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { expanded = if (expanded == plugin.id) null else plugin.id },
                            )
                            if (expanded == plugin.id) {
                                if (plugin != sessionPlugin && plugin.key.connector != null && onPhone && (busy != plugin.id || inUse)) {
                                    ProjectionPanel(plugin.key, version, isZh)
                                }
                                RegisteredPluginSettings(plugin.id, version, bundled, connected, isZh, openMoonlightLab)
                            }
                        }
                        if (confirmRemove == plugin.id && connected && supported && (version > 0 || version == -2L)) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(OpalShapes.control)
                                    .background(OpalPalette.AccentDanger.copy(alpha = if (isDark) 0.14f else 0.08f))
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OpalText(
                                    text = if (plugin.id == "ipv6" && remote.isPublicIpv6Enabled) {
                                        if (isZh) "卸载将断开公网连接，局域网投屏不受影响。" else "Uninstall disconnects public peers; LAN sharing stays available."
                                    } else if (isZh) "确定卸载此插件？" else "Uninstall this plugin?",
                                    fontSize = 12.5.sp,
                                    color = OpalPalette.TextPrimary,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OpalButton(
                                        label = if (isZh) "取消" else "Cancel",
                                        compact = true,
                                        filled = false,
                                        onClick = { confirmRemove = null },
                                    )
                                    OpalButton(
                                        label = if (isZh) "确认卸载" else "Confirm uninstall",
                                        compact = true,
                                        enabled = busy == null && onPhone && !inUse && !plugin.removalBlocked(state),
                                        onClick = { confirmRemove = null; expanded = null; operation(plugin.id, true) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (busy != null) {
            MacGlassSectionCard(
                modifier = Modifier.fillMaxWidth(),
                accentBorder = OpalPalette.AccentBlue.copy(alpha = 0.5f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    OpalText(
                        text = progress?.let { if (isZh) "正在下载… $it%" else "Downloading… $it%" }
                            ?: if (isZh) "正在处理…" else "Working…",
                        fontSize = 12.5.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                    )
                    if (!installing && operationJob?.isActive == true) {
                        OpalButton(
                            label = if (isZh) "取消下载" else "Cancel download",
                            compact = true,
                            filled = false,
                            onClick = { operationJob?.cancel() },
                        )
                    }
                }
            }
        }
        if (message.isNotBlank()) {
            MacGlassSectionCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                OpalText(text = message, fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
            }
        }
    }
}

@Composable
private fun PluginStatusPill(text: String, tone: androidx.compose.ui.graphics.Color) {
    val isDark = OpalPalette.isDark
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(tone.copy(alpha = if (isDark) 0.18f else 0.11f))
            .padding(horizontal = 9.dp, vertical = 3.5.dp),
    ) {
        OpalText(
            text = text,
            fontSize = 11.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            color = tone,
            maxLines = 1,
        )
    }
}

@Composable
private fun OfficialPluginRow(title: String, version: Long, latest: Long, description: String, note: String,
    isZh: Boolean, canInstall: Boolean, canRemove: Boolean, install: () -> Unit, remove: () -> Unit,
    bundled: Boolean, supported: Boolean, installedBeta: Boolean, track: UpdateChannel, checking: Boolean) {
    val update = OfficialPluginVersion.hasUpdate(version, latest)
    val statusBadge: Pair<String, androidx.compose.ui.graphics.Color> = when {
        bundled -> (if (isZh) "内置预览" else "Bundled") to OpalPalette.AccentCyan
        version == -2L -> (if (isZh) "需修复" else "Repair") to OpalPalette.AccentDanger
        version == -3L -> (if (isZh) "存储不可用" else "Unavailable") to OpalPalette.AccentAmber
        installedBeta -> (if (isZh) "测试版 ${OfficialPluginVersion.name(version)}"
            else "Beta ${OfficialPluginVersion.name(version)}") to OpalPalette.AccentAmber
        version > 0 -> (if (isZh) "已安装 ${OfficialPluginVersion.name(version)}" else "v${OfficialPluginVersion.name(version)}") to OpalPalette.AccentEmerald
        else -> (if (isZh) "未安装" else "Not installed") to OpalPalette.TextMuted
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            OpalText(
                text = title,
                fontSize = 15.5.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PluginStatusPill(text = statusBadge.first, tone = statusBadge.second)
                if (update && supported && !bundled) {
                    PluginStatusPill(
                        text = if (isZh) "有新版" else "Update",
                        tone = OpalPalette.AccentBlue,
                    )
                }
            }
        }
        OpalText(text = description, fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        val latestLabel = when {
            checking -> if (isZh) "正在检查版本…" else "Checking version…"
            latest == OfficialPluginVersion.INCOMPATIBLE -> if (isZh) "插件接口与当前宿主不兼容" else "Incompatible with this version of OpalDesk"
            latest == OfficialPluginVersion.UNVERIFIED -> if (isZh) "无法验证渠道或签名，已阻止安装" else "Channel or signature not verified. Installation blocked."
            latest > 0 && latest == version && installedBeta != (track == UpdateChannel.BETA) ->
                if (isZh) "切换渠道后需等待更高版本" else "A newer version is required to change channels."
            installedBeta && track == UpdateChannel.STABLE && latest in 1L until version ->
                if (isZh) "正式版 ${OfficialPluginVersion.name(latest)} 低于已装测试版，不会降级"
                else "Stable ${OfficialPluginVersion.name(latest)} is older. Your beta will be kept."
            update -> if (isZh) "可更新至 ${OfficialPluginVersion.name(latest)}" else "Update available · ${OfficialPluginVersion.name(latest)}"
            latest > 0 && version == latest -> if (isZh) "已是最新版本" else "Up to date"
            latest > 0 && latest < version -> if (isZh) "当前版本高于发布版本" else "Installed version is newer"
            latest > 0 -> if (isZh) "最新版本 · ${OfficialPluginVersion.name(latest)}" else "Latest · ${OfficialPluginVersion.name(latest)}"
            latest == OfficialPluginVersion.NOT_PUBLISHED && track == UpdateChannel.BETA ->
                if (isZh) "暂无测试版" else "No beta published"
            latest == OfficialPluginVersion.NOT_PUBLISHED -> if (isZh) "尚未发布" else "Not published"
            else -> if (isZh) "暂未确认最新版本" else "Latest version not verified"
        }
        if (supported && !bundled) OpalText(text = latestLabel, fontSize = 11.5.sp, color = OpalPalette.TextMuted)
        if (note.isNotEmpty()) OpalText(text = note, fontSize = 11.5.sp, color = OpalPalette.AccentAmber)
        if (supported && !bundled) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OpalButton(label = if (version > 0) {
                if (update) { if (isZh) "更新至 ${OfficialPluginVersion.name(latest)}" else "Update to ${OfficialPluginVersion.name(latest)}" }
                else if (isZh) "已安装" else "Installed"
            } else if (version == -2L) { if (isZh) "修复插件" else "Repair" }
            else if (isZh) "下载并安装" else "Download & install",
                compact = true, enabled = canInstall && latest > 0 && (version == 0L || version == -2L || update), onClick = install)
            if (version > 0 || version == -2L) OpalButton(label = if (isZh) "卸载" else "Uninstall",
                compact = true, filled = false, enabled = canRemove, onClick = remove)
        }
    }
}
