package io.github.lengsukq.opaldesk

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.widget.Toast
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore

/** Device-only. Neither the system role nor the automatic handoff belongs in a portable profile. */
internal object SystemHome {
    private const val PREFS = "system_home_device"
    private const val AUTOMATIC = "automatic"
    private const val OVERRIDE = "mode"
    private const val LAST_START = "last_automatic_start"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun choice(ctx: Context) = prefs(ctx).run {
        SystemHomeChoice.parse(getBoolean(AUTOMATIC, false), getString(OVERRIDE, null))
    }

    fun save(ctx: Context, choice: SystemHomeChoice) {
        prefs(ctx).edit().putBoolean(AUTOMATIC, choice.automatic)
            .putString(OVERRIDE, choice.overrideMode?.name).apply()
    }

    fun recordAutomaticStart(ctx: Context) {
        prefs(ctx).edit().putLong(LAST_START, System.currentTimeMillis()).apply()
    }

    fun sinceAutomaticStart(ctx: Context) = System.currentTimeMillis() - prefs(ctx).getLong(LAST_START, 0L)

    private fun manager(ctx: Context) =
        ctx.getSystemService(RoleManager::class.java)?.takeIf { it.isRoleAvailable(RoleManager.ROLE_HOME) }

    fun isDefault(ctx: Context): Boolean {
        try {
            manager(ctx)?.let { return it.isRoleHeld(RoleManager.ROLE_HOME) }
        } catch (error: RuntimeException) {
            OpalLogStore.w("SystemHome", "Android HOME role unavailable", error)
        }
        return try {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            ctx.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName == ctx.packageName
        } catch (error: RuntimeException) {
            OpalLogStore.w("SystemHome", "Could not resolve default HOME", error)
            false
        }
    }

    /** Only a tap can open the platform prompt. Cancellation is final, never a reason to retry. */
    fun requestDefault(ctx: Context, launch: (Intent) -> Unit) {
        try {
            val roles = manager(ctx)
            if (roles != null && !roles.isRoleHeld(RoleManager.ROLE_HOME)) {
                launch(roles.createRequestRoleIntent(RoleManager.ROLE_HOME))
                return
            }
        } catch (error: RuntimeException) {
            OpalLogStore.w("SystemHome", "Could not open HOME role prompt", error)
        }
        openChooser(ctx)
    }

    fun openChooser(ctx: Context) {
        for (action in listOf(Settings.ACTION_HOME_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS)) {
            try {
                ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                if (action != Settings.ACTION_HOME_SETTINGS) explainChooser(ctx)
                return
            } catch (error: RuntimeException) {
                OpalLogStore.w("SystemHome", "Unavailable settings action: $action", error)
            }
        }
        explainChooser(ctx)
    }

    private fun explainChooser(ctx: Context) =
        Toast.makeText(ctx, R.string.system_home_manual, Toast.LENGTH_LONG).show()
}
