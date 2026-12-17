package io.github.lengsukq.opaldesk.prefs

/** Stable, language-independent launch contract shared by every entry point and slot. */
enum class WorkspaceLaunchMode {
    DESKTOP, STAGE, MULTITASK;

    companion object {
        fun parse(raw: String?): WorkspaceLaunchMode? = entries.firstOrNull { it.name == raw }

        /** Older slot records used the enabled Stage snapshot as their startup choice. */
        fun fromSaved(raw: String?, legacyStageEnabled: Boolean): WorkspaceLaunchMode =
            parse(raw) ?: if (raw.isNullOrEmpty() && legacyStageEnabled) STAGE else DESKTOP

        /** A one-shot explicit choice wins; restoring a Stage template is the next explicit action. */
        fun resolve(explicit: WorkspaceLaunchMode?, slotDefault: WorkspaceLaunchMode,
            forceStageRestore: Boolean): WorkspaceLaunchMode =
            explicit ?: if (forceStageRestore) STAGE else slotDefault

        /** Applying profile settings to an existing renderer is not another desktop launch. */
        fun forRenderer(explicit: WorkspaceLaunchMode?, slotDefault: WorkspaceLaunchMode,
            current: WorkspaceLaunchMode?, forceStageRestore: Boolean): WorkspaceLaunchMode =
            if (explicit != null || forceStageRestore) resolve(explicit, slotDefault, forceStageRestore)
            else current ?: slotDefault
    }
}
