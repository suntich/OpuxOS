package io.github.lengsukq.opaldesk.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.requestHostPowerFeedback
import io.github.lengsukq.opaldesk.BridgeService
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.MainActivity
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.cast.OpalPeerCastMutex
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.prefs.OpalLocalePolicy
import java.util.concurrent.Executors

/**
 * Shared base class for OpalDesk Android Quick Settings Tiles (`TileService`), handling:
 * - Cold-process daemon Binder refresh on `onStartListening()`
 * - Unified state/subtitle rendering via [QuickEntryPolicy]
 * - API 34+ `startActivityAndCollapse(PendingIntent)` & legacy fallback
 */
abstract class BaseOpalTileService : TileService() {
    companion object {
        private val tileIoExec = Executors.newSingleThreadExecutor { r ->
            Thread(r, "OpalQuickTileIo").apply { isDaemon = true }
        }
        private val mainHandler = Handler(Looper.getMainLooper())

        fun requestAllTilesUpdate(ctx: Context?) {
            val appCtx = ctx?.applicationContext ?: return
            val tileClasses = listOf(
                EnterDexTileService::class.java,
                EnterDesktopModeTileService::class.java,
                EnterStageModeTileService::class.java,
                EnterMultitaskModeTileService::class.java,
                HostScreenOffTileService::class.java,
                WifiShareTileService::class.java,
            )
            for (cls in tileClasses) {
                runCatching {
                    requestListeningState(appCtx, ComponentName(appCtx, cls))
                }
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(OpalLocalePolicy.wrapContext(newBase))
    }

    protected abstract fun computeTileSpec(): QuickEntryPolicy.QuickTileSpec

    protected open fun computeLocalizedSubtitle(spec: QuickEntryPolicy.QuickTileSpec): String = spec.subtitle

    override fun onStartListening() {
        super.onStartListening()
        BridgeClient.bindAppContext(applicationContext)
        renderFromFlows()
        if (BridgeService.sUserStopping) return
        tileIoExec.execute {
            if (BridgeClient.isBinderAliveFast()) {
                BridgeClient.refreshStatus()
                BridgeClient.refreshSceneSnapshot()
                BridgeClient.refreshRemoteStatus()
            } else {
                BridgeClient.connectAndRefreshStatusSync(applicationContext, timeoutMs = 700L)
            }
            mainHandler.post { renderFromFlows() }
        }
    }

    protected fun renderFromFlows() {
        val tile = qsTile ?: return
        val spec = computeTileSpec()
        tile.state = when (spec.state) {
            QuickEntryPolicy.QuickTileVisualState.ACTIVE -> Tile.STATE_ACTIVE
            QuickEntryPolicy.QuickTileVisualState.INACTIVE -> Tile.STATE_INACTIVE
            QuickEntryPolicy.QuickTileVisualState.UNAVAILABLE -> Tile.STATE_UNAVAILABLE
        }
        tile.subtitle = if (spec == QuickEntryPolicy.reactivateTile) getString(R.string.engine_upgrade_reactivate)
            else computeLocalizedSubtitle(spec)
        runCatching { tile.updateTile() }
    }

    protected fun runOnIo(block: () -> Unit) {
        tileIoExec.execute(block)
    }

    protected fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    protected fun showToast(message: String) {
        runOnMain {
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    protected fun launchAndCollapse(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                (intent.action ?: intent.component?.className ?: "opal_tile").hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    final override fun onClick() {
        super.onClick()
        BridgeService.sUserStopping = false
        BridgeClient.bindAppContext(applicationContext)
        if (BridgeClient.statusFlow.value.restartRequired) {
            openActivationConsole()
            return
        }
        performTileAction()
    }

    protected abstract fun performTileAction()

    protected fun openActivationConsole() {
        launchAndCollapse(
            MainActivity.createLaunchIntent(
                ctx = this,
                bypassAutoEnterDex = true,
                openActivation = true,
            ),
        )
    }
}

/** Shared launch path for the saved default tile and the three explicit mode tiles. */
abstract class WorkspaceEntryTileService : BaseOpalTileService() {
    protected abstract val entry: QuickEntryPolicy.WorkspaceEntry

    override fun computeTileSpec(): QuickEntryPolicy.QuickTileSpec =
        QuickEntryPolicy.resolveEnterDexTileState(
            status = BridgeClient.statusFlow.value,
            scene = BridgeClient.sceneFlow.value,
            remote = BridgeClient.remoteStatusFlow.value,
            physicalExternalActive = !DesktopSessionCoordinator.canEnterLocal(),
        )

    override fun computeLocalizedSubtitle(spec: QuickEntryPolicy.QuickTileSpec): String {
        val status = BridgeClient.statusFlow.value
        val scene = BridgeClient.sceneFlow.value
        val remote = BridgeClient.remoteStatusFlow.value
        return when {
            !status.connected -> getString(R.string.tile_enter_dex_sub_inactive)
            !DesktopSessionCoordinator.canEnterLocal(remote) -> getString(R.string.tile_enter_dex_sub_locked)
            scene.windows.isNotEmpty() -> getString(R.string.tile_enter_dex_sub_windows, scene.windows.size)
            else -> getString(R.string.tile_enter_dex_sub_ready)
        }
    }

    override fun performTileAction() {
        BridgeService.ensureStarted(applicationContext)

        val status = BridgeClient.statusFlow.value
        val remote = BridgeClient.remoteStatusFlow.value
        if (BridgeClient.isBinderAliveFast() && status.connected) {
            if (!DesktopSessionCoordinator.canEnterLocal(remote)) {
                showToast(getString(R.string.toast_cast_locks_local_desktop))
                launchAndCollapse(
                    MainActivity.createLaunchIntent(
                        ctx = this,
                        bypassAutoEnterDex = true,
                    ),
                )
            } else {
                OpalLogStore.i("Tile", "Workspace entry ${entry.name} -> launching DesktopActivity")
                launchAndCollapse(QuickActionActivity.createDesktopIntent(this, entry))
            }
            return
        }

        OpalLogStore.i("Tile", "Workspace entry ${entry.name} -> routing via QuickActionActivity")
        launchAndCollapse(QuickActionActivity.createIntent(this, entry.action))
    }
}

class EnterDexTileService : WorkspaceEntryTileService() {
    override val entry = QuickEntryPolicy.WorkspaceEntry.DEFAULT
}

class EnterDesktopModeTileService : WorkspaceEntryTileService() {
    override val entry = QuickEntryPolicy.WorkspaceEntry.DESKTOP
}

class EnterStageModeTileService : WorkspaceEntryTileService() {
    override val entry = QuickEntryPolicy.WorkspaceEntry.STAGE
}

class EnterMultitaskModeTileService : WorkspaceEntryTileService() {
    override val entry = QuickEntryPolicy.WorkspaceEntry.MULTITASK
}

/** Quick Settings Tile: Toggle physical Display 0 screen power off/on while casting or running DeX. */
class HostScreenOffTileService : BaseOpalTileService() {
    override fun computeTileSpec(): QuickEntryPolicy.QuickTileSpec =
        QuickEntryPolicy.resolveHostScreenTileState(BridgeClient.statusFlow.value)

    override fun computeLocalizedSubtitle(spec: QuickEntryPolicy.QuickTileSpec): String {
        val status = BridgeClient.statusFlow.value
        return when {
            !status.connected -> getString(R.string.tile_engine_inactive_sub)
            status.hostScreenOff -> getString(io.github.lengsukq.opaldesk.hostScreenStateLabel(status))
            else -> getString(R.string.tile_host_screen_on_sub)
        }
    }

    override fun performTileAction() {
        val curStatus = BridgeClient.statusFlow.value
        if (!curStatus.connected || !BridgeClient.isBinderAliveFast()) {
            showToast(getString(R.string.toast_activate_engine_first))
            openActivationConsole()
            return
        }
        val nextScreenOn = curStatus.hostScreenOff
        OpalLogStore.i("Tile", "HostScreenOffTileService -> setHostScreenPower(on=$nextScreenOn)")
        BridgeClient.requestHostPowerFeedback(nextScreenOn) { message ->
            renderFromFlows()
            requestAllTilesUpdate(applicationContext)
            showToast(getString(message))
        }
    }
}

/** Quick Settings Tile: Toggle the current LAN TLS listener without replacing its port. */
class WifiShareTileService : BaseOpalTileService() {
    override fun computeTileSpec(): QuickEntryPolicy.QuickTileSpec =
        QuickEntryPolicy.resolveWifiShareTileState(
            status = BridgeClient.statusFlow.value,
            remote = BridgeClient.remoteStatusFlow.value,
            isReceivingPeerCast = OpalPeerCastMutex.roleFlow.value.isReceiving,
        )

    override fun computeLocalizedSubtitle(spec: QuickEntryPolicy.QuickTileSpec): String {
        val status = BridgeClient.statusFlow.value
        val remote = BridgeClient.remoteStatusFlow.value
        val receiving = OpalPeerCastMutex.roleFlow.value.isReceiving
        return when {
            !status.connected -> getString(R.string.tile_engine_inactive_sub)
            receiving -> getString(R.string.tile_wifi_receiving_sub)
            !remote.wifiEnabled -> getString(R.string.common_disabled)
            else -> remote.lanEndpoint.ifEmpty { getString(R.string.common_enabled) }
        }
    }

    override fun performTileAction() {
        val curStatus = BridgeClient.statusFlow.value
        if (!curStatus.connected || !BridgeClient.isBinderAliveFast()) {
            showToast(getString(R.string.toast_activate_engine_first))
            openActivationConsole()
            return
        }

        val toggleAction = Runnable {
            if (BridgeClient.statusFlow.value.restartRequired) {
                openActivationConsole()
                return@Runnable
            }
            val role = OpalPeerCastMutex.roleFlow.value
            val enable = !BridgeClient.remoteStatusFlow.value.wifiEnabled
            if (enable) {
                val check = OpalPeerCastMutex.validateEnableSending(role.isReceiving, role.peerName)
                if (!check.allowed) {
                    showToast(check.reason)
                    renderFromFlows()
                    return@Runnable
                }
            }
            OpalLogStore.i("Tile", "WifiShareTileService -> setWifiStreamEnabled($enable)")
            BridgeClient.setWifiStreamEnabledAsync(enable) {
                val latest = BridgeClient.remoteStatusFlow.value
                renderFromFlows()
                requestAllTilesUpdate(applicationContext)
                val msg = if (latest.wifiEnabled) {
                    if (latest.lanEndpoint.isNotEmpty()) {
                        getString(R.string.tile_wifi_on_addr_toast, latest.lanEndpoint)
                    } else {
                        getString(R.string.tile_wifi_on_toast)
                    }
                } else {
                    getString(R.string.tile_wifi_off_toast)
                }
                showToast(msg)
            }
        }

        if (isLocked) {
            unlockAndRun(toggleAction)
        } else {
            toggleAction.run()
        }
    }
}
