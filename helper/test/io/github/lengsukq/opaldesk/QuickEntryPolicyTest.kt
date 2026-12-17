package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.DaemonStatus
import io.github.lengsukq.opaldesk.protocol.DaemonVersionState
import io.github.lengsukq.opaldesk.protocol.HostBlackoutMode
import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus
import io.github.lengsukq.opaldesk.protocol.WindowRect
import io.github.lengsukq.opaldesk.service.QuickEntryPolicy
import io.github.lengsukq.opaldesk.service.QuickEntryPolicy.AutoEnterDecision
import io.github.lengsukq.opaldesk.service.QuickEntryPolicy.AutoEnterDexInput
import io.github.lengsukq.opaldesk.service.QuickEntryPolicy.QuickTileVisualState
import io.github.lengsukq.opaldesk.service.QuickEntryPolicy.WorkspaceEntry
import io.github.lengsukq.opaldesk.ui.engineStatusLabel
import org.junit.Assert.assertEquals
import org.junit.Test

class QuickEntryPolicyTest {
    @Test
    fun connectedOldEngineDoesNotPromiseReadyOrSendUsersToCastLock() {
        val old = DaemonStatus(connected = true, rootEnhanced = true, hostScreenOff = true,
            versionState = DaemonVersionState.RESTART_REQUIRED)
        val active = RemoteStreamStatus(connected = true, wifiEnabled = true)
        assertEquals(false, old.engineReady)
        assertEquals(R.string.engine_upgrade_title, engineStatusLabel(old))
        val expected = QuickEntryPolicy.QuickTileSpec(QuickTileVisualState.INACTIVE, "重新激活引擎")
        assertEquals(expected, QuickEntryPolicy.resolveEnterDexTileState(old, CompositorScene(), active))
        assertEquals(expected, QuickEntryPolicy.resolveHostScreenTileState(old))
        assertEquals(expected, QuickEntryPolicy.resolveWifiShareTileState(old, active, isReceivingPeerCast = true))
    }

    @Test
    fun activationStateTracksRealReconnectionWithoutChangingUnknownHashPolicy() {
        val healthy = DaemonStatus(connected = true, versionState = DaemonVersionState.MATCH)
        assertEquals(true, healthy.engineReady)
        assertEquals(true, healthy.copy(versionState = DaemonVersionState.UNKNOWN).engineReady)
        assertEquals(R.string.nav_status_ready, engineStatusLabel(healthy))
        assertEquals(R.string.nav_status_root, engineStatusLabel(healthy.copy(rootEnhanced = true)))
        assertEquals(R.string.common_not_activated, engineStatusLabel(healthy.copy(connected = false)))
        assertEquals(false, healthy.copy(connected = false).engineReady)
    }

    @Test
    fun automaticBootstrapYieldsWhenBinderReturnsDuringStagingButExplicitReactivationIsAllowed() {
        fun skip(connected: Boolean = false, binder: Boolean = false, stop: Boolean = false) =
            shouldSkipEngineReplacement(true, connected, binder, stop)
        assertEquals(false, skip()) // No daemon: normal automatic recovery.
        assertEquals(true, skip(binder = true)) // Binder arrived before its status refresh.
        assertEquals(true, skip(connected = true, binder = true))
        assertEquals(true, skip(stop = true))
        assertEquals(false, shouldSkipEngineReplacement(false, connected = true, binderAlive = true, userStopping = false))
    }

    @Test
    fun hostPowerMessagesDistinguishRequestsOverlaysAndUnconfirmedResults() {
        val legacy = DaemonStatus(connected = true, hostScreenOff = true)
        val physical = legacy.copy(hostBlackoutMode = HostBlackoutMode.fromWire("physical_requested"))
        val overlay = legacy.copy(hostBlackoutMode = HostBlackoutMode.fromWire("overlay_preferred"))
        assertEquals(HostBlackoutMode.UNKNOWN, HostBlackoutMode.fromWire(null))
        assertEquals(HostBlackoutMode.UNKNOWN, HostBlackoutMode.fromWire("future"))
        assertEquals(R.string.toast_host_screen_off_hint, hostPowerMessage(false, true, physical))
        assertEquals(R.string.toast_host_screen_overlay, hostPowerMessage(false, true, overlay, true))
        assertEquals(R.string.toast_host_screen_unconfirmed, hostPowerMessage(false, true, legacy))
        assertEquals(R.string.toast_host_screen_unconfirmed, hostPowerMessage(false, true, null))
        assertEquals(R.string.toast_host_screen_unconfirmed, hostPowerMessage(false, null, physical))
        assertEquals(R.string.toast_host_screen_unconfirmed, hostPowerMessage(true, true, physical))
        assertEquals(R.string.toast_host_screen_unsupported, hostPowerMessage(false, false, physical))
        assertEquals(R.string.toast_host_screen_overlay_failed, hostPowerMessage(false, false, overlay, true))
        assertEquals(R.string.toast_host_screen_wake_failed, hostPowerMessage(true, false, physical))
        assertEquals(R.string.toast_host_screen_on, hostPowerMessage(true, true, legacy.copy(hostScreenOff = false)))
        assertEquals("已请求物理息屏", QuickEntryPolicy.resolveHostScreenTileState(physical).subtitle)
        assertEquals("伪息屏中", QuickEntryPolicy.resolveHostScreenTileState(overlay).subtitle)
    }

