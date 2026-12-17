package io.github.lengsukq.opaldesk.prefs

import android.content.Context
import android.net.Uri
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.desktopStartupModeLockNow
import java.io.File

/** Host settings only. A picker result never grants continuing access, or authorizes a restore. */
internal object BackupRepository {
    private fun validateUri(uri: Uri) {
        require(uri.scheme == "content" && !uri.authority.isNullOrBlank())
    }

    fun read(context: Context, uri: Uri): BackupDocument {
        validateUri(uri)
        return requireNotNull(context.contentResolver.openInputStream(uri)).use { BackupFormat.read(it) }
    }

    fun write(context: Context, uri: Uri, document: BackupDocument) {
        validateUri(uri)
        val bytes = BackupFormat.encode(document)
        // Even a backup generated from migrated local preferences must pass the real importer.
        BackupFormat.decode(bytes)
        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
    }

    private fun load(context: Context): BackupState {
        if (BackupJournal.pending(context)) throw BackupRecoveryRequired()
        ProfileConfigStore.hydrate(context)
        WorkspaceMemoryStore.hydrate(context)
        return BackupState(ProfileConfigStore.stateFlow.value, WorkspaceMemoryStore.stateFlow.value,
            BackupPreferences.read(context))
    }

    fun export(context: Context): BackupDocument = synchronized(WorkspaceMemoryStore) {
        synchronized(ProfileConfigStore.lock) { load(context) }
    }.export()

    private fun requireIdle() {
        if (desktopStartupModeLockNow().locked || WorkspaceMemoryActions.active.value != null) throw BackupBusy()
    }

    // A failed hydration can leave a readable default model over an unreadable file. Do not
    // mistake this for an empty store and overwrite unselected records with those defaults.
    private fun requireReadableStores(context: Context, slots: Boolean, layouts: Boolean) {
        if (slots) {
            val file = File(context.filesDir, ProfileConfigStore.STORE_FILE_NAME)
            if (file.exists() && (file.length() !in 1L..BackupJournal.MAX_STORE_BYTES.toLong() ||
                    ProfileConfigCodec.fromJson(file.readText()) == null)) throw BackupStoreInvalid()
        }
        if (layouts) {
            val file = File(context.filesDir, WorkspaceMemoryFile.NAME)
            if (file.exists() && (file.length() !in 1L..WorkspaceMemoryCodec.MAX_BYTES.toLong() ||
                    WorkspaceMemoryCodec.decode(file.readText()) == null)) throw BackupStoreInvalid()
        }
    }

    /** Co-ordinate the two store locks in the same order as workspace migration. Never suspend during commit. */
    fun restore(context: Context, document: BackupDocument) {
        requireIdle()
        synchronized(WorkspaceMemoryStore) {
            synchronized(ProfileConfigStore.lock) {
                val before = load(context)
                val after = before.restore(document)
                val changed = BackupPreferences.changes(context, document)
                val slots = before.profiles != after.profiles
                val layouts = before.memory != after.memory
                if (!slots && !layouts && changed.isEmpty()) return
                requireReadableStores(context, slots, layouts)
                requireIdle()
                BackupJournal.transaction(context, slots, layouts, changed.keys) {
                    if (slots) persistProfileFile(File(context.filesDir, ProfileConfigStore.STORE_FILE_NAME),
                        after.profiles, ::requireIdle)
                    if (layouts) check(WorkspaceMemoryFile(context.filesDir).write(after.memory))
                    requireIdle()
                    BackupPreferences.write(context, changed)
                    requireIdle()
                }
                // No flow changes until every file and preference store has been committed.
                BackupPreferences.publish(context, changed)
                if (layouts) WorkspaceMemoryStore.publishImport(after.memory)
                if (slots) ProfileConfigStore.publishImport(after.profiles)
                if (before.profiles.workingConfig != after.profiles.workingConfig && BridgeClient.statusFlow.value.connected) {
                    BridgeClient.syncProfileToDaemonAsync(after.profiles.workingConfig)
                }
            }
        }
    }
}
