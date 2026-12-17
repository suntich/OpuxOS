package io.github.lengsukq.opaldesk

import android.app.Activity
import android.os.Build
import android.widget.Toast
import io.github.lengsukq.opaldesk.l10n.packString

/** Some modified installers bypass minSdk. Never construct Compose UI on that platform. */
internal object UnsupportedPlatformGuard {
    fun isSupported(api: Int): Boolean = api >= 30

    fun stopIfUnsupported(activity: Activity): Boolean {
        if (isSupported(Build.VERSION.SDK_INT)) return false
        Toast.makeText(activity, activity.packString(R.string.unsupported_platform_android_11), Toast.LENGTH_LONG).show()
        activity.finish()
        return true
    }
}
