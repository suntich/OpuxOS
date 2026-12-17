package io.github.lengsukq.opaldesk

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import io.github.lengsukq.opaldesk.l10n.AndroidPackLocale
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.resourcepacks.AndroidResourcePacks
import io.github.lengsukq.opaldesk.diagnostics.FeedbackHistoryStore
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.diagnostics.OpalSentry
import io.github.lengsukq.opaldesk.prefs.OpalLocalePolicy

class OpalDeskApplication : Application() {
    override fun attachBaseContext(base: Context) {
        if (!io.github.lengsukq.opaldesk.prefs.BackupJournal.recover(base)) {
            android.util.Log.e("Backup", "Pending settings recovery; restore is disabled until the next startup")
        }
        super.attachBaseContext(OpalLocalePolicy.wrapContext(base))
    }

    override fun onCreate() {
        super.onCreate()
        configureResourcePacks()
        val language = AndroidPackLocale.initialize(this, "android-host", AppPrefs.getLanguagePref(this))
        io.github.lengsukq.opaldesk.ui.HostLanguagePresentation.observe(language)
        io.github.lengsukq.opaldesk.widgets.CommunityWidgetPresentation.observe(language.packs)
        OpalLogStore.init(this)
        FeedbackHistoryStore.init(this)
        OpalSentry.init(this)
        io.github.lengsukq.opaldesk.notifications.OpalNotificationStore.refreshAccessState(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        AndroidPackLocale.current()?.refreshSystem()
    }

    private fun configureResourcePacks() {
        try {
            AndroidResourcePacks.configure(this, "android-host", BuildConfig.RESOURCE_PACK_CATALOG_ORIGIN,
                BuildConfig.RESOURCE_PACK_PUBLIC_ANCHOR)
        } catch (failure: IllegalArgumentException) {
            android.util.Log.w("ResourcePacks", "Remote catalog is not configured correctly; using bundled data", failure)
        }
    }
}
