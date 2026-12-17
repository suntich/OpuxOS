package io.github.lengsukq.opaldesk.compositor

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.lengsukq.opaldesk.bar.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.DockCustomizationStore
import io.github.lengsukq.opaldesk.protocol.CompositorGeometry
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.OpalBrandIcon
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.desktopMenuBarFilm
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.l10n.packString

data class TrayNetworkState(
    val wifiEnabled: Boolean = false,
    val wifiConnected: Boolean = false,
    val ethernetConnected: Boolean = false,
)

/**
 * Pure JVM-testable resolution of Wi-Fi vs Ethernet status bar visibility.
 * When Wi-Fi radio is explicitly OFF (`wifiRadioEnabled == false`), [wifiConnected] is ALWAYS
 * `false` so the menu bar never displays a stale or Ethernet-borrowed Wi-Fi icon.
 */
fun resolveTrayNetworkState(
    wifiRadioEnabled: Boolean?,
    hasWifiTransport: Boolean,
    hasEthernetTransport: Boolean,
): TrayNetworkState {
    val wifiOn = when (wifiRadioEnabled) {
        true -> true
        false -> false
        null -> hasWifiTransport
    }
    val wifiConn = wifiOn && hasWifiTransport
    return TrayNetworkState(
        wifiEnabled = wifiOn,
        wifiConnected = wifiConn,
        ethernetConnected = hasEthernetTransport,
    )
}

/**
 * Pure JVM-testable workstation policies for the optional global Top Menu Bar and its
 * conflict guards with Dock edge placement & fallback pills.
 */
object TopMenuBarPolicy {
    fun resolveEffectiveTopBarDp(topBarVisible: Boolean): Float =
        CompositorGeometry.effectiveTopBarDp(topBarVisible)

    /**
     * Show the bottom floating fallback pill ONLY when both Dock and Top Menu Bar are hidden,
     * preventing both dead-ends (touch-only users stranded) and bottom redundancy when Top Bar is on.
     */
    fun shouldShowHiddenDockPill(dockVisible: Boolean, topBarVisible: Boolean): Boolean =
        !dockVisible && !topBarVisible

    /**
     * Show quick Apps & Exposé chips on the Top Menu Bar whenever the standard Dock bar is hidden
     * or collapsed into Floating Orb mode.
     */
    fun shouldShowDockFallbackActions(dockVisible: Boolean, orbMode: Boolean): Boolean =
        !dockVisible || orbMode

    /**
     * Single source of truth for toggling the global Top Menu Bar (applies across all 5 slots).
     * Automatically migrates any persisted TOP-edge Dock back to BOTTOM to avoid top-edge conflicts.
     */
    fun toggleTopBarVisible(ctx: Context, enabled: Boolean): Boolean {
        val migratedTopDock = if (enabled) DockCustomizationStore.migrateOffTopIfNeeded(ctx) else false
        AppPrefs.setTopBarVisible(ctx, enabled)
        if (migratedTopDock) {
            Toast.makeText(
                ctx,
                ctx.packString(R.string.topbar_migrated_top_dock_toast),
                Toast.LENGTH_SHORT,
            ).show()
        }
        return migratedTopDock
    }
}

data class SystemTrayInfo(
    val clockText: String = "",
    val dateText: String = "",
    val batteryPct: Int = -1,
    val charging: Boolean = false,
    val wifiEnabled: Boolean = false,
    val wifiConnected: Boolean = false,
    val ethernetConnected: Boolean = false,
    val wifiSignalLevel: Int = -1,
)

