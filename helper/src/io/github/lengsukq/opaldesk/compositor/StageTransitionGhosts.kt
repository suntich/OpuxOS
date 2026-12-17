package io.github.lengsukq.opaldesk.compositor

import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.ui.DesktopMotionStyle
import io.github.lengsukq.opaldesk.ui.LocalDesktopChromeAppearance
import kotlinx.coroutines.flow.first

private const val RETIRE_FADE_MS = 140f

private data class StageGhostRoute(val content: StageGhostPose, val preview: StageGhostPose)

private class StageGhostTrack(window: StageWindowGhost, route: StageGhostRoute) {
    var window by mutableStateOf(window)
        private set
    private val motion = StageGhostMotion(if (window.incoming) route.preview else route.content)
    var pose by mutableStateOf(motion.pose)
        private set
    private var goal = if (window.incoming) route.content else route.preview
    private var fading = false
    var hasTarget = true
        private set

    fun retarget(window: StageWindowGhost, route: StageGhostRoute) {
        this.window = window
        goal = if (window.incoming) route.content else route.preview
        fading = false
        hasTarget = true
    }

    fun retire() {
        goal = motion.pose.copy(alpha = 0f)
        fading = true
        hasTarget = false
    }

    fun advance(seconds: Float, travelMs: Float, handoff: StageGhostHandoff): Boolean {
        if (handoff == StageGhostHandoff.LOST_WINDOW) return true
        if (!fading && handoff == StageGhostHandoff.STATIC_FALLBACK) retire()
        if (!fading && handoff == StageGhostHandoff.CONFIRMED && StageGhostMotion.settled(pose, goal)) {
            goal = goal.copy(alpha = 0f)
            fading = true
        }
        // A retired overlay gets a brief fade, independent of a slow system motion multiplier.
        val duration = if (!hasTarget) minOf(travelMs, RETIRE_FADE_MS) else travelMs
        pose = motion.advance(goal, seconds, duration)
        return goal.alpha == 0f && pose.alpha < .012f && (fading || StageGhostMotion.settled(pose, goal))
    }
}

/** Only the composed bitmap layer moves. The renderer still owns one serial park/fit/focus transaction. */
@Composable
internal fun StageTransitionGhostLayer(ui: WorkspaceUiState, rail: StageRailPlan, modifier: Modifier = Modifier) {
    val start = ui.stage.ghostTransition ?: return
    val density = LocalDensity.current
    val appearance = LocalDesktopChromeAppearance.current
    val currentRail by rememberUpdatedState(rail)
    val currentDensity by rememberUpdatedState(density)
    val headerPx = LocalWorkspaceWindowChrome.current.captionPx(density)
    val currentHeaderPx by rememberUpdatedState(headerPx)
    val tracks = remember(start.owner) { mutableStateMapOf<StageGhostKey, StageGhostTrack>() }
    val stage = ui.stage
    LaunchedEffect(start.owner, appearance.speed) {
        val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        if (!StageSwitchMotionPolicy.enabled(appearance.speed, scale)) {
            stage.clearGhosts()
            return@LaunchedEffect
        }
        val travelMs = DesktopMotionStyle.STAGE_SWITCH.duration(appearance) * scale
        var previousNanos = 0L
        var batch: StageGhostTransition? = null
        var batchHeaderPx = -1
        var lastWindows: List<io.github.lengsukq.opaldesk.protocol.CompositorWindow>? = null
        var windows = lastWindows.orEmpty().associateBy { it.windowId }
        while (true) {
            if (stage.ghostTransition == null) {
                tracks.clear()
                previousNanos = 0L
                batch = null
                // A second request can arrive before Compose observes an empty overlay.
                snapshotFlow { stage.ghostTransition }.first { it != null }
            }
            val time = withFrameNanos { it }
            val target = stage.ghostTransition ?: continue
            if (target.owner !== start.owner) return@LaunchedEffect
            if (!ui.stageRequested || !BridgeClient.statusFlow.value.connected ||
                !DesktopSessionCoordinator.isCurrent(target.owner)) {
                stage.clearGhosts(target)
                continue
            }
            if (target !== batch || batchHeaderPx != currentHeaderPx) {
                batch = target
                batchHeaderPx = currentHeaderPx
                retargetGhosts(tracks, target, currentRail, currentDensity, batchHeaderPx)
            }
            val seconds = if (previousNanos == 0L) 0f else (time - previousNanos) / 1_000_000_000f
            previousNanos = time
            val snapshot = BridgeClient.sceneFlow.value.windows
            if (lastWindows !== snapshot) {
                lastWindows = snapshot
                windows = snapshot.associateBy { it.windowId }
            }
            val now = SystemClock.uptimeMillis()
            val finished = tracks.entries.mapNotNull { (key, track) ->
                val handoff = if (track.hasTarget && track.window.incoming) target.handoff(track.window, windows, now)
                    else StageGhostHandoff.WAIT
                key.takeIf { track.advance(seconds, travelMs, handoff) }
            }
            finished.forEach(tracks::remove)
            if (tracks.isEmpty()) stage.clearGhosts(target)
        }
    }
    DisposableEffect(stage, start.owner) {
        onDispose {
            stage.ghostTransition?.takeIf { it.owner === start.owner }?.let(stage::clearGhosts)
        }
    }
    Box(modifier.fillMaxSize()) {
        tracks.forEach { (id, track) ->
            if (!track.window.bitmap.isRecycled) key(id) { GhostImage(track, density, headerPx) }
        }
    }
}

