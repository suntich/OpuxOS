package io.github.lengsukq.opaldesk

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Display
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import io.github.lengsukq.opaldesk.cast.OpalPeerCastMutex
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.external.MouseCrossingController
import io.github.lengsukq.opaldesk.prefs.OpalLocalePolicy
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.ui.ConsoleSectionKeys
import io.github.lengsukq.opaldesk.ui.OpalTheme
import io.github.lengsukq.opaldesk.ui.SystemHomeScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Android home task stays behind the workspace. It must remain usable without a daemon,
 * including after a failed launch, an explicit desktop exit, or a discarded process.
 */
class SystemHomeActivity : ComponentActivity() {
    private var pendingHome = false
    private var probe: Job? = null
    private var notice by mutableIntStateOf(0)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(OpalLocalePolicy.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        pendingHome = savedInstanceState == null
        onBackPressedDispatcher.addCallback(this) {
            if (!SystemHome.isDefault(this@SystemHomeActivity)) finish()
        }
        setContent {
            OpalTheme {
                SystemHomeScreen(
                    notice = notice,
                    onEnter = { enter(automatic = false) },
                    onConsole = { openConsole() },
                    onConfigure = { openConsole(configure = true) },
                    onChangeHome = { cancelHandoff(); SystemHome.openChooser(this) },
                    onOpenApp = ::openApp,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingHome = true
    }

    override fun onResume() {
        super.onResume()
        // A normal resume (including returning from Settings or exiting DeX) is not a HOME press.
        val freshHome = pendingHome
        pendingHome = false
        if (freshHome) enter(automatic = true)
    }

    override fun onPause() {
        cancelHandoff()
        MouseCrossingController.cancelDwell()
        super.onPause()
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        MouseCrossingController.observe(window, event)
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        MouseCrossingController.cancelDwell()
        return super.dispatchTouchEvent(event)
    }

    private fun cancelHandoff() {
        probe?.cancel()
        probe = null
        notice = 0
    }

    private fun enter(automatic: Boolean) {
        if (probe?.isActive == true) return
        val choice = SystemHome.choice(this)
        if (automatic && !SystemHomePolicy.shouldAutoEnter(
                isHomeIntent = intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME),
                isRestore = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0,
                isDefaultHome = SystemHome.isDefault(this), onDeviceScreen = onDeviceScreen(), choice = choice,
            )) return
        if (!onDeviceScreen()) { notice = R.string.system_home_busy; return }
        val before = DesktopSessionCoordinator.exitSession()
        if (before.canReturnToLocal || transitionPending(before) || !DesktopSessionCoordinator.canEnterLocal() ||
            BridgeService.sUserStopping) {
            handoff(automatic, choice, before)
            return
        }
        notice = R.string.system_home_checking
        probe = lifecycleScope.launch {
            try {
                val verified = withContext(Dispatchers.IO) {
                    val ctx = applicationContext
                    ProfileConfigStore.hydrate(ctx)
                    // Reconnect to an existing engine only. Never bootstrap Shizuku or root from HOME.
                    val status = BridgeClient.connectAndRefreshStatusSync(ctx)
                    if (!status.engineReady) return@withContext null
                    val owner = BridgeClient.currentBinderFast() ?: return@withContext null
                    if (BridgeClient.readFreshRemoteStatusOrNull() == null) return@withContext null
                    BridgeClient.refreshPendingPairing()
                    owner
                }
                val session = DesktopSessionCoordinator.exitSession()
                if (isFinishing || isDestroyed || !onDeviceScreen() ||
                    (automatic && (!SystemHome.isDefault(this@SystemHomeActivity) ||
                        SystemHome.choice(this@SystemHomeActivity) != choice))) {
                    notice = 0
                } else if ((verified != null && verified !== session.daemon) || before.epoch != session.epoch) {
                    notice = R.string.system_home_busy
                } else {
                    handoff(automatic, choice, session, verified != null)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: RuntimeException) {
                failed(error)
            }
        }
    }

    private fun onDeviceScreen() = display?.displayId == Display.DEFAULT_DISPLAY

    private fun transitionPending(session: DesktopExitSession) = session.pendingPhysical || session.pendingStarts.isNotEmpty() ||
        BridgeClient.pendingPairingFlow.value != null || OpalPeerCastMutex.isReceivingActive

    private fun handoff(automatic: Boolean, choice: SystemHomeChoice, session: DesktopExitSession, verified: Boolean = true) {
        val action = SystemHomePolicy.decide(
            canEnterLocal = DesktopSessionCoordinator.canEnterLocal(),
            transitionPending = transitionPending(session), userStopping = BridgeService.sUserStopping,
            engineReady = verified && session.daemon != null && BridgeClient.statusFlow.value.engineReady,
            phase = session.phase, canResume = session.canReturnToLocal,
            automatic = automatic, sinceNewLaunchMs = SystemHome.sinceAutomaticStart(this),
        )
        try {
            when (action) {
                SystemHomeAction.SHOW_APPS -> notice = 0
                SystemHomeAction.BUSY -> notice = R.string.system_home_busy
                SystemHomeAction.ACTIVATE -> if (automatic) notice = R.string.system_home_inactive else openConsole(activate = true)
                SystemHomeAction.RESUME -> if (!DesktopSessionCoordinator.returnToLocalDesktop(this, session)) {
                    notice = R.string.system_home_busy
                }
                SystemHomeAction.START -> {
                    val launch = Intent(this, DesktopActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    if (choice.automatic) choice.overrideMode?.let { launch.putExtra(DesktopActivity.EXTRA_WORKSPACE_MODE, it.name) }
                    if (!DesktopSessionCoordinator.startLocalActivity(this, launch)) notice = R.string.system_home_busy
                    else if (automatic) SystemHome.recordAutomaticStart(this)
                }
            }
        } catch (error: RuntimeException) {
            failed(error)
        }
    }

    private fun failed(error: RuntimeException) {
        OpalLogStore.w("SystemHome", "Could not open local desktop", error)
        notice = R.string.system_home_error
    }

    private fun openConsole(activate: Boolean = false, configure: Boolean = false) {
        cancelHandoff()
        try {
            startActivity(MainActivity.createLaunchIntent(this, bypassAutoEnterDex = true,
                openActivation = activate, focusTab = if (configure) 2 else 0,
                focusSectionKey = if (configure) ConsoleSectionKeys.SYSTEM_HOME else null))
        } catch (error: RuntimeException) {
            failed(error)
        }
    }

    private fun openApp(component: ComponentName) {
        cancelHandoff()
        try {
            startActivity(Intent.makeMainActivity(component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        } catch (error: RuntimeException) {
            OpalLogStore.w("SystemHome", "Could not open launcher activity", error)
            Toast.makeText(this, R.string.system_home_app_error, Toast.LENGTH_SHORT).show()
        }
    }
}
