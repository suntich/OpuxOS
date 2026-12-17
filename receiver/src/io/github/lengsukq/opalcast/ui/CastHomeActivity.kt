package io.github.lengsukq.opalcast.ui

import io.github.lengsukq.opaldesk.l10n.packString

import io.github.lengsukq.opaldesk.l10n.packText

import android.app.Activity
import io.github.lengsukq.opaldesk.net.Ipv6PairingLink
import io.github.lengsukq.opaldesk.net.Ipv6QrScanActivity
import io.github.lengsukq.opaldesk.net.Ipv6TlsPinStore
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opalcast.compat.AndroidApiCompat
import io.github.lengsukq.opalcast.net.DiscoveredHostPeer
import io.github.lengsukq.opalcast.net.OpalCastClient
import io.github.lengsukq.opalcast.net.BackgroundDevicePool
import io.github.lengsukq.opalcast.net.CastTargetGate
import io.github.lengsukq.opalcast.net.PeerDiscoveryManager
import io.github.lengsukq.opalcast.net.UsbTetherDiscovery
import io.github.lengsukq.opalcast.policy.ReceiverPolicy
import io.github.lengsukq.opalcast.policy.UsbTetherPolicy
import io.github.lengsukq.opalcast.prefs.ReceiverLocalePolicy
import io.github.lengsukq.opalcast.prefs.ReceiverPrefs

/** OpalCast receiver home (Android 5.0–17, 32/64-bit), built with Android framework views. */
class CastHomeActivity : Activity() {
    companion object {
        internal const val REQ_LOCAL_NET = 201
        internal const val REQ_IPV6_QR = 202
    }

    internal lateinit var rootScroll: ScrollView
    internal lateinit var contentColumn: LinearLayout
    internal lateinit var localNetBanner: LinearLayout
    internal lateinit var activeFloatingBanner: LinearLayout
    internal lateinit var activeFloatingTitle: TextView
    internal lateinit var peersContainer: LinearLayout
    internal lateinit var usbSectionCard: LinearLayout
    internal lateinit var usbPeersContainer: LinearLayout
    internal lateinit var usbScanStatus: TextView
    internal lateinit var manualInput: EditText
    internal lateinit var recentContainer: LinearLayout
    internal lateinit var codecStatusText: TextView

    private var discoveredPeers: List<DiscoveredHostPeer> = emptyList()
    private var usbPeers: List<UsbTetherPolicy.DiscoveredUsbTetherPeer> = emptyList()
    private var usbScanning = false
    internal var workspacePage = 0
    internal val pageScroll = IntArray(3)
    private var activeAppPicker: RemoteAppPickerDialog? = null
    private var launchingViewer = false
    private var switchAttempt: Any? = null
        set(value) {
            field = value
            syncWorkspaceBackCallback()
        }
    internal var recentRenderKey: List<Any>? = null
    internal lateinit var settingsSearch: EditText

    private fun deviceKey(host: String, port: Int) =
        castDeviceKey(host, port, BackgroundDevicePool.fingerprint(host, port))

    private fun connectionLabel(host: String, port: Int): String {
        val zh = resources.configuration.locale.language == "zh"
        if (activeFloating?.let { deviceKey(it.host, it.port) == deviceKey(host, port) } == true)
            return packText("ui.cast_home_activity.casting.d694934e", "Casting", "正在投屏", zh)
        return when (BackgroundDevicePool.snapshot(host, port)?.state) {
            BackgroundDevicePool.State.ONLINE -> packString(R.string.background_online)
            BackgroundDevicePool.State.CONNECTING -> packString(R.string.background_connecting)
            BackgroundDevicePool.State.FAILED -> packString(R.string.background_failed)
            BackgroundDevicePool.State.OFFLINE -> packString(R.string.background_offline)
            null -> packText("ui.cast_home_activity.nearby.8690b1d0", "Nearby", "附近", zh)
        }
    }

    internal fun refreshDevices() {
        renderRecentPeers()
        renderDiscoveredPeers()
        renderUsbPeers()
    }