fun querySystemTrayStatus(ctx: Context, clockText: String, dateText: String): SystemTrayInfo {
    var pct = -1
    var charging = false
    try {
        val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (intent != null) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            if (level >= 0) pct = ((level * 100f) / scale).toInt().coerceIn(0, 100)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        }
    } catch (_: Throwable) {
    }

    val wifiRadioEnabled: Boolean? = try {
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        wm?.isWifiEnabled
    } catch (_: Throwable) {
        null
    }

    var hasWifiTransport = false
    var hasEthernetTransport = false
    try {
        val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val capabilities = cm?.allNetworks?.mapNotNull { cm.getNetworkCapabilities(it) }.orEmpty()
        hasWifiTransport = capabilities.any { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) }
        hasEthernetTransport = capabilities.any { it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) }
    } catch (_: Throwable) {
    }

    val net = resolveTrayNetworkState(
        wifiRadioEnabled = wifiRadioEnabled,
        hasWifiTransport = hasWifiTransport,
        hasEthernetTransport = hasEthernetTransport,
    )

    val level = if (net.wifiConnected) runCatching {
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val rssi = wm.connectionInfo.rssi
        if (rssi <= -127 || rssi >= 0) -1 else WifiManager.calculateSignalLevel(rssi, 4)
    }.getOrDefault(-1) else -1
    return SystemTrayInfo(
        clockText = clockText,
        dateText = dateText,
        batteryPct = pct,
        charging = charging,
        wifiEnabled = net.wifiEnabled,
        wifiConnected = net.wifiConnected,
        ethernetConnected = net.ethernetConnected,
        wifiSignalLevel = level,
    )
}

/**
 * Refined 28dp macOS-inspired translucent Workstation Menu Bar at the top edge of the workspace.
 *
 * Uses a leading + elastic center gap + trailing layout so centered camera cutouts and remote-cast
 * receiver grab handles never overlap interactive controls.
 */
