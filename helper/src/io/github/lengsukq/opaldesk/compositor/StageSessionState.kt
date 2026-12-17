package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Session-local state of Stage Manager, independent from desktop content. */
@Stable
internal class StageSessionState {
    var groups by mutableStateOf<StageTaskGroups?>(null)
    var slotRestore by mutableStateOf<io.github.lengsukq.opaldesk.prefs.SavedStageWorkspace?>(null)
    var failedSlotRevision by mutableStateOf<Long?>(null)
    var failedRestoreGroup by mutableStateOf<Int?>(null)
    // Only explicit group selection may materialize a deferred group, never reconciliation.
    var deferredPermit by mutableStateOf<Int?>(null)
    var slotRevision by mutableStateOf<Long?>(null)
    var workArea by mutableStateOf<io.github.lengsukq.opaldesk.protocol.WindowRect?>(null)
    var busy by mutableStateOf(false)
    var addAppPicker by mutableStateOf(false)
    var newGroupPicker by mutableStateOf(false)
    fun pickerTargetGroupId(): Int? = groups?.let {
        if (newGroupPicker) StageTaskGroups.NEW_GROUP_TARGET else it.activeId
    }
    var pickerSplitAssist by mutableStateOf<StageSplitAssist?>(null)
    var moveRequest by mutableStateOf<Pair<Int, Int>?>(null)
    var switchRequest by mutableStateOf<StageGroupSwitchRequest?>(null)
    var catalogDrop by mutableStateOf<StageCatalogDrop?>(null)
    var catalogLaunch by mutableStateOf<StageCatalogDrop?>(null)
    var catalogReturnGroup by mutableStateOf<Int?>(null)
    var catalogDragging by mutableStateOf(false)
    var appDropRequest by mutableStateOf<Pair<String, Int>?>(null)
    var hoverId by mutableStateOf<Int?>(null)
    var railRevealed by mutableStateOf(false)
    var railPlan by mutableStateOf<StageRailPlan?>(null)
    var railBounds by mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)
    var mergeRequest by mutableStateOf<Int?>(null)
    var menuGroupId by mutableStateOf<Int?>(null)
    var joinNextAppKey by mutableStateOf<String?>(null)
    var ghostTransition by mutableStateOf<StageGhostTransition?>(null)
        private set
    val ghosts: List<StageWindowGhost> get() = ghostTransition?.windows.orEmpty()

    fun presentGhosts(transition: StageGhostTransition?) {
        ghostTransition?.release()
        ghostTransition = transition
    }

    fun clearGhosts(expected: StageGhostTransition? = ghostTransition) {
        if (ghostTransition === expected) presentGhosts(null)
    }

    fun queueAdjacentGroup(delta: Int) {
        val current = groups ?: return
        val next = current.adjacentGroup(switchRequest?.groupId, delta) ?: return
        switchRequest = StageGroupSwitchRequest(next)
    }
    val layoutStamps = mutableMapOf<Int, StageLayoutStamp>()
    val savedLayouts = mutableMapOf<Int, StageSavedLayout>()
    val layoutFailures = mutableMapOf<Int, StageLayoutStamp>()
    var snapRequest by mutableStateOf<StageSnapRequest?>(null)
    var tilingRequest by mutableStateOf<io.github.lengsukq.opaldesk.protocol.WindowTilingLayout?>(null)
    var frameRequest by mutableStateOf<StageLinkedFrameRequest?>(null)
    var linkedPreview by mutableStateOf<Map<Int, io.github.lengsukq.opaldesk.protocol.WindowRect>>(emptyMap())
    var linkedUndo by mutableStateOf<StageLinkedFrameRequest?>(null)
    var splitAssist by mutableStateOf<StageSplitAssist?>(null)
    var splitSelection by mutableStateOf<StageSplitSelection?>(null)
    var pendingSplit by mutableStateOf<StageSplitSelection?>(null)
    val managedWindows = mutableSetOf<Int>()
    val dropTargets = mutableMapOf<Int, androidx.compose.ui.geometry.Rect>()

    fun forgetGroup(id: Int) {
        // Keep managedWindows and hiddenByStage: leaving Stage must still restore DeX.
        layoutStamps.remove(id)
        savedLayouts.remove(id)
        layoutFailures.remove(id)
        dropTargets.remove(id)
        if (hoverId == id) hoverId = null
        if (failedRestoreGroup == id) failedRestoreGroup = null
        if (deferredPermit == id) deferredPermit = null
        if (splitAssist?.groupId == id) splitAssist = null
        if (pendingSplit?.assist?.groupId == id) pendingSplit = null
        if (linkedUndo?.groupId == id) linkedUndo = null
    }

    /** A profile load can precede its Compose effect. Check both revisions and the original group owner. */
    fun ownsTransition(expected: StageTaskGroups, revision: Long?, loadedRevision: Long): Boolean =
        revision != null && revision == loadedRevision && slotRevision == revision && groups === expected

    fun canEditGroup(expected: StageTaskGroups, groupId: Int, revision: Long?): Boolean =
        revision != null && slotRevision == revision && groups == expected && menuGroupId == groupId &&
            !busy && slotRestore == null && catalogLaunch == null && catalogDrop == null && !catalogDragging &&
            switchRequest == null && moveRequest == null && mergeRequest == null && appDropRequest == null &&
            frameRequest == null && snapRequest == null && tilingRequest == null && splitSelection == null

    fun clearTransientRequests() {
        clearGhosts()
        addAppPicker = false
        newGroupPicker = false
        pickerSplitAssist = null
        moveRequest = null
        switchRequest = null
        appDropRequest = null
        failedRestoreGroup = null
        deferredPermit = null
        catalogDrop = null
        catalogLaunch = null
        catalogReturnGroup = null
        catalogDragging = false
        mergeRequest = null
        snapRequest = null
        tilingRequest = null
        frameRequest = null
        linkedPreview = emptyMap()
        linkedUndo = null
        splitAssist = null
        splitSelection = null
        pendingSplit = null
        joinNextAppKey = null
        hoverId = null
        menuGroupId = null
        railRevealed = false
        railBounds = null
        dropTargets.clear()
    }
}
