package io.github.lengsukq.opalcast.diagnostics

import android.app.Application
import android.content.res.Configuration
import io.github.lengsukq.opalcast.BuildConfig
import io.github.lengsukq.opalcast.prefs.ReceiverPrefs
import io.github.lengsukq.opaldesk.l10n.AndroidPackLocale
import io.github.lengsukq.opaldesk.resourcepacks.AndroidResourcePacks

/** A cold system job must be able to load the inbox without starting the cast UI. */
class CastFeedbackApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        try {
            AndroidResourcePacks.configure(this, "android-cast", BuildConfig.RESOURCE_PACK_CATALOG_ORIGIN,
                BuildConfig.RESOURCE_PACK_PUBLIC_ANCHOR)
        } catch (failure: IllegalArgumentException) {
            android.util.Log.w("ResourcePacks", "Remote catalog is not configured correctly; using bundled data", failure)
        }
        AndroidPackLocale.initialize(this, "android-cast", ReceiverPrefs.getLanguagePref(this))
        ReceiverFeedback.init(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        AndroidPackLocale.current()?.refreshSystem()
    }
}