@Composable
fun MacDesktopMenuBar(
    focusedWindow: CompositorWindow?,
    focusedWindowTitle: String = "",
    activeSlotLabel: String = "",
    tray: SystemTrayInfo,
    isExternalMonitor: Boolean,
    hostScreenOff: Boolean,
    showHostScreenToggle: Boolean = false,
    isCompactWidth: Boolean,
    showWorkstationMenu: Boolean = false,
    showTilingPopover: Boolean = false,
    showControlCenter: Boolean,
    showDpiPopover: Boolean = false,
    notificationCount: Int = 0,
    showNotificationCenter: Boolean = false,
    doNotDisturb: Boolean = false,
    showPhoneTrackpadButton: Boolean = false,
    phoneTrackpadVisible: Boolean = false,
    showDockFallbackActions: Boolean = false,
    showAppDrawer: Boolean = false,
    showExpose: Boolean = false,
    showSpotlight: Boolean = false,
    onToggleWorkstationMenu: () -> Unit,
    onToggleAppDrawer: () -> Unit = {},
    onToggleExpose: () -> Unit = {},
    onToggleTilingPopover: () -> Unit = {},
    onOpenSlotsTab: () -> Unit = {},
    onToggleSpotlight: (() -> Unit)? = null,
    onTogglePhoneTrackpad: () -> Unit = {},
    onToggleHostScreenPower: (Boolean) -> Unit = {},
    onToggleDpiPopover: () -> Unit = {},
    onToggleNotificationCenter: () -> Unit = {},
    onToggleFullscreen: () -> Unit,
    onToggleControlCenter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val layouts by BarLayoutStore.observe(ctx).collectAsState()
    val appearance by TopBarAppearanceStore.observe(ctx).collectAsState()
    val icons = io.github.lengsukq.opaldesk.bar.workspaceBarIcons(appearance.icons)
    val custom = layouts[BarKind.TOP] ?: BarComponentRegistry.default(BarKind.TOP)
    val density = LocalDensity.current
    val layoutDir = LocalLayoutDirection.current
    val baseSidePad = if (isCompactWidth) 8.dp else 14.dp
    val cutoutLeftPad = if (!isExternalMonitor) {
        with(density) { WindowInsets.displayCutout.getLeft(density, layoutDir).toDp() }
    } else {
        0.dp
    }
    val cutoutRightPad = if (!isExternalMonitor) {
        with(density) { WindowInsets.displayCutout.getRight(density, layoutDir).toDp() }
    } else {
        0.dp
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(CompositorGeometry.TOP_BAR_ENABLED_DP.dp)
                .desktopMenuBarFilm()
                .absolutePadding(
                    left = baseSidePad + cutoutLeftPad,
                    right = baseSidePad + cutoutRightPad,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val recovery = BarComponentRegistry.requiresRecovery(BarKind.TOP, custom)
            Box(Modifier.weight(1f)) {
                CenteredMenuBarLayout(custom, protectedEnd = {
                    if (showDockFallbackActions) MenuBarDockFallbackCluster(icons, isCompactWidth, showAppDrawer, showExpose, onToggleAppDrawer, onToggleExpose)
                    if (showDockFallbackActions || recovery) MenuBarIconButton(BarComponentId.CONTROL, icons, showControlCenter, OpalPalette.AccentBlue, onToggleControlCenter)
                }) { id ->
                    when (id) {
                        "brand" -> Row(
                            modifier = menuBarAction(
                                active = showWorkstationMenu,
                                onClick = onToggleWorkstationMenu,
                            ).padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            OpalBrandIcon(
                                modifier = Modifier.size(17.dp),
                                tint = if (showWorkstationMenu) OpalPalette.AccentBlue else OpalPalette.TextPrimary,
                            )
                            if (appearance.title.isNotBlank()) {
                                OpalText(
                                    text = appearance.title,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (showWorkstationMenu) OpalPalette.AccentBlue else OpalPalette.TextPrimary,
                                    maxLines = 1,
                                )
                            }
                            OpalText(
                                text = "▾",
                                fontSize = 9.5.sp,
                                color = if (showWorkstationMenu) OpalPalette.AccentBlue else OpalPalette.TextSecondary,
                                maxLines = 1,
                            )
                        }
                        "apps" -> if (!showDockFallbackActions) MenuBarIconButton(id, icons, showAppDrawer, OpalPalette.AccentBlue, onToggleAppDrawer)
                        "expose" -> if (!showDockFallbackActions) MenuBarIconButton(id, icons, showExpose, OpalPalette.AccentBlue, onToggleExpose)
                        "title" -> OpalText(
                            focusedWindow?.let { focusedWindowTitle.ifBlank { it.title } } ?: stringResource(if (isExternalMonitor) R.string.taskbar_ext_workstation else R.string.taskbar_workstation),
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        )
                        "slot" -> if (activeSlotLabel.isNotBlank()) {
                            Box(menuBarAction(active = false, filled = true, onClick = onOpenSlotsTab).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                                OpalText(activeSlotLabel, fontSize = 10.5.sp, color = OpalPalette.AccentCyan, maxLines = 1)
                            }
                        }
                        "tile" -> if (focusedWindow != null) MenuBarChip(id, icons, "", showTilingPopover, OpalPalette.AccentBlue, onToggleTilingPopover)
                        "fullscreen" -> if (focusedWindow != null) MenuBarChip(id, icons, "", false, OpalPalette.AccentBlue, onToggleFullscreen)
                        "dpi" -> if (focusedWindow != null) {
                            Box(menuBarAction(active = showDpiPopover, filled = true, onClick = onToggleDpiPopover).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                                OpalText("${focusedWindow.contentDpi}dpi", fontSize = 10.5.sp, color = OpalPalette.TextSecondary, maxLines = 1)
                            }
                        }
                        "search" -> if (onToggleSpotlight != null) MenuBarIconButton(id, icons, showSpotlight, OpalPalette.AccentBlue, onToggleSpotlight)
                        "screen" -> if (showHostScreenToggle || hostScreenOff) MenuBarIconButton(id, icons, hostScreenOff, OpalPalette.AccentEmerald) { onToggleHostScreenPower(hostScreenOff) }
                        "trackpad" -> if (showPhoneTrackpadButton) MenuBarIconButton(id, icons, phoneTrackpadVisible, OpalPalette.AccentBlue, onTogglePhoneTrackpad)
                        "notification" -> {
                            // Notification Bell + Badge / DND indicator
                            Row(
                                modifier = menuBarAction(
                                    active = showNotificationCenter,
                                    onClick = onToggleNotificationCenter,
                                ).menuActionLabel(id).padding(horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                BarNotificationIcon(
                                    style = icons.style(BarKind.TOP, id),
                                    tint = when {
                                        doNotDisturb -> OpalPalette.AccentAmber
                                        showNotificationCenter || notificationCount > 0 -> OpalPalette.AccentBlue
                                        else -> OpalPalette.TextPrimary
                                    },
                                    size = MenuBarIconSize,
                                )
                                if (notificationCount > 0 && !doNotDisturb) {
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(OpalPalette.AccentBlue)
                                            .padding(horizontal = 4.5.dp, vertical = 0.5.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        OpalText(
                                            text = if (notificationCount > 99) "99+" else "$notificationCount",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            maxLines = 1,
                                        )
                                    }
                                } else if (doNotDisturb) {
                                    OpalText(
                                        text = stringResource(R.string.taskbar_dnd_short),
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = OpalPalette.AccentAmber,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        "wifi" -> TrayNetworkGlyph(tray, icons.style(BarKind.TOP, id))
                        "battery" -> TopBarBattery(tray.batteryPct, tray.charging, appearance.battery, icons.style(BarKind.TOP, id))
                        "control" -> if (!showDockFallbackActions && !recovery) MenuBarIconButton(id, icons, showControlCenter, OpalPalette.AccentBlue, onToggleControlCenter)
                        "clock" -> OpalText(listOf(tray.dateText, tray.clockText).filter { it.isNotBlank() }.joinToString("  "), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.6.dp)
                .background(OpalPalette.BorderHairline),
        )
    }
}

@Composable
private fun MenuBarDockFallbackCluster(
    icons: BarIconPreferences,
    isCompactWidth: Boolean,
    showAppDrawer: Boolean,
    showExpose: Boolean,
    onToggleAppDrawer: () -> Unit,
    onToggleExpose: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MenuBarItemGap),
    ) {
        MenuBarChip(
            id = BarComponentId.APPS, icons = icons,
            label = if (isCompactWidth) "" else stringResource(R.string.taskbar_apps),
            active = showAppDrawer,
            accent = OpalPalette.AccentBlue,
            onClick = onToggleAppDrawer,
        )
        MenuBarChip(
            id = BarComponentId.EXPOSE, icons = icons,
            label = if (isCompactWidth) "" else stringResource(R.string.taskbar_recents),
            active = showExpose,
            accent = OpalPalette.AccentBlue,
            onClick = onToggleExpose,
        )
    }
}

@Composable
private fun MenuBarChip(
    id: String,
    icons: BarIconPreferences,
    label: String,
    active: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = menuBarAction(active = active, filled = label.isNotEmpty(), onClick = onClick)
            .menuActionLabel(id)
            .padding(horizontal = if (label.isEmpty()) 6.dp else 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TopActionIcon(
            id, icons.style(BarKind.TOP, id),
            tint = if (active) accent else OpalPalette.TextPrimary,
            size = MenuBarIconSize,
        )
        if (label.isNotEmpty()) {
            OpalText(
                text = label,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (active) accent else OpalPalette.TextPrimary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun MenuBarIconButton(
    id: String,
    icons: BarIconPreferences,
    active: Boolean,
    activeTint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = menuBarAction(active = active, onClick = onClick).menuActionLabel(id),
        contentAlignment = Alignment.Center,
    ) {
        TopActionIcon(
            id, icons.style(BarKind.TOP, id),
            tint = if (active) activeTint else OpalPalette.TextPrimary,
            size = MenuBarIconSize,
        )
    }
}

@Composable
private fun Modifier.menuActionLabel(id: String): Modifier {
    val zh = LocalConfiguration.current.locales[0].language == "zh"
    val label = BarComponentRegistry.items(BarKind.TOP).firstOrNull { it.id == id }?.label(zh) ?: return this
    return semantics { contentDescription = label }
}

/** Shared hit area and transient feedback; plain menu icons stay unfilled at rest. */
@Composable
private fun menuBarAction(
    active: Boolean,
    filled: Boolean = false,
    onClick: () -> Unit,
): Modifier {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val fill = when {
        active -> OpalPalette.ChipActiveFill
        hovered || filled -> OpalPalette.ChipFill
        else -> Color.Transparent
    }
    return Modifier
        .widthIn(min = MenuBarActionWidth)
        .heightIn(min = MenuBarActionHeight)
        .clip(RoundedCornerShape(MenuBarActionRadius))
        .background(fill)
        .clickable(interactionSource = interactions, indication = LocalIndication.current, onClick = onClick)
}
