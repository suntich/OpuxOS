package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.ui.DesktopMotionStyle
import io.github.lengsukq.opaldesk.ui.LocalDesktopChromeAppearance
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import io.github.lengsukq.opaldesk.ui.LocalDockShortcutDrag
import io.github.lengsukq.opaldesk.ui.spotlightDragGesture
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.bar.*
import io.github.lengsukq.opaldesk.prefs.DockPosition
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.onTapOrContextAction

@Composable
internal fun TaskbarAppEntryTile(
    slot: TaskbarAppSlot,
    windows: List<CompositorWindow>,
    appTileSize: Dp,
    appIconSize: Dp,
    tileCorner: Dp,
    iconCorner: Dp,
    clampedScale: Float,
    showRunningDots: Boolean,
    index: Int,
    hoveredIndex: Int,
    dockPosition: DockPosition,
    onAppHover: (String, Boolean) -> Unit,
    onLaunchOrToggleApp: (String, String, Int) -> Unit,
    onContextApp: (String, CompositorWindow?, Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val drag = LocalDockShortcutDrag.current
    val icon = rememberCatalogAppIcon(slot.pkg, slot.userId, slot.profileType)
    val runningWindows = windows.filter { it.appKey == slot.appKey }
    val runningWin = runningWindows.firstOrNull { it.focused && !it.isMinimized } ?: runningWindows.firstOrNull { !it.isMinimized } ?: runningWindows.firstOrNull()
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val latestHoverCallback by rememberUpdatedState(onAppHover)
    LaunchedEffect(hovered, slot.appKey) { latestHoverCallback(slot.appKey, hovered) }
    DisposableEffect(slot.appKey) { onDispose { latestHoverCallback(slot.appKey, false) } }
    val isDragging = drag?.item != null || drag?.settling == true
    val marker = remember(dockPosition, clampedScale) { dockRunningMarker(dockPosition, clampedScale) }
    val indicatorSpace = if (showRunningDots) marker.hoverClearance.value else 0f
    val targetScale = if (isDragging) 1f else DockMotionPolicy.magnification(index, hoveredIndex,
        appTileSize.value - indicatorSpace, appIconSize.value + 2f)
    val appearance = LocalDesktopChromeAppearance.current
    val hoverScale = animateFloatAsState(targetScale, DesktopMotionStyle.FOCUS.spec(appearance), label = "dockIconHover")
    var launchPulse by remember(slot.appKey) { mutableIntStateOf(0) }
    val pulse = remember(slot.appKey) { Animatable(0f) }
    LaunchedEffect(launchPulse) {
        if (launchPulse > 0 && appearance.speed > 0) {
            pulse.animateTo(1f, DesktopMotionStyle.DOCK_LIFT.spec(appearance))
            pulse.animateTo(0f, DesktopMotionStyle.DOCK_SETTLE.spec(appearance))
        }
    }
    val launch = {
        if (runningWin == null && appearance.speed > 0) launchPulse++
        onLaunchOrToggleApp(slot.pkg, slot.cls, slot.userId)
    }
    val isFocused = runningWin != null && runningWin.focused && !runningWin.isMinimized
    val lifted by remember(drag, slot.appKey) { androidx.compose.runtime.derivedStateOf { drag?.item?.appKey == slot.appKey } }
    val sourceAlpha by animateFloatAsState(if (lifted) .25f else 1f, DesktopMotionStyle.PANEL_EXIT.spec(appearance), label = "dockLiftAlpha")
    val host = LocalView.current
    val anchorOwner = remember(slot.appKey) { Any() }
    DisposableEffect(host, slot.appKey, anchorOwner) {
        onDispose { DockMotionAnchors.remove(host, slot.appKey, anchorOwner) }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(width = appTileSize, height = appTileSize)
            .onGloballyPositioned { DockMotionAnchors.update(host, slot.appKey, anchorOwner, it.boundsInRoot()) }
            .hoverable(interaction)
            .clip(RoundedCornerShape(tileCorner))
            .background(
                when {
                    isFocused -> OpalPalette.ChipActiveFill
                    runningWin != null -> OpalPalette.ChipFill
                    else -> Color.Transparent
                },
            )
            .border(
                width = if (isFocused) 0.85.dp else 0.dp,
                color = if (isFocused) OpalPalette.BorderFocused else Color.Transparent,
                shape = RoundedCornerShape(tileCorner),
            )
            .then(if (drag != null) Modifier.spotlightDragGesture(slot.appKey, slot.label, icon, drag,
                onSecondaryTap = { rootPos -> onContextApp(slot.appKey, runningWin, rootPos) },
                onTap = launch,
            ) else Modifier.onTapOrContextAction(
                slot.appKey, runningWin?.windowId, runningWin?.state, runningWin?.focused,
                onPrimaryTap = launch,
                onContextAction = { rootPos -> onContextApp(slot.appKey, runningWin, rootPos) },
            )),
    ) {
        Box(
            modifier = Modifier.size(appIconSize + 2.dp).graphicsLayer {
                val scale = hoverScale.value
                scaleX = scale; scaleY = scale; alpha = sourceAlpha
                val lift = pulse.value * 3.dp.toPx()
                when (dockPosition) {
                    DockPosition.BOTTOM -> translationY = -lift
                    DockPosition.TOP -> translationY = lift
                    DockPosition.LEFT -> translationX = lift
                    DockPosition.RIGHT -> translationX = -lift
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            val loadedIcon = icon
            if (loadedIcon != null) {
                io.github.lengsukq.opaldesk.ui.DesktopStyledAppIcon(
                    bitmap = loadedIcon,
                    preserveProfileBadge = slot.userId > 0,
                    contentDescription = slot.label,
                    alpha = if (runningWin?.isMinimized == true) 0.56f else 1f,
                    modifier = Modifier
                        .size(appIconSize)
                        .clip(RoundedCornerShape(iconCorner)),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(appIconSize)
                        .clip(RoundedCornerShape(iconCorner))
                        .background(OpalPalette.BgElevated),
                    contentAlignment = Alignment.Center,
                ) {
                    OpalText(
                        text = slot.label.take(1),
                        fontSize = (12f * clampedScale).coerceIn(10f, 16f).sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        if (showRunningDots) {
            val dotScale = animateFloatAsState(if (isFocused) 1f else .5f,
                DesktopMotionStyle.FOCUS.spec(appearance), label = "dockRunningDot")
            Box(
                modifier = Modifier.align(marker.edge)
                    .padding(horizontal = if (dockPosition.isVertical) marker.inset else 0.dp,
                        vertical = if (dockPosition.isVertical) 0.dp else marker.inset)
                    .size(marker.width, marker.height)
                    .graphicsLayer {
                        if (dockPosition.isVertical) scaleY = dotScale.value else scaleX = dotScale.value
                    }
                    .clip(CircleShape)
                    .background(
                        when {
                            runningWin == null -> Color.Transparent
                            runningWin.isMinimized -> OpalPalette.TextMuted
                            runningWin.isHibernated -> OpalPalette.AccentAmber
                            isFocused -> OpalPalette.AccentBlue
                            else -> OpalPalette.TextSecondary
                        },
                    ),
            )
        }
    }
}