    @Test
    fun explicitWorkspaceActionsRoundTripAndKeepDistinctIdentities() {
        val explicitlyEntered = listOf(WorkspaceEntry.DESKTOP, WorkspaceEntry.STAGE, WorkspaceEntry.MULTITASK)
        assertEquals(listOf("DESKTOP", "STAGE", "MULTITASK"), explicitlyEntered.map { it.mode })
        assertEquals(WorkspaceEntry.entries.size, WorkspaceEntry.entries.map { it.action }.distinct().size)
        assertEquals(WorkspaceEntry.entries.size, WorkspaceEntry.entries.map { it.action.hashCode() }.distinct().size)
        WorkspaceEntry.entries.forEach { assertEquals(it, WorkspaceEntry.fromAction(it.action)) }
        assertEquals(listOf(false, false, false), explicitlyEntered.map { it.forceLandscape })
    }

    @Test
    fun legacyDefaultAndLandscapeActionsInheritTheSlotMode() {
        val default = WorkspaceEntry.fromAction("io.github.lengsukq.opaldesk.action.ENTER_DEX")
        val landscape = WorkspaceEntry.fromAction("io.github.lengsukq.opaldesk.action.ENTER_LANDSCAPE_DEX")
        assertEquals(null, default.mode)
        assertEquals(null, landscape.mode)
        assertEquals(false, default.forceLandscape)
        assertEquals(true, landscape.forceLandscape)
        assertEquals(default, WorkspaceEntry.fromAction(null))
        assertEquals(default, WorkspaceEntry.fromAction("unknown"))
    }

    private fun baseAutoEnterInput() = AutoEnterDexInput(
        autoEnterEnabled = true,
        isColdLaunch = true,
        launchedFromDesktop = false,
        bypassAutoEnter = false,
        userManuallyCancelled = false,
        userStopping = false,
        engineConnected = true,
        remoteCastConnected = false,
        physicalExternalActive = false,
        hasPendingPairing = false,
    )

    @Test
    fun evaluateAutoEnterDexEntersOnlyOnCleanColdLaunchWithActiveEngine() {
        assertEquals(
            AutoEnterDecision.ENTER_DEX,
            QuickEntryPolicy.evaluateAutoEnterDex(baseAutoEnterInput()),
        )
        assertEquals(
            AutoEnterDecision.WAIT_FOR_ENGINE,
            QuickEntryPolicy.evaluateAutoEnterDex(baseAutoEnterInput().copy(engineConnected = false)),
        )
    }

    @Test
    fun evaluateAutoEnterDexStaysOnConsoleWhenDisabledOrReturnedFromDexOrBusy() {
        val base = baseAutoEnterInput()
        assertEquals(AutoEnterDecision.STAY_ON_CONSOLE, QuickEntryPolicy.evaluateAutoEnterDex(base.copy(autoEnterEnabled = false)))
        assertEquals(AutoEnterDecision.STAY_ON_CONSOLE, QuickEntryPolicy.evaluateAutoEnterDex(base.copy(isColdLaunch = false)))
        assertEquals(AutoEnterDecision.STAY_ON_CONSOLE, QuickEntryPolicy.evaluateAutoEnterDex(base.copy(launchedFromDesktop = true)))
        assertEquals(AutoEnterDecision.STAY_ON_CONSOLE, QuickEntryPolicy.evaluateAutoEnterDex(base.copy(bypassAutoEnter = true)))
        assertEquals(AutoEnterDecision.STAY_ON_CONSOLE, QuickEntryPolicy.evaluateAutoEnterDex(base.copy(userManuallyCancelled = true)))
        assertEquals(AutoEnterDecision.STAY_ON_CONSOLE, QuickEntryPolicy.evaluateAutoEnterDex(base.copy(userStopping = true)))
        assertEquals(AutoEnterDecision.STAY_ON_CONSOLE, QuickEntryPolicy.evaluateAutoEnterDex(base.copy(remoteCastConnected = true)))
        assertEquals(AutoEnterDecision.STAY_ON_CONSOLE, QuickEntryPolicy.evaluateAutoEnterDex(base.copy(physicalExternalActive = true)))
        assertEquals(AutoEnterDecision.STAY_ON_CONSOLE, QuickEntryPolicy.evaluateAutoEnterDex(base.copy(hasPendingPairing = true)))
    }