private fun retargetGhosts(
    tracks: MutableMap<StageGhostKey, StageGhostTrack>, target: StageGhostTransition, rail: StageRailPlan, density: Density, headerPx: Int,
) {
    val next = target.windows.mapTo(mutableSetOf()) { it.key }
    tracks.filterKeys { it !in next }.values.forEach(StageGhostTrack::retire)
    for (window in target.windows) {
        val route = ghostRoute(window, rail, density, headerPx)
        val existing = tracks[window.key]
        if (existing != null) existing.retarget(window, route)
        else tracks[window.key] = StageGhostTrack(window, route)
    }
}

private fun ghostRoute(window: StageWindowGhost, rail: StageRailPlan, density: Density, headerPx: Int): StageGhostRoute = with(density) {
    val frame = StageSwitchMotionPolicy.contentRect(window.frame, headerPx)
    val content = StageGhostPose(frame.left.toFloat(), frame.top.toFloat(),
        frame.width.coerceAtLeast(1).toFloat(), frame.height.coerceAtLeast(1).toFloat(), 1f)
    val anchor = window.thumbnail
    val distance = (rail.depthDp / 2f + 6f).dp.toPx()
    val centerX = anchor?.center?.x ?: when {
        rail.horizontal -> content.x + content.width / 2f
        rail.right -> rail.safe.right - distance
        else -> rail.safe.left + distance
    }
    val centerY = anchor?.center?.y ?: when {
        !rail.horizontal -> content.y + content.height / 2f
        rail.bottom -> rail.safe.bottom - distance
        else -> rail.safe.top + distance
    }
    val ratio = minOf((anchor?.width ?: 72.dp.toPx()) / content.width,
        (anchor?.height ?: 72.dp.toPx()) / content.height).coerceIn(.03f, 1f)
    val w = content.width * ratio
    val h = content.height * ratio
    StageGhostRoute(content, StageGhostPose(centerX - w / 2f, centerY - h / 2f, w, h, 0f))
}

@Composable
private fun GhostImage(track: StageGhostTrack, density: Density, headerPx: Int) = with(density) {
    val frame = StageSwitchMotionPolicy.contentRect(track.window.frame, headerPx)
    val width = frame.width.coerceAtLeast(1)
    val height = frame.height.coerceAtLeast(1)
    val bitmap = track.window.bitmap
    Image(remember(bitmap) { bitmap.asImageBitmap() }, null,
        modifier = Modifier.size(width.toDp(), height.toDp()).graphicsLayer {
            val pose = track.pose
            transformOrigin = TransformOrigin(0f, 0f)
            alpha = pose.alpha
            scaleX = pose.width / width
            scaleY = pose.height / height
            translationX = pose.x
            translationY = pose.y
        }.clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Fit)
}