    private var workspaceBackCallback: Any? = null
    internal data class WorkspaceDevice(val title: String, val host: String, val port: Int)
    internal var selectedDevice: WorkspaceDevice? = null
    private var deviceListScrollY = 0
    private var returnFocusTag: String? = null
    internal lateinit var deviceDetail: LinearLayout
    internal lateinit var selectPage: (Int) -> Unit
    internal var settingsQuery = ""
    internal var deviceLayout = 1
    internal var discoveredRenderKey: List<Any>? = null
    internal var usbRenderKey: List<Any>? = null
    internal var deviceQuery = ""

    private fun matchesDevice(vararg values: String): Boolean = deviceQuery.trim().split(Regex("\\s+")).all { term ->
        values.any { it.contains(term, ignoreCase = true) }
    }
    private var activeFloating: FloatingCastService.ActiveFloatingInfo? = null

    private val peerListener: (List<DiscoveredHostPeer>) -> Unit = { list ->
        discoveredPeers = list
        refreshDevices()
    }
    private val usbListener: (List<UsbTetherPolicy.DiscoveredUsbTetherPeer>, Boolean) -> Unit = { list, scanning ->
        usbPeers = list
        usbScanning = scanning
        refreshDevices()
    }
    private val floatingListener: (FloatingCastService.ActiveFloatingInfo?) -> Unit = { info ->
        activeFloating = info
        renderActiveFloatingBanner()
        refreshDevices()
    }
    private val backgroundDeviceListener: () -> Unit = {
        refreshDevices()
        selectedDevice?.let { renderDeviceWorkspace(it) }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(ReceiverLocalePolicy.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        deviceLayout = ReceiverPrefs.getWorkspaceLayout(this)
        savedInstanceState?.let {
            workspacePage = it.getInt("page").coerceIn(0, 2)
            settingsQuery = it.getString("settings").orEmpty()
            deviceQuery = it.getString("devices").orEmpty()
            it.getIntArray("scroll")?.let { a -> a.copyInto(pageScroll, endIndex = minOf(a.size, pageScroll.size)) }
            deviceListScrollY = it.getInt("listY")
            it.getString("host")?.let { host ->
                selectedDevice = WorkspaceDevice(it.getString("label") ?: host, host, it.getInt("port"))
            }
        }
        buildContent()
        savedInstanceState?.let {
            manualInput.setText(it.getString("address"))
            rootScroll.post { rootScroll.scrollTo(0, pageScroll[workspacePage]) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pageScroll[workspacePage] = rootScroll.scrollY
        outState.putIntArray("scroll", pageScroll)
        outState.putInt("page", workspacePage)
        outState.putInt("listY", deviceListScrollY)
        outState.putString("settings", settingsQuery)
        outState.putString("devices", deviceQuery)
        outState.putString("address", manualInput.text.toString())
        selectedDevice?.let {
            outState.putString("host", it.host)
            outState.putInt("port", it.port)
            outState.putString("label", it.title)
        }
    }

    override fun onStart() {
        super.onStart()
        activeAppPicker?.resumeCatalog()
        PeerDiscoveryManager.addListener(peerListener)
        UsbTetherDiscovery.addListener(usbListener)
        FloatingCastService.addStateListener(floatingListener)
        BackgroundDevicePool.addListener(backgroundDeviceListener)
        refreshDiscoveryState()
    }

    override fun onStop() {
        activeAppPicker?.pauseCatalog()
        PeerDiscoveryManager.removeListener(peerListener)
        UsbTetherDiscovery.removeListener(usbListener)
        FloatingCastService.removeStateListener(floatingListener)
        BackgroundDevicePool.removeListener(backgroundDeviceListener)
        PeerDiscoveryManager.stopBrowsing()
        if (!ReceiverPrefs.isUsbTetherEnabled(this)) {
            UsbTetherDiscovery.stop()
        }
        switchAttempt = null
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        io.github.lengsukq.opaldesk.diagnostics.FeedbackInbox.refresh()
        launchingViewer = false
        val pal = OpalCastTheme.resolve(this)
        AndroidApiCompat.applyHomeEdgeToEdge(this, pal.isDark, pal.bgCanvas)
        refreshDevices()
        refreshDiscoveryState()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            val pal = OpalCastTheme.resolve(this)
            AndroidApiCompat.applyHomeEdgeToEdge(this, pal.isDark, pal.bgCanvas)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        rebuildUi()
    }

    @Deprecated("Activity result retained for Android 5 compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAST_LABS) {
            if (resultCode == RESULT_OK) rebuildUi()
            return
        }
        if (requestCode != REQ_IPV6_QR || resultCode != RESULT_OK) return
        val link = Ipv6PairingLink.parse(data?.getStringExtra(Ipv6QrScanActivity.EXTRA_RESULT))
        if (link == null || Ipv6PairingLink.isLocalNumericAddress(link.host)) {
            Toast.makeText(this, packString(R.string.home_invalid_ip_toast), Toast.LENGTH_SHORT).show()
            return
        }
        Ipv6TlsPinStore.stageInvite(link)
        manualInput.setText(Ipv6PairingLink.formatEndpoint(link.host, link.port))
        launchViewer(link.host, link.port, link.host, OpalCastClient.DISPLAY_MODE_DEX)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_LOCAL_NET) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (granted) {
                refreshDiscoveryState()
            } else {
                Toast.makeText(this, packString(R.string.home_local_net_denied_toast), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun refreshDiscoveryState() {
        val hasLocalNet = AndroidApiCompat.hasLocalNetworkPermission(this)
        localNetBanner.visibility = if (hasLocalNet) View.GONE else View.VISIBLE
        if (hasLocalNet) {
            PeerDiscoveryManager.startBrowsing(this)
        }
        val usbOn = ReceiverPrefs.isUsbTetherEnabled(this)
        usbSectionCard.visibility = if (usbOn) View.VISIBLE else View.GONE
        if (usbOn) {
            UsbTetherDiscovery.start(this)
        } else {
            UsbTetherDiscovery.stop()
        }
    }

    internal fun buildSectionCard(
        pal: OpalCastPalette,
        title: String,
        subtitle: String,
        headerExtra: ((LinearLayout) -> Unit)? = null,
    ): LinearLayout = buildCastSectionCard(this, pal, title, subtitle, headerExtra)

    internal fun buildCodecSelectorRow(pal: OpalCastPalette): LinearLayout =
        buildCastCodecSelectorRow(this, pal) { rebuildUi() }

    internal fun buildThemeSelectorRow(pal: OpalCastPalette): LinearLayout =
        buildCastThemeSelectorRow(this, pal) { rebuildUi() }

    internal fun buildLanguageSelectorRow(pal: OpalCastPalette): LinearLayout =
        buildCastLanguageSelectorRow(this, pal)

    internal fun updateCodecStatusText() {
        val hw = AndroidApiCompat.probeLocalHardwareDecoders()
        val eff = AndroidApiCompat.resolvePreferredCastCodec(ReceiverPrefs.getVideoCodecPref(this)).uppercase()
        val avc = if (hw.hasHardwareAvc) "✓" else "✗"
        val hevc = if (hw.hasHardwareHevc) "✓" else "✗"
        val av1 = if (hw.hasHardwareAv1) "✓" else "✗"
        codecStatusText.text = packString(R.string.home_codec_status_fmt, eff, avc, hevc, av1) +
            if (ReceiverPrefs.isAv1ExperimentEnabled(this)) "\n" + packString(R.string.labs_av1_selected)
            else if (resources.configuration.locale.language == "zh") "\n推荐自动选择，下次投屏生效。" else "\nAuto recommended. Applies next session."
    }

    internal fun renderActiveFloatingBanner() {
        val info = activeFloating
        if (info == null) {
            activeFloatingBanner.visibility = View.GONE
        } else {
            activeFloatingTitle.text = info.peerName + " · " + packString(R.string.home_floating_active_fmt, info.appLabel)
            activeFloatingBanner.visibility = View.VISIBLE
        }
    }

    private fun visibleUsbKeys(): Set<String> =
        if (!ReceiverPrefs.isUsbTetherEnabled(this)) emptySet()
        else usbPeers.filter { matchesDevice(it.displayName, it.host, it.port.toString()) }
            .map { deviceKey(it.host, it.port) }.toSet()

    private fun renderDiscoveredPeers() {
        val usbKeys = visibleUsbKeys()
        val recentKeys = ReceiverPrefs.getRecentPeers(this).map { deviceKey(it.host, it.port) }
        val visiblePeers = discoveredPeers.filter { matchesDevice(it.displayName, it.host, it.port.toString()) }
            .filterNot { deviceKey(it.host, it.port) in usbKeys }
            .distinctBy { deviceKey(it.host, it.port) }
            .sortedBy { recentKeys.indexOf(deviceKey(it.host, it.port)).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE }
        val key = listOf(deviceLayout, deviceQuery, usbKeys, recentRenderKey.orEmpty(), visiblePeers.map { listOf(it.displayName, it.host, it.port, it.shortFingerprint, connectionLabel(it.host, it.port)) })
        if (discoveredRenderKey == key) return
        discoveredRenderKey = key
        peersContainer.removeAllViews()
        val pal = OpalCastTheme.resolve(this)
        if (visiblePeers.isEmpty()) {
            if (usbKeys.isNotEmpty() || (deviceQuery.isNotBlank() && recentContainer.childCount > 0)) return
            peersContainer.addView(TextView(this).apply {
                text = getString(if (deviceQuery.isBlank()) R.string.home_discover_empty else R.string.workspace_no_matches)
                setTextColor(pal.inkMuted)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                background = OpalCastTheme.roundedDrawable(this@CastHomeActivity, pal.bgElevated, 14, pal.border, 0.8f)
                setPadding(dp(12), dp(12), dp(12), dp(12))
            })
            return
        }
        var gridRow: LinearLayout? = null
        for ((index, peer) in visiblePeers.withIndex()) {
            val subtitle = buildString {
                append("${peer.host}:${peer.port}")
                if (peer.shortFingerprint.isNotBlank()) append(packString(R.string.home_peer_fingerprint_fmt, peer.shortFingerprint))
            }
            gridRow = addDeviceCard(peersContainer, gridRow, index, buildPeerRow(pal, peer.displayName, subtitle, peer.host, peer.port))
        }
    }

    private fun renderUsbPeers() {
        val filtered = usbPeers.filter { matchesDevice(it.displayName, it.host, it.port.toString()) }.distinctBy { deviceKey(it.host, it.port) }
        val key = listOf(deviceLayout, deviceQuery, usbScanning, filtered.map { listOf(it.displayName, it.host, it.port, it.shortFingerprint, it.interfaceName, connectionLabel(it.host, it.port)) })
        if (usbRenderKey == key) return
        usbRenderKey = key
        usbPeersContainer.removeAllViews()
        val pal = OpalCastTheme.resolve(this)
        usbScanStatus.text = when {
            usbScanning -> packString(R.string.home_usb_scanning)
            usbPeers.isEmpty() -> packString(R.string.home_usb_empty)
            else -> packString(R.string.home_usb_found_fmt, usbPeers.size)
        }
        var gridRow: LinearLayout? = null
        for ((index, peer) in filtered.withIndex()) {
            val subtitle = "${peer.host}:${peer.port} · ${peer.interfaceName}" +
                if (peer.shortFingerprint.isNotBlank()) " · ${peer.shortFingerprint}" else ""
            gridRow = addDeviceCard(usbPeersContainer, gridRow, index, buildPeerRow(pal, peer.displayName, subtitle, peer.host, peer.port))
        }
    }

    private fun renderRecentPeers() {
        val nearby = discoveredPeers.filter { matchesDevice(it.displayName, it.host, it.port.toString()) }
            .map { deviceKey(it.host, it.port) }.toSet() + visibleUsbKeys()
        val recents = ReceiverPrefs.getRecentPeers(this)
            .filter { deviceKey(it.host, it.port) !in nearby && matchesDevice(it.label, it.host, it.port.toString()) }
            .distinctBy { deviceKey(it.host, it.port) }
        val key = recents.map { listOf(it.label, it.host, it.port, BackgroundDevicePool.snapshot(it.host, it.port)?.state) }
        if (key == recentRenderKey) return
        recentRenderKey = key
        recentContainer.removeAllViews()
        recentContainer.visibility = if (recents.isEmpty()) View.GONE else View.VISIBLE
        if (recents.isEmpty()) return
        val pal = OpalCastTheme.resolve(this)
        recentContainer.addView(TextView(this).apply {
            text = packString(R.string.home_recent_title)
            setTextColor(pal.inkMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(5)
        })
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        recents.forEachIndexed { idx, item ->
            val endpoint = Ipv6PairingLink.formatEndpoint(item.host, item.port)
            val name = if (item.label == item.host) endpoint else "${item.label} ($endpoint)"
            val label = if (BackgroundDevicePool.snapshot(item.host, item.port) == null) name
                else "$name · ${connectionLabel(item.host, item.port)}"
            val targetTag = "recent:" + Ipv6PairingLink.formatEndpoint(item.host, item.port)
            row.addView(
                OpalCastTheme.buildPillButton(this, label, pal.chipBg, pal.inkSecondary, pal.border, bold = false) {
                    val text = endpoint
                    manualInput.setText(text)
                    manualInput.setSelection(text.length)
                    showDeviceWorkspace(item.label, item.host, item.port, targetTag)
                }.apply { tag = targetTag },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) leftMargin = dp(6)
                },
            )
        }
        scroll.addView(row)
        recentContainer.addView(scroll)
    }

    private fun usesDeviceGrid(): Boolean = deviceLayout == 1 &&
        (resources.configuration.screenWidthDp >= 480 && resources.configuration.screenWidthDp < 720 || resources.configuration.screenWidthDp >= 1200) &&
        resources.configuration.fontScale <= 1.15f

    private fun addDeviceCard(container: LinearLayout, previous: LinearLayout?, index: Int, card: View): LinearLayout? {
        if (!usesDeviceGrid()) {
            container.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
            return null
        }
        val row = if (index % 2 == 0 || previous == null) LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 2f
            container.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        } else previous
        row.addView(card, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (index % 2 == 0) marginEnd = dp(8) })
        return row
    }

    private fun buildPeerRow(pal: OpalCastPalette, title: String, subtitle: String, host: String, port: Int): LinearLayout {
        val detail = connectionLabel(host, port) + " · " + subtitle
        val targetTag = "peer:" + Ipv6PairingLink.formatEndpoint(host, port)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = OpalCastTheme.homeSurface(this@CastHomeActivity, pal, interactive = true)
            elevation = dp(1).toFloat()
            tag = targetTag
            isFocusable = true
            minimumHeight = dp(48)
            contentDescription = listOf(title, detail, packString(R.string.workspace_details)).joinToString(", ")
            setOnClickListener { showDeviceWorkspace(title, host, port, targetTag) }
            val inset = if (deviceLayout == 2) 16 else 12
            setPadding(dp(inset), dp(inset), dp(inset), dp(inset))
        }
        val identity = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        identity.addView(TextView(this).apply {
            text = title
            setTextColor(pal.inkPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        identity.addView(TextView(this).apply {
            text = detail
            setTextColor(pal.inkSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        card.addView(identity, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(TextView(this).apply {
            text = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) "‹" else "›"
            textSize = 18f
            setTextColor(pal.inkSecondary)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })
        return card
    }

    internal fun showDeviceWorkspace(title: String, host: String, port: Int, originTag: String) {
        deviceListScrollY = rootScroll.scrollY
        returnFocusTag = originTag
        val device = WorkspaceDevice(title, host, port)
        selectedDevice = device
        renderDeviceWorkspace(device)
        selectPage(0)
        rootScroll.scrollTo(0, 0)
        deviceDetail.getChildAt(0)?.requestFocus()
    }

    internal fun renderDeviceWorkspace(device: WorkspaceDevice) {
        val (title, host, port) = device
        val usbForward = io.github.lengsukq.opaldesk.net.UsbAdbForwardRoutes.isRoute(host)
        val pal = OpalCastTheme.resolve(this)
        val oldFocus = deviceDetail.findFocus()?.tag
        deviceDetail.removeAllViews()

        // Compact header row with back icon button + device title
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topBar.addView(
            OpalCastTheme.buildIconButton(
                this,
                pal,
                OpalCastTheme.CastIcon.BACK,
                packString(R.string.workspace_back_devices),
                bgColor = pal.chipBg,
                tintColor = pal.inkPrimary,
                borderColor = pal.border,
                sizeDp = 48,
                iconDp = 16,
            ) {
                navigateWorkspaceBack()
            }.apply { tag = "back" },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(10)
            },
        )
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = title
            setTextColor(pal.inkPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        titleCol.addView(TextView(this).apply {
            text = if (usbForward) "USB ADB" else Ipv6PairingLink.formatEndpoint(host, port)
            setTextColor(pal.inkSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        })
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        deviceDetail.addView(topBar, tightCardMargins())

        // Primary & Secondary Cast Actions Card
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = OpalCastTheme.homeSurface(this@CastHomeActivity, pal)
            elevation = dp(2).toFloat()
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val castActions = OpalCastTheme.buildActionStrip(this,
            OpalCastTheme.buildPillButton(this, packString(R.string.home_action_cast_desktop), pal.accentSoft, pal.accent) {
                launchViewer(host, port, title, OpalCastClient.DISPLAY_MODE_DEX)
            }.apply { tag = "cast" },
            OpalCastTheme.buildPillButton(this, packString(R.string.home_action_mirror), pal.chipBg, pal.inkPrimary, bold = false) {
                launchViewer(host, port, title, OpalCastClient.DISPLAY_MODE_MIRROR)
            }.apply { tag = "mirror" },
            OpalCastTheme.buildPillButton(this, packString(R.string.home_action_app_window), pal.chipBg, pal.inkPrimary, bold = false) {
                showAppPicker(RemoteAppPickerDialog(this, host, port, title,
                    onLaunched = { renderDeviceWorkspace(device) },
                    onFavoritesChanged = { renderDeviceWorkspace(device) }))
            }.apply { tag = "apps" },
        )
        panel.addView(castActions)
        deviceDetail.addView(panel, cardMargins())

        // Device Tools Card (2-per-row)
        val tools = buildSectionCard(pal, packString(R.string.cast_device_tools), packString(R.string.cast_device_tools_hint))
        deviceDetail.addView(tools, cardMargins())
        val background = BackgroundDevicePool.snapshot(host, port)
        val backgroundLabel = when (background?.state) {
            BackgroundDevicePool.State.ONLINE -> R.string.background_online
            BackgroundDevicePool.State.CONNECTING -> R.string.background_connecting
            BackgroundDevicePool.State.FAILED -> R.string.background_failed
            BackgroundDevicePool.State.OFFLINE -> R.string.background_offline
            null -> R.string.background_connect
        }
        val toolRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val isOnline = background?.state == BackgroundDevicePool.State.ONLINE
        toolRow.addView(
            OpalCastTheme.buildPillButton(this, getString(backgroundLabel), pal.chipBg, pal.inkPrimary, pal.border, bold = false) {
                if (!BackgroundDevicePool.toggle(this, host, port, title)) {
                    Toast.makeText(this, packString(R.string.background_limit), Toast.LENGTH_SHORT).show()
                }
            }.apply { tag = "background" },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (isOnline) marginEnd = dp(8)
            },
        )
        if (isOnline) {
            toolRow.addView(
                OpalCastTheme.buildPillButton(this, packString(R.string.remote_files_title), pal.secondarySoft, pal.secondaryAccent, pal.secondaryAccent) {
                    val fingerprint = BackgroundDevicePool.fingerprint(host, port) ?: return@buildPillButton
                    startActivity(Intent(this, RemoteFilesActivity::class.java).apply {
                        putExtra("host", host); putExtra("port", port); putExtra("name", title)
                        putExtra("fingerprint", fingerprint)
                        data = android.net.Uri.parse("opalcast-files://device/$fingerprint")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
                    })
                }.apply { tag = "files" },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
        tools.addView(toolRow, tightCardMargins())

        // Recent Apps Card (2-column grid)
        val apps = if (usbForward) emptyList() else ReceiverPrefs.getWorkspaceApps(this, host, port)
        val appPanel = buildSectionCard(pal, packString(R.string.workspace_recent_apps), packString(R.string.workspace_recent_apps_hint))
        if (apps.isEmpty()) {
            appPanel.addView(TextView(this).apply {
                text = packString(R.string.workspace_no_recent_apps)
                setTextColor(pal.inkMuted)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            }, tightCardMargins())
        } else {
            val capped = apps.take(16)
            var appRow: LinearLayout? = null
            capped.forEachIndexed { idx, app ->
                val favorite = ReceiverPrefs.isWorkspaceFavorite(this, host, port, app.appKey)
                if (idx % 2 == 0 || appRow == null) {
                    appRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        weightSum = 2f
                    }
                    appPanel.addView(appRow, tightCardMargins())
                }
                val btn = OpalCastTheme.buildPillButton(this, (if (favorite) "★ " else "") + app.label, pal.bgElevated, pal.inkPrimary, pal.border, bold = false) {
                    showAppPicker(RemoteAppPickerDialog(this, host, port, title,
                        onLaunched = { renderDeviceWorkspace(device) }, quickLaunchAppKey = app.appKey))
                }.apply {
                    tag = "app:" + app.appKey
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                appRow?.addView(
                    btn,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx % 2 == 0) marginEnd = dp(8)
                    },
                )
            }
        }
        deviceDetail.addView(appPanel, cardMargins())
        if (oldFocus != null && !deviceDetail.isInTouchMode) {
            (deviceDetail.findViewWithTag<View>(oldFocus) ?: deviceDetail.findViewWithTag<View>("cast"))?.requestFocus()
        }
    }

    internal fun navigateWorkspaceBack(): Boolean {
        if (switchAttempt != null) {
            switchAttempt = null
            return true
        }
        if (workspacePage == 0 && selectedDevice != null) {
            selectedDevice = null
            selectPage(0)
            val tag = returnFocusTag
            rootScroll.post {
                if (tag != null && !rootScroll.isInTouchMode) rootScroll.findViewWithTag<View>(tag)?.requestFocus()
                rootScroll.scrollTo(0, deviceListScrollY)
            }
            return true
        }
        if (workspacePage == 0) return false
        if (workspacePage == 1 && settingsQuery.isNotEmpty()) {
            settingsSearch.setText("")
        } else {
            pageScroll[workspacePage] = rootScroll.scrollY
            selectPage(0)
            rootScroll.post { rootScroll.scrollTo(0, pageScroll[0]) }
        }
        return true
    }

    // Register only while an internal back destination exists. At the root,
    // let the platform handle launcher/task back navigation normally.
    internal fun syncWorkspaceBackCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val needsCallback = workspacePage != 0 || selectedDevice != null || switchAttempt != null
        if (needsCallback && workspaceBackCallback == null) {
            val callback = OnBackInvokedCallback { navigateWorkspaceBack() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            workspaceBackCallback = callback
        } else if (!needsCallback) {
            clearWorkspaceBackCallback()
        }
    }

    private fun clearWorkspaceBackCallback() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (workspaceBackCallback as? OnBackInvokedCallback)?.let {
                onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
            }
            workspaceBackCallback = null
        }
    }

    // Lint's GestureBackNavigation detector does not recognize per-activity
    // platform callback migration. API 33+ uses the registered callback above.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Deprecated("Legacy back dispatch for Android 5–12; API 33+ uses OnBackInvokedCallback")
    override fun onBackPressed() {
        if (!navigateWorkspaceBack()) super.onBackPressed()
    }

    override fun onDestroy() {
        activeAppPicker?.dismiss()
        activeAppPicker = null
        CastUpdate.cancel(this)
        clearWorkspaceBackCallback()
        super.onDestroy()
    }

    internal fun connectManual(displayMode: Int) {
        val parsed = ReceiverPolicy.parseHostPort(manualInput.text?.toString())
        if (parsed == null) {
            Toast.makeText(this, packString(R.string.home_invalid_ip_toast), Toast.LENGTH_SHORT).show()
            return
        }
        launchViewer(parsed.host, parsed.port, parsed.host, displayMode)
    }

    internal fun openManualAppPicker() {
        val parsed = ReceiverPolicy.parseHostPort(manualInput.text?.toString())
        if (parsed == null) {
            Toast.makeText(this, packString(R.string.home_enter_ip_for_app_toast), Toast.LENGTH_SHORT).show()
            return
        }
        showAppPicker(RemoteAppPickerDialog(this, parsed.host, parsed.port, parsed.host))
    }

    private fun showAppPicker(picker: RemoteAppPickerDialog) {
        activeAppPicker?.dismiss()
        activeAppPicker = picker
        picker.show { if (activeAppPicker === picker) activeAppPicker = null }
    }

    private fun launchViewer(host: String, port: Int, label: String, displayMode: Int) {
        if (launchingViewer || switchAttempt != null) return
        val current = activeFloating
        if (current != null) {
            val zh = resources.configuration.locale.language == "zh"
            OpalCastTheme.dialogBuilder(this)
                .setTitle(packText("ui.cast_home_activity.switch_casting_session.fe5bae13", "Switch casting session", "切换投屏", zh))
                .setMessage(packText("ui.cast_home_activity.end_the_floating_session_on.8f8aa776", "End the floating session on {arg1} and connect to {arg2}?", "结束 {arg1} 的悬浮投屏，连接 {arg2}？", zh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(current.peerName), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(label))))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    if (activeFloating == current) {
                        val attempt = Any()
                        switchAttempt = attempt
                        FloatingCastService.stop(this)
                        val deadline = android.os.SystemClock.uptimeMillis() + 3000L
                        fun awaitRelease() {
                            if (switchAttempt !== attempt || isDestroyed || isFinishing) return
                            if (activeFloating == null && !CastTargetGate.shared.hasActiveMedia()) {
                                switchAttempt = null
                                openViewer(host, port, label, displayMode)
                            } else if (android.os.SystemClock.uptimeMillis() < deadline) {
                                window.decorView.postDelayed({ awaitRelease() }, 80L)
                            } else {
                                switchAttempt = null
                                Toast.makeText(this, packText("ui.cast_home_activity.previous_session_still_active_try.3d587675", "Previous session still active. Try again shortly.", "上次投屏尚未结束，请稍后重试。", zh), Toast.LENGTH_SHORT).show()
                            }
                        }
                        awaitRelease()
                    }
                }.show()
        } else openViewer(host, port, label, displayMode)
    }

    private fun openViewer(host: String, port: Int, label: String, displayMode: Int) {
        if (launchingViewer) return
        launchingViewer = true
        startActivity(
            Intent(this, CastViewerActivity::class.java).apply {
                putExtra(CastViewerActivity.EXTRA_HOST, host)
                putExtra(CastViewerActivity.EXTRA_PORT, port)
                putExtra(CastViewerActivity.EXTRA_LABEL, label)
                putExtra(CastViewerActivity.EXTRA_INITIAL_DISPLAY_MODE, displayMode)
            },
        )
    }

    internal fun rebuildUi() {
        val typed = manualInput.text?.toString().orEmpty()
        val scrollY = rootScroll.scrollY
        buildContent()
        rootScroll.post { rootScroll.scrollTo(0, scrollY) }
        if (typed.isNotEmpty()) {
            manualInput.setText(typed)
            manualInput.setSelection(typed.length)
        }
        refreshDiscoveryState()
    }

    internal fun cardMargins(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
        }

    internal fun tightCardMargins(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(9)
        }

    internal fun dp(v: Int): Int = OpalCastTheme.dp(this, v)
}
