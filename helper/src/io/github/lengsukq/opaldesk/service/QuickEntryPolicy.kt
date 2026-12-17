package io.github.lengsukq.opaldesk.service

import io.github.lengsukq.opaldesk.DesktopSessionPolicy

import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.DaemonStatus
import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus

/**
 * Pure JVM-testable policy rules for cold-launch auto-entering DeX mode and
 * resolving Android Quick Settings Tile states/subtitles without Android framework dependencies.
 */
object QuickEntryPolicy {
    const val EXISTING_DAEMON_WAIT_BUDGET_MS = 1500L
    const val SILENT_BOOTSTRAP_WAIT_BUDGET_MS = 5000L

    /** These actions are shared by the launcher and Quick Settings; no mode extra means slot default. */
    enum class WorkspaceEntry(val action: String, val mode: String? = null, val forceLandscape: Boolean = false) {
        DEFAULT("io.github.lengsukq.opaldesk.action.ENTER_DEX"),
        LANDSCAPE("io.github.lengsukq.opaldesk.action.ENTER_LANDSCAPE_DEX", forceLandscape = true),
        DESKTOP("io.github.lengsukq.opaldesk.action.ENTER_DESKTOP_MODE", "DESKTOP"),
        STAGE("io.github.lengsukq.opaldesk.action.ENTER_STAGE_MODE", "STAGE"),
        MULTITASK("io.github.lengsukq.opaldesk.action.ENTER_MULTITASK_MODE", "MULTITASK");

        companion object {
            fun fromAction(action: String?): WorkspaceEntry = entries.firstOrNull { it.action == action } ?: DEFAULT
        }
    }

    data class AutoEnterDexInput(
        val autoEnterEnabled: Boolean,
        val isColdLaunch: Boolean,
        val launchedFromDesktop: Boolean,
        val bypassAutoEnter: Boolean,
        val userManuallyCancelled: Boolean,
        val userStopping: Boolean,
        val engineConnected: Boolean,
        val remoteCastConnected: Boolean,
        val physicalExternalActive: Boolean,
        val hasPendingPairing: Boolean,
    )

    enum class AutoEnterDecision {
        ENTER_DEX,
        WAIT_FOR_ENGINE,
        STAY_ON_CONSOLE,
    }

    enum class QuickTileVisualState {
        ACTIVE,
        INACTIVE,
        UNAVAILABLE,
    }

    data class QuickTileSpec(
        val state: QuickTileVisualState,
        val subtitle: String,
    )

    internal val reactivateTile = QuickTileSpec(QuickTileVisualState.INACTIVE, "重新激活引擎")

    fun evaluateAutoEnterDex(input: AutoEnterDexInput): AutoEnterDecision {
        if (!input.autoEnterEnabled ||
            !input.isColdLaunch ||
            input.launchedFromDesktop ||
            input.bypassAutoEnter ||
            input.userManuallyCancelled ||
            input.userStopping ||
            !DesktopSessionPolicy.canEnterLocal(DesktopSessionPolicy.resolve(
                remoteConnected = input.remoteCastConnected, remoteDesktop = true,
                moonlightActive = false, physicalActive = input.physicalExternalActive, wireless = false,
            )) ||
            input.hasPendingPairing
        ) {
            return AutoEnterDecision.STAY_ON_CONSOLE
        }
        return if (input.engineConnected) {
            AutoEnterDecision.ENTER_DEX
        } else {
            AutoEnterDecision.WAIT_FOR_ENGINE
        }
    }

    fun computeStartupWaitBudgetMs(
        autoShizukuCandidate: Boolean,
        autoRootCandidate: Boolean,
    ): Long = if (autoShizukuCandidate || autoRootCandidate) {
        SILENT_BOOTSTRAP_WAIT_BUDGET_MS
    } else {
        EXISTING_DAEMON_WAIT_BUDGET_MS
    }

    fun resolveEnterDexTileState(
        status: DaemonStatus,
        scene: CompositorScene,
        remote: RemoteStreamStatus,
        physicalExternalActive: Boolean = false,
    ): QuickTileSpec {
        if (status.restartRequired) return reactivateTile
        if (!status.connected) {
            return QuickTileSpec(QuickTileVisualState.INACTIVE, "未激活 · 点按激活")
        }
        if (!DesktopSessionPolicy.canEnterLocal(DesktopSessionPolicy.resolve(
                remote.connected, remote.hasActiveDesktopCast, remote.moonlightActive,
                physicalExternalActive, wireless = false,
            ))) {
            return QuickTileSpec(QuickTileVisualState.UNAVAILABLE, "投屏锁定中")
        }
        val winCount = scene.windows.size
        val subtitle = if (winCount > 0) "$winCount 个窗口" else "引擎已就绪"
        return QuickTileSpec(QuickTileVisualState.ACTIVE, subtitle)
    }

    fun resolveHostScreenTileState(status: DaemonStatus): QuickTileSpec {
        if (status.restartRequired) return reactivateTile
        if (!status.connected) {
            return QuickTileSpec(QuickTileVisualState.INACTIVE, "引擎未激活")
        }
        return if (status.hostScreenOff) {
            QuickTileSpec(QuickTileVisualState.ACTIVE, when {
                status.hostBlackoutMode.isOverlay -> "伪息屏中"
                status.hostBlackoutMode == io.github.lengsukq.opaldesk.protocol.HostBlackoutMode.PHYSICAL_REQUESTED -> "已请求物理息屏"
                else -> "状态待确认"
            })
        } else {
            QuickTileSpec(QuickTileVisualState.INACTIVE, "亮屏运行中")
        }
    }

    fun resolveWifiShareTileState(
        status: DaemonStatus,
        remote: RemoteStreamStatus,
        isReceivingPeerCast: Boolean,
    ): QuickTileSpec {
        if (status.restartRequired) return reactivateTile
        if (!status.connected) {
            return QuickTileSpec(QuickTileVisualState.INACTIVE, "引擎未激活")
        }
        if (isReceivingPeerCast) {
            return QuickTileSpec(QuickTileVisualState.UNAVAILABLE, "接收投屏中")
        }
        if (!remote.wifiEnabled) {
            return QuickTileSpec(QuickTileVisualState.INACTIVE, "未开启")
        }
        val subtitle = remote.lanEndpoint.ifEmpty { "服务运行中" }
        return QuickTileSpec(QuickTileVisualState.ACTIVE, subtitle)
    }
}
