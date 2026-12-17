package io.github.lengsukq.opaldesk.compositor

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import io.github.lengsukq.opaldesk.ui.desktopHorizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.OpalTopPillChip
import io.github.lengsukq.opaldesk.ui.OpalTopPillDivider
import io.github.lengsukq.opaldesk.ui.OpalTopPillIconButton
import io.github.lengsukq.opaldesk.ui.WindowTrafficLightCluster
import io.github.lengsukq.opaldesk.ui.WindowTrafficLightPolicy
import io.github.lengsukq.opaldesk.ui.liquidGlassSurface
import kotlinx.coroutines.delay

/**
 * Unified Top-Center Pull-Down / Tap / Mouse-Hover Control Pill shown during True App Fullscreen mode
 * (local DeX, USB-C/HDMI external monitor, Miracast, and USB/Wireless cast desktops).
 *
 * Starts at top center; the dedicated grip moves the pill anywhere within the desktop.
 * Collapse retains its relative position, and the top-edge reveal strip remains available.
 */
@Composable
fun FullscreenExitOverlay(
    windowTitle: String,
    imeActive: Boolean = false,
    onToggleSoftKeyboard: (() -> Unit)? = null,
    onCloseWindow: () -> Unit,
    onMinimizeWindow: () -> Unit,
    onExitFullscreen: () -> Unit,
    onBack: () -> Unit,
    onToggleOrientation: (() -> Unit)? = null,
    onReturnToDesktop: () -> Unit,
    onOpenControlCenter: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenAppDpi: (() -> Unit)? = null,
    onOpenMoreMenu: (Offset, List<WindowHeaderAction>) -> Unit = { _, _ -> },
    moreMenuOpen: Boolean = false,
) {
    var expanded by remember { mutableStateOf(true) }
    var initialReveal by remember { mutableStateOf(true) }
    var isPointerHovering by remember { mutableStateOf(false) }
    var manualCollapseAtMs by remember { mutableLongStateOf(0L) }
    var positionX by remember { mutableFloatStateOf(.5f) }
    var positionY by remember { mutableFloatStateOf(0f) }
    var expandedSize by remember { mutableStateOf(IntSize.Zero) }
    var collapsedSize by remember { mutableStateOf(IntSize.Zero) }
    var dragging by remember { mutableStateOf(false) }
    val swapHeaderButtons by AppPrefs.swapWindowHeaderButtonsFlow.collectAsState()

    LaunchedEffect(expanded, isPointerHovering, initialReveal, moreMenuOpen, dragging) {
        if (!expanded || isPointerHovering || moreMenuOpen || dragging) return@LaunchedEffect
        delay(if (initialReveal) FULLSCREEN_INITIAL_REVEAL_MS else FULLSCREEN_AUTO_HIDE_MS)
        initialReveal = false
        expanded = false
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopStart,
    ) {
        val viewportWidth = constraints.maxWidth
        val viewportHeight = constraints.maxHeight
        fun location(child: IntSize) = IntOffset(
            FullscreenPillPosition.offset(positionX, viewportWidth, child.width),
            FullscreenPillPosition.offset(positionY, viewportHeight, child.height),
        )
        if (!expanded) {
            // Full-width top-edge mouse hover strip so moving cursor to top-left or any top edge
            // always reveals the fullscreen control bar even with TOP_BAR_DP == 0 (never traps user).
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    if ((ev.type == PointerEventType.Enter || ev.type == PointerEventType.Move) &&
                                        ev.changes.any { it.type == PointerType.Mouse }
                                    ) {
                                        val elapsed = SystemClock.uptimeMillis() - manualCollapseAtMs
                                        if (WindowTrafficLightPolicy.shouldRevealFullscreenBarOnMouseHover(elapsed, FULLSCREEN_COLLAPSE_HOVER_GUARD_MS)) {
                                            initialReveal = false
                                            expanded = true
                                        }
                                    }
                                }
                            }
                        },
                )
                Box(
                    modifier = Modifier
                        .offset { location(collapsedSize) }
                        .onSizeChanged { collapsedSize = it }
                        .width(104.dp)
                        .height(22.dp)
                        .pointerInput(Unit) {
                            detectTapGestures {
                                initialReveal = false
                                expanded = true
                            }
                        }
                        .pointerInput(Unit) {
                            detectVerticalDragGestures { _, dragAmount ->
                                if (dragAmount > 6f) {
                                    initialReveal = false
                                    expanded = true
                                }
                            }
                        }
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    if ((ev.type == PointerEventType.Enter || ev.type == PointerEventType.Move) &&
                                        ev.changes.any { it.type == PointerType.Mouse }
                                    ) {
                                        val elapsed = SystemClock.uptimeMillis() - manualCollapseAtMs
                                        if (WindowTrafficLightPolicy.shouldRevealFullscreenBarOnMouseHover(elapsed, FULLSCREEN_COLLAPSE_HOVER_GUARD_MS)) {
                                            initialReveal = false
                                            expanded = true
                                        }
                                    }
                                }
                            }
                        }
                        .padding(top = 4.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Box(
                        modifier = Modifier
                            .width(48.dp)
                            .height(7.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.34f))
                            .border(0.6.dp, Color.White.copy(alpha = 0.34f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(26.dp)
                                .height(2.5.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.82f)),
                        )
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .offset { location(expandedSize) }
                    .onSizeChanged { expandedSize = it }
                    .padding(top = 8.dp, start = 12.dp, end = 12.dp)
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.changes.any { it.type == PointerType.Mouse }) {
                                    when (ev.type) {
                                        PointerEventType.Enter, PointerEventType.Move -> isPointerHovering = true
                                        PointerEventType.Exit -> isPointerHovering = false
                                    }
                                }
                            }
                        }
                    }
                    .liquidGlassSurface(
                        shape = CircleShape,
                        fill = OpalPalette.LiquidDockFill,
                        rim = OpalPalette.LiquidGlassRim,
                        elevation = 20.dp,
                    )
                    .desktopHorizontalScroll(rememberScrollState())
                    .padding(horizontal = 11.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val gripLabel = stringResource(R.string.taskbar_fs_drag)
                val gripColor = OpalPalette.TextSecondary
                Canvas(Modifier.size(28.dp, 30.dp)
                    .semantics { contentDescription = gripLabel }
                    .pointerInput(viewportWidth, viewportHeight, expandedSize) {
                        detectDragGestures(
                            onDragStart = { dragging = true; initialReveal = false },
                            onDragEnd = { dragging = false },
                            onDragCancel = { dragging = false },
                        ) { change, amount ->
                            change.consume()
                            positionX = FullscreenPillPosition.move(positionX, amount.x, viewportWidth, expandedSize.width)
                            positionY = FullscreenPillPosition.move(positionY, amount.y, viewportHeight, expandedSize.height)
                        }
                    }) {
                    for (column in 0..1) for (row in 0..2) {
                        drawCircle(gripColor, radius = 1.5.dp.toPx(),
                            center = Offset(size.width / 2 + (column - .5f) * 5.dp.toPx(),
                                size.height / 2 + (row - 1) * 5.dp.toPx()))
                    }
                }
                val renderFsTrafficLights: @Composable () -> Unit = {
                    WindowTrafficLightCluster(
                        focused = true,
                        isFullscreen = true,
                        alwaysShowSymbols = true,
                        rightAligned = swapHeaderButtons,
                        onClose = {
                            isPointerHovering = false
                            expanded = false
                            onCloseWindow()
                        },
                        onMinimize = {
                            isPointerHovering = false
                            expanded = false
                            onMinimizeWindow()
                        },
                        onToggleFullscreen = {
                            isPointerHovering = false
                            expanded = false
                            onExitFullscreen()
                        },
                    )
                }
                if (!swapHeaderButtons) {
                    renderFsTrafficLights()
                    OpalTopPillDivider()
                }
                OpalText(
                    text = windowTitle,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = OpalPalette.TextPrimary,
                    maxLines = 1,
                    modifier = Modifier.widthIn(max = 128.dp),
                )
                OpalTopPillDivider()
                OpalTopPillIconButton(
                    glyph = ChromeGlyph.BACK,
                    contentDescription = stringResource(R.string.taskbar_fs_back),
                    onClick = onBack,
                )
                OpalTopPillChip(
                    label = stringResource(R.string.taskbar_fs_desktop),
                    glyph = ChromeGlyph.HOME_HOUSE,
                    tint = OpalPalette.AccentCyan,
                    active = true,
                    activeColor = OpalPalette.AccentCyan,
                    onClick = {
                        isPointerHovering = false
                        expanded = false
                        onReturnToDesktop()
                    },
                )
                if (onToggleSoftKeyboard != null) {
                    OpalTopPillIconButton(
                        glyph = ChromeGlyph.KEYBOARD,
                        contentDescription = stringResource(R.string.taskbar_fs_ime),
                        active = imeActive,
                        activeColor = OpalPalette.AccentBlue,
                        onClick = {
                            isPointerHovering = false
                            expanded = false
                            onToggleSoftKeyboard()
                        },
                    )
                }
                if (onOpenAppDpi != null) {
                    OpalTopPillChip(label = "DPI", onClick = {
                        isPointerHovering = false
                        expanded = false
                        onOpenAppDpi()
                    })
                }
                val rotateLabel = stringResource(R.string.taskbar_fs_rotate)
                val controlCenterLabel = stringResource(R.string.taskbar_cc_title)
                HeaderMoreButton(focused = true) { anchor ->
                    val actions = buildList {
                        if (onToggleOrientation != null) {
                            add(WindowHeaderAction(rotateLabel, icon = WindowMenuIcon.ROTATE) { expanded = false; onToggleOrientation() })
                        }
                        add(WindowHeaderAction(controlCenterLabel, icon = WindowMenuIcon.CONTROL_CENTER) { expanded = false; onOpenControlCenter() })
                    }
                    onOpenMoreMenu(anchor, actions)
                }
                OpalTopPillIconButton(
                    glyph = ChromeGlyph.CHEVRON_UP,
                    contentDescription = stringResource(R.string.taskbar_fs_collapse),
                    tint = OpalPalette.TextSecondary,
                    onClick = {
                        isPointerHovering = false
                        initialReveal = false
                        manualCollapseAtMs = SystemClock.uptimeMillis()
                        expanded = false
                    },
                )
                if (swapHeaderButtons) {
                    OpalTopPillDivider()
                    renderFsTrafficLights()
                }
            }
        }
    }
}
