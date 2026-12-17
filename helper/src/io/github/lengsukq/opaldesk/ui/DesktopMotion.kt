package io.github.lengsukq.opaldesk.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.Composable
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

/** Surface handoff deadlines are real time; never stretch them with the animation speed. */
internal object DesktopMotion {
    const val SURFACE_HANDOFF_TIMEOUT_MS = 900L
    const val SURFACE_POLL_MS = 32L
}

/** Animate only the panel layer, never its measured size or the live application Surface. */
internal fun Modifier.desktopPanelEntrance(
    origin: TransformOrigin = TransformOrigin.Center,
    travelDp: Float = 6f,
): Modifier = composed {
    val appearance = LocalDesktopChromeAppearance.current
    var shown by remember { mutableStateOf(appearance.speed == 0) }
    val progress = animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = DesktopMotionStyle.PANEL_ENTER.spec(appearance),
        label = "desktopPanelEntrance",
    )
    LaunchedEffect(Unit) { shown = true }
    graphicsLayer {
        val p = progress.value
        transformOrigin = origin
        alpha = p
        scaleX = 0.975f + 0.025f * p
        scaleY = scaleX
        translationY = travelDp.dp.toPx() * (1f - p)
    }
}

// The backing layout already measures at the destination: invert the scale when restoring.
internal fun panelZoomScale(expanded: Boolean, progress: Float, normalRatio: Float): Float {
    if (normalRatio <= 0f || normalRatio >= 1f || !normalRatio.isFinite()) return 1f
    return if (expanded) 1f - (1f - normalRatio) * (1f - progress)
    else 1f + (1f / normalRatio - 1f) * progress
}

/** Zoom about the floating panel's actual center, including a dragged position, without reflowing each frame. */
internal fun Modifier.desktopPanelZoom(
    expanded: Boolean,
    normalWidthRatio: Float,
    normalHeightRatio: Float,
    floatingOffset: () -> IntOffset,
): Modifier = composed {
    val appearance = LocalDesktopChromeAppearance.current
    val target = if (expanded) 1f else 0f
    val progress by animateFloatAsState(target, DesktopMotionStyle.MAXIMIZE.spec(appearance), label = "panelZoom")
    graphicsLayer {
        val p = if (appearance.speed == 0) target else progress
        val offset = if (p == target) IntOffset.Zero else floatingOffset()
        scaleX = panelZoomScale(expanded, p, normalWidthRatio)
        scaleY = panelZoomScale(expanded, p, normalHeightRatio)
        translationX = (target - p) * offset.x
        translationY = (target - p) * offset.y
    }
}

/** Inline tools move the following content; never use this for a live application window. */
@Composable
internal fun DesktopDisclosure(visible: Boolean, content: @Composable () -> Unit) {
    val appearance = LocalDesktopChromeAppearance.current
    val enter = DesktopMotionStyle.PANEL_ENTER
    val exit = DesktopMotionStyle.PANEL_EXIT
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(enter.spec(appearance)) + expandVertically(enter.spec(appearance)),
        exit = fadeOut(exit.spec(appearance)) + shrinkVertically(exit.spec(appearance)),
    ) { content() }
}

/** Desktop controls use a restrained state tint, without scaling their hit area. */
internal fun Modifier.desktopMotionClick(
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val style = if (pressed) DesktopMotionStyle.PRESS else DesktopMotionStyle.RELEASE
    val tint = animateFloatAsState(
        targetValue = if (!enabled) 0f else if (pressed) .13f else if (hovered || focused) .065f else 0f,
        animationSpec = style.spec(LocalDesktopChromeAppearance.current),
        label = "desktopPress",
    )
    val ink = if (OpalPalette.isDark) Color.White else Color.Black
    drawWithContent {
        drawContent()
        if (tint.value > 0f) drawRect(ink.copy(alpha = tint.value))
    }.hoverable(interaction, enabled = enabled)
        .clickable(interactionSource = interaction, indication = null,
            enabled = enabled, onClick = onClick)
}