    @Test
    fun startupWaitBudgetExpandsWhenSilentBootstrapIsPossible() {
        assertEquals(
            QuickEntryPolicy.EXISTING_DAEMON_WAIT_BUDGET_MS,
            QuickEntryPolicy.computeStartupWaitBudgetMs(autoShizukuCandidate = false, autoRootCandidate = false),
        )
        assertEquals(
            QuickEntryPolicy.SILENT_BOOTSTRAP_WAIT_BUDGET_MS,
            QuickEntryPolicy.computeStartupWaitBudgetMs(autoShizukuCandidate = true, autoRootCandidate = false),
        )
        assertEquals(
            QuickEntryPolicy.SILENT_BOOTSTRAP_WAIT_BUDGET_MS,
            QuickEntryPolicy.computeStartupWaitBudgetMs(autoShizukuCandidate = false, autoRootCandidate = true),
        )
    }

    @Test
    fun enterDexTileStateReflectsConnectionRemoteLockAndWindowCount() {
        val emptyScene = CompositorScene()
        assertEquals(
            QuickEntryPolicy.QuickTileSpec(QuickTileVisualState.INACTIVE, "未激活 · 点按激活"),
            QuickEntryPolicy.resolveEnterDexTileState(DaemonStatus(connected = false), emptyScene, RemoteStreamStatus()),
        )
        assertEquals(
            QuickEntryPolicy.QuickTileSpec(QuickTileVisualState.UNAVAILABLE, "投屏锁定中"),
            QuickEntryPolicy.resolveEnterDexTileState(
                DaemonStatus(connected = true),
                emptyScene,
                RemoteStreamStatus(connected = true),
            ),
        )
        assertEquals(
            QuickEntryPolicy.QuickTileSpec(QuickTileVisualState.ACTIVE, "引擎已就绪"),
            QuickEntryPolicy.resolveEnterDexTileState(DaemonStatus(connected = true), emptyScene, RemoteStreamStatus()),
        )
        val oneWinScene = CompositorScene(
            windows = listOf(
                CompositorWindow(
                    windowId = 1,
                    pkg = "com.example.app",
                    activityClass = "",
                    title = "App",
                    state = "LIVE",
                    presentation = "FLOATING",
                    frame = WindowRect(0, 0, 800, 600),
                    contentWidth = 800,
                    contentHeight = 560,
                    contentDpi = 200,
                    displayId = 2,
                    taskId = 10,
                    zOrder = 1,
                    focused = true,
                    snapshotVersion = 0L,
                    hasSnapshot = false,
                ),
            ),
        )
        assertEquals(
            QuickEntryPolicy.QuickTileSpec(QuickTileVisualState.ACTIVE, "1 个窗口"),
            QuickEntryPolicy.resolveEnterDexTileState(DaemonStatus(connected = true), oneWinScene, RemoteStreamStatus()),
        )
    }

    @Test
    fun hostScreenAndWifiShareTileStatesFollowDaemonAndPeerStatus() {
        assertEquals(
            QuickEntryPolicy.QuickTileSpec(QuickTileVisualState.INACTIVE, "引擎未激活"),
            QuickEntryPolicy.resolveHostScreenTileState(DaemonStatus(connected = false)),
        )
        assertEquals(
            QuickEntryPolicy.QuickTileSpec(QuickTileVisualState.INACTIVE, "亮屏运行中"),
            QuickEntryPolicy.resolveHostScreenTileState(DaemonStatus(connected = true, hostScreenOff = false)),
        )
        assertEquals(
            QuickEntryPolicy.QuickTileSpec(QuickTileVisualState.ACTIVE, "状态待确认"),
            QuickEntryPolicy.resolveHostScreenTileState(DaemonStatus(connected = true, hostScreenOff = true)),
        )

        assertEquals(
            QuickEntryPolicy.QuickTileSpec(QuickTileVisualState.INACTIVE, "引擎未激活"),
            QuickEntryPolicy.resolveWifiShareTileState(DaemonStatus(connected = false), RemoteStreamStatus(), false),
        )
        assertEquals(
            QuickEntryPolicy.QuickTileSpec(QuickTileVisualState.UNAVAILABLE, "接收投屏中"),
            QuickEntryPolicy.resolveWifiShareTileState(DaemonStatus(connected = true), RemoteStreamStatus(), true),
        )
        assertEquals(
            QuickEntryPolicy.QuickTileSpec(QuickTileVisualState.INACTIVE, "未开启"),
            QuickEntryPolicy.resolveWifiShareTileState(
                DaemonStatus(connected = true),
                RemoteStreamStatus(wifiEnabled = false),
                false,
            ),
        )
        assertEquals(
            QuickEntryPolicy.QuickTileSpec(QuickTileVisualState.ACTIVE, "192.168.1.25:19878"),
            QuickEntryPolicy.resolveWifiShareTileState(
                DaemonStatus(connected = true),
                RemoteStreamStatus(wifiEnabled = true, lanIp = "192.168.1.25", wifiPort = 19878),
                false,
            ),
        )
    }
}
