package io.github.lengsukq.opaldesk.cast

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.ui.CastHandleVisual
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import io.github.lengsukq.opaldesk.window.CastDockEdge
import io.github.lengsukq.opaldesk.window.CastHandleStyle
import kotlinx.coroutines.delay

@Composable
internal fun PeerCollapsedToolbarGrip(
    edge: CastDockEdge?,
    highlight: Boolean,
    style: CastHandleStyle,
    keepVisible: Boolean,
    mic: Boolean,
    camera: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val label = stringResource(R.string.peercast_expand_controls)
    val state = if (mic || camera) stringResource(R.string.cast_edge_av_active) else null
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val canFade = style.fades && !keepVisible && !pressed && !hovered && !focused && !highlight && !touchExploration()
    var idle by remember(canFade, style) { mutableStateOf(false) }
    LaunchedEffect(canFade, style) {
        if (canFade) {
            delay(CastHandleStyle.IDLE_MS)
            idle = true
        }
    }
    val progress = animateFloatAsState(if (idle) 1f else 0f,
        animationSpec = if (idle) tween(CastHandleStyle.FADE_MS) else snap(), label = "castHandleIdle")
    CastHandleVisual(
        style, edge, highlight || focused || pressed,
        mic = mic && edge != null, camera = camera && edge != null,
        modifier = modifier.semantics {
            contentDescription = label
            if (state != null) stateDescription = state
        }.hoverable(interaction).clickable(interaction, null, role = Role.Button, onClick = onClick),
        idle = { if (idle) progress.value else 0f },
    )
}

@Composable
private fun touchExploration(): Boolean {
    val service = LocalContext.current.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    var enabled by remember(service) { mutableStateOf(service.isTouchExplorationEnabled) }
    DisposableEffect(service) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { enabled = it }
        service.addTouchExplorationStateChangeListener(listener)
        onDispose { service.removeTouchExplorationStateChangeListener(listener) }
    }
    return enabled
}
