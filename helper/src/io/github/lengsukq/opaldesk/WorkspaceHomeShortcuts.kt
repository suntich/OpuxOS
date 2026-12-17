package io.github.lengsukq.opaldesk

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import io.github.lengsukq.opaldesk.prefs.SavedTaskLayoutPreset
import io.github.lengsukq.opaldesk.prefs.WorkspaceMemoryState
import io.github.lengsukq.opaldesk.l10n.packString

internal object WorkspaceHomeShortcuts {
    const val ACTION = "io.github.lengsukq.opaldesk.OPEN_SAVED_WORKSPACE"
    const val EXTRA_ID = "saved_workspace_id"
    private const val PREFIX = "workspace:"
    private const val MAX_LABEL = 36

    fun readId(intent: Intent): String? = intent.getStringExtra(EXTRA_ID)?.takeIf {
        it.matches(Regex("[a-zA-Z0-9_-]{1,80}"))
    }

    fun pin(context: Context, item: SavedTaskLayoutPreset): Boolean = runCatching {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return false
        manager.isRequestPinShortcutSupported && manager.requestPinShortcut(info(context, item), null)
    }.getOrDefault(false)

    fun sync(context: Context, state: WorkspaceMemoryState) = runCatching {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return@runCatching
        val templates = state.templates.associateBy { PREFIX + it.id }
        for (shortcut in manager.pinnedShortcuts.filter { it.id.startsWith(PREFIX) }) {
            val template = templates[shortcut.id]
            when {
                template == null && shortcut.isEnabled -> manager.disableShortcuts(
                    listOf(shortcut.id), context.packString(R.string.wm_shortcut_missing))
                template != null && shortcut.shortLabel?.toString() != label(template) ->
                    manager.updateShortcuts(listOf(info(context, template)))
            }
        }
    }

    private fun label(item: SavedTaskLayoutPreset) = item.name.take(MAX_LABEL)

    private fun info(context: Context, item: SavedTaskLayoutPreset): ShortcutInfo =
        ShortcutInfo.Builder(context, PREFIX + item.id)
            .setShortLabel(label(item))
            .setIcon(Icon.createWithResource(context, context.applicationInfo.icon))
            .setIntent(Intent(context, MainActivity::class.java).setAction(ACTION).putExtra(EXTRA_ID, item.id))
            .build()
}
