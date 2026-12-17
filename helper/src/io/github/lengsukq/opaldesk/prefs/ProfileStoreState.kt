package io.github.lengsukq.opaldesk.prefs

data class ProfileStoreState(
    val activeSlotId: Int = 0,
    val slots: List<WorkspaceProfileConfig> = ProfileConfigStore.defaultSlots(),
    val workingConfig: WorkspaceProfileConfig = ProfileConfigStore.defaultSlots().first(),
    val hasUnsavedChanges: Boolean = false,
    val autoMatchTargetSlot: Boolean = true,
    val loadRevision: Long = 0L, // in-memory load event; saving is not a load
    val stageRestoreRequested: Boolean = false,
    val pendingStageTemplate: SavedStageWorkspace? = null,
) {
    val activeSavedSlot: WorkspaceProfileConfig
        get() = slots.firstOrNull { it.id == activeSlotId } ?: slots.first()

    internal fun withSlotAppearance(
        slot: Int, revision: Long, onlyIfUnset: Boolean, change: (WorkspaceSlotAppearance) -> WorkspaceSlotAppearance,
    ): ProfileStoreState? {
        val target = slots.firstOrNull { it.id == slot } ?: return null
        if (activeSlotId != slot || workingConfig.id != slot || loadRevision != revision ||
            (onlyIfUnset && target.windowChromeStyle != null)) return null
        val next = change(target.appearance)
        return copy(
            slots = slots.map { if (it.id == slot) it.copy(appearance = next) else it },
            workingConfig = workingConfig.copy(appearance = next),
        )
    }

    internal fun withMultitaskLayouts(
        slotId: Int,
        expected: MultitaskLayoutBook,
        next: MultitaskLayoutBook,
    ): ProfileStoreState? {
        if (slotId != activeSlotId || slotId != workingConfig.id || workingConfig.multitaskLayouts != expected ||
            slots.none { it.id == slotId }) return null
        return copy(
            slots = slots.map { if (it.id == slotId) it.copy(multitaskLayouts = next) else it },
            workingConfig = workingConfig.copy(multitaskLayouts = next),
        )
    }
}
