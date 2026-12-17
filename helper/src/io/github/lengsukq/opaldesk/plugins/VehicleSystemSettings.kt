package io.github.lengsukq.opaldesk.plugins

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri

internal fun isTrustedVehicleSystemPackage(flags: Int): Boolean =
    flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

/** Only explicit preinstalled settings entries may receive a tap from a vehicle pairing panel. */
@Suppress("DEPRECATION")
internal fun resolveVehicleSystemSettings(context: Context, action: String, data: Uri? = null): Intent? {
    val intent = Intent(action, data)
    val flags = PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY
    val target = context.packageManager.queryIntentActivities(intent, flags)
        .mapNotNull { it.activityInfo }
        .firstOrNull { activity ->
            activity.enabled && activity.exported &&
                activity.applicationInfo?.let { it.enabled && isTrustedVehicleSystemPackage(it.flags) } == true
        } ?: return null
    return intent.setClassName(target.packageName, target.name)
}

internal fun openVehicleSystemSettings(context: Context, action: String, data: Uri? = null): Boolean =
    try {
        val intent = resolveVehicleSystemSettings(context, action, data)
        if (intent == null) false
        else {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }
    } catch (_: RuntimeException) {
        false
    }
