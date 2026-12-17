package io.github.lengsukq.opaldesk.settings

import io.github.lengsukq.opaldesk.ui.packText

import io.github.lengsukq.opaldesk.ui.OpalShapes

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.key
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import io.github.lengsukq.opaldesk.protocol.CompositorGeometry
import io.github.lengsukq.opaldesk.ui.WindowTrafficLightCluster
import io.github.lengsukq.opaldesk.ui.DesktopMotionStyle
import io.github.lengsukq.opaldesk.ui.LocalDesktopChromeAppearance
import io.github.lengsukq.opaldesk.ui.desktopPanelEntrance
import io.github.lengsukq.opaldesk.ui.desktopPanelZoom
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.layout.onGloballyPositioned
import io.github.lengsukq.opaldesk.ui.SettingSearchViewport
import io.github.lengsukq.opaldesk.ui.LocalSettingSearchViewport
import androidx.compose.foundation.shape.RoundedCornerShape
import io.github.lengsukq.opaldesk.ui.desktopVerticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.compositor.WorkspaceUiState
import io.github.lengsukq.opaldesk.notifications.OpalNotificationStore
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.ui.LocalOpalColors
import io.github.lengsukq.opaldesk.ui.OpalButton
import io.github.lengsukq.opaldesk.ui.OpalGlyphIcon
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.LocalSettingSearchTarget
import io.github.lengsukq.opaldesk.ui.SettingSearchTarget
import io.github.lengsukq.opaldesk.ui.liquidGlassSurface

/**
 * Standalone adaptive DeX Settings overlay for Phone (< 520.dp), Tablet (520..719.dp),
 * and PC / External Monitor (>= 720.dp) built exclusively on Compose Foundation + OpalPrimitives.
 */
@Composable
internal fun DexSettingsOverlay(
    bridge: BridgeClient,
    uiState: WorkspaceUiState,
    initialCategory: DexSettingsCategory = DexSettingsCategory.APPEARANCE,
    onPickCustomWallpaper: () -> Unit,
    onOpenWidgetStore: () -> Unit,
    onToggleWidgetEdit: () -> Unit,
    onOpenKeyBindings: () -> Unit,
    onOpenFaq: () -> Unit,
    onUploadLogs: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val languagePref by AppPrefs.languagePrefFlow.collectAsState()
    val isZh = remember(languagePref) { isDexSettingsZh(languagePref) }

    var selectedCategory by remember(initialCategory) { mutableStateOf(initialCategory) }
    var searchQuery by remember { mutableStateOf("") }
    var personalization by remember(ctx) { mutableStateOf(DexSettingsPersonalizationStore.read(ctx)) }
    var editingPersonalization by remember { mutableStateOf(false) }
    val customCategoryOrder = personalization.categories != DexSettingsPersonalizationPolicy.defaultCategories
    fun savePersonalization(value: DexSettingsPersonalization) {
        personalization = value
        DexSettingsPersonalizationStore.write(ctx, value)
    }
    var searchTarget by remember { mutableStateOf<SettingSearchTarget?>(null) }
    var searchSequence by remember { mutableStateOf(0L) }
    var phoneInDetail by remember(initialCategory) { mutableStateOf(initialCategory != DexSettingsCategory.APPEARANCE) }
    val swapHeaderButtons by AppPrefs.swapWindowHeaderButtonsFlow.collectAsState()
    var maximized by remember { mutableStateOf(false) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current

    val daemonStatus by bridge.statusFlow.collectAsState()
    val searchResults = remember(searchQuery, daemonStatus.connected) {
        DexSettingsSearchIndex.destinations(searchQuery, daemonStatus.connected)
    }
    val filteredCategories = remember(searchQuery, searchResults, personalization.categories) {
        val matches = filterDexSettingsCategories(searchQuery)
        personalization.categories.filter { category ->
            category in matches && searchResults.none { it.category == category }
        }
    }
    val disclosures = remember(isZh) { DexSettingsDisclosures(isZh) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    fun selectResult(result: SettingId) {
        focusManager.clearFocus()
        val destination = result.anchor
        disclosures.reveal(destination)
        selectedCategory = destination.category
        searchSequence += 1L
        searchTarget = SettingSearchTarget(destination, searchSequence)
        phoneInDetail = true
    }

    fun openBarIcons() {
        searchQuery = ""
        selectResult(SettingId.BAR_APPEARANCE)
    }

    fun openCategory(category: DexSettingsCategory) {
        focusManager.clearFocus()
        selectedCategory = category
        searchTarget = null
        phoneInDetail = true
    }

    LaunchedEffect(Unit) {
        AppPrefs.hydrateFlows(ctx)
        ProfileConfigStore.hydrate(ctx)
        OpalNotificationStore.refreshAccessState(ctx)
        if (bridge.statusFlow.value.connected) {
            bridge.refreshDexImeStateAsync()
        }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val desktopLayout = computeDexSettingsLayoutMode(maxWidth.value)
        val normalWidth = when (desktopLayout) {
            DexSettingsLayoutMode.EXPANDED_PC -> (maxWidth * 0.84f).coerceAtMost(980.dp)
            DexSettingsLayoutMode.MEDIUM_TABLET -> (maxWidth * 0.94f).coerceAtMost(700.dp)
            DexSettingsLayoutMode.COMPACT_PHONE -> maxWidth
        }
        val normalHeight = (maxHeight * 0.88f).coerceAtMost(680.dp)
        val windowWidth = if (maximized) maxWidth else normalWidth
        val windowHeight = if (maximized) maxHeight else normalHeight
        val layoutMode = computeDexSettingsLayoutMode(windowWidth.value / density.fontScale.coerceAtLeast(1f))
        val compact = layoutMode == DexSettingsLayoutMode.COMPACT_PHONE
        val navigateBack: () -> Unit = {
            when {
                editingPersonalization -> editingPersonalization = false
                compact && phoneInDetail -> {
                    phoneInDetail = false
                    searchTarget = null
                }
                searchQuery.isNotEmpty() -> {
                    searchQuery = ""
                    searchTarget = null
                }
                else -> onDismiss()
            }
        }
        if (uiState.dexSettingsFocused && LocalOnBackPressedDispatcherOwner.current != null) {
            BackHandler(onBack = navigateBack)
        }
        val outerShape = if (maximized) OpalShapes.compact else OpalShapes.panel
        val limitX = with(density) { ((maxWidth - normalWidth) / 2f).toPx() }.coerceAtLeast(0f)
        val limitY = with(density) { ((maxHeight - normalHeight) / 2f).toPx() }.coerceAtLeast(0f)
        val floatingOffset = {
            IntOffset(
                dragOffset.x.coerceIn(-limitX, limitX).roundToInt(),
                dragOffset.y.coerceIn(-limitY, limitY).roundToInt(),
            )
        }
        val containerModifier = Modifier
            .onPreviewKeyEvent { event ->
                if (uiState.dexSettingsFocused && event.key == Key.Escape) {
                    if (event.type == KeyEventType.KeyUp) navigateBack()
                    true
                } else false
            }
            .offset { if (maximized) IntOffset.Zero else floatingOffset() }
            .width(windowWidth)
            .height(windowHeight)
            .desktopPanelZoom(maximized, normalWidth / maxWidth, normalHeight / maxHeight, floatingOffset)
            .desktopPanelEntrance()

        Column(
            modifier = containerModifier
                .liquidGlassSurface(
                    shape = outerShape,
                    fill = OpalPalette.SolidPopoverFill,
                    rim = OpalPalette.LiquidGlassRim,
                    elevation = if (maximized) 0.dp else 24.dp,
                    borderWidth = 0.9.dp,
                )
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        uiState.dexSettingsFocused = true
                    }
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(CompositorGeometry.HEADER_HEIGHT_DP.dp + 8.dp)
                    .background(if (uiState.dexSettingsFocused) OpalPalette.GlassHeaderFocused else OpalPalette.GlassHeaderUnfocused)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 72.dp)
                        .pointerInput(maximized, limitX, limitY) {
                            detectDragGestures { change, amount ->
                                if (!maximized) {
                                    change.consume()
                                    dragOffset = Offset(
                                        (dragOffset.x + amount.x).coerceIn(-limitX, limitX),
                                        (dragOffset.y + amount.y).coerceIn(-limitY, limitY),
                                    )
                                }
                            }
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OpalGlyphIcon(glyph = ChromeGlyph.CONTROL_CENTER, tint = OpalPalette.TextSecondary, size = 14.dp)
                    Spacer(Modifier.width(7.dp))
                    OpalText(text = packText("ui.dex_settings_app.dex_settings.86582beb", "DeX Settings", "DeX 设置", isZh),
                        fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                WindowTrafficLightCluster(
                    focused = uiState.dexSettingsFocused,
                    isFullscreen = maximized,
                    rightAligned = swapHeaderButtons,
                    modifier = Modifier.align(if (swapHeaderButtons) Alignment.CenterEnd else Alignment.CenterStart),
                    onClose = onDismiss,
                    onMinimize = { uiState.minimizeDexSettings(selectedCategory) },
                    onToggleFullscreen = { maximized = !maximized },
                )
            }
            Box(Modifier.fillMaxWidth().height(0.8.dp).background(OpalPalette.DividerColor))
            val quickLinks: @Composable () -> Unit = {
                if (searchQuery.isBlank()) DexSettingsQuickLinks(
                    personalization = personalization, isZh = isZh, connected = daemonStatus.connected,
                    onEdit = { focusManager.clearFocus(); editingPersonalization = true },
                    onOpen = ::selectResult,
                )
            }
            val detail: @Composable ColumnScope.(DexSettingsCategory) -> Unit = { page ->
                CompositionLocalProvider(
                    LocalSettingSearchTarget provides searchTarget.takeIf { page == selectedCategory },
                    LocalDexSettingsDisclosures provides disclosures,
                ) {
                    DexSettingsCategoryContent(
                        category = page,
                        bridge = bridge,
                        uiState = uiState,
                        isZh = isZh,
                        onPickCustomWallpaper = onPickCustomWallpaper,
                        onOpenWidgetStore = onOpenWidgetStore,
                        onToggleWidgetEdit = onToggleWidgetEdit,
                        onOpenKeyBindings = onOpenKeyBindings,
                        onOpenFaq = onOpenFaq,
                        onOpenBarIcons = ::openBarIcons,
                        onSelectSetting = ::selectResult,
                        onUploadLogs = onUploadLogs,
                        onDismiss = onDismiss,
                    )
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (editingPersonalization) {
                    DexSettingsPersonalizationEditor(personalization, isZh, daemonStatus.connected,
                        ::savePersonalization, onDone = { editingPersonalization = false })
                } else when (layoutMode) {
                    DexSettingsLayoutMode.EXPANDED_PC,
                    DexSettingsLayoutMode.MEDIUM_TABLET,
                    -> {
                        val sidebarWidth = if (layoutMode == DexSettingsLayoutMode.EXPANDED_PC) 214.dp else 172.dp
                        DexSettingsDualPaneLayout(
                            sidebarWidth = sidebarWidth,
                            isZh = isZh,
                            searchQuery = searchQuery,
                            onSearchChange = { searchQuery = it; searchTarget = null },
                            searchResults = searchResults,
                            onSelectResult = ::selectResult,
                            categories = filteredCategories,
                            customCategoryOrder = customCategoryOrder,
                            quickLinks = quickLinks,
                            selectedCategory = selectedCategory,
                            onSelectCategory = ::openCategory,
                            detailContent = detail,
                        )
                    }

                    DexSettingsLayoutMode.COMPACT_PHONE -> {
                        DexSettingsPhoneLayout(
                            isZh = isZh,
                            inDetail = phoneInDetail,
                            searchQuery = searchQuery,
                            onSearchChange = { searchQuery = it; searchTarget = null },
                            searchResults = searchResults,
                            onSelectResult = ::selectResult,
                            categories = filteredCategories,
                            customCategoryOrder = customCategoryOrder,
                            quickLinks = quickLinks,
                            selectedCategory = selectedCategory,
                            onOpenCategory = ::openCategory,
                            onBackToList = navigateBack,
                            detailContent = detail,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DexSettingsDualPaneLayout(
    sidebarWidth: Dp,
    isZh: Boolean,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    searchResults: List<SettingId>,
    onSelectResult: (SettingId) -> Unit,
    categories: List<DexSettingsCategory>,
    customCategoryOrder: Boolean,
    quickLinks: @Composable () -> Unit,
    selectedCategory: DexSettingsCategory,
    onSelectCategory: (DexSettingsCategory) -> Unit,
    detailContent: @Composable ColumnScope.(DexSettingsCategory) -> Unit,
) {
    val colors = LocalOpalColors.current
    val sidebarBg = if (colors.isDark) Color(0x30121723) else Color(0x77EEF1F6)
    val navScroll = rememberScrollState()
    LaunchedEffect(searchQuery) { navScroll.scrollTo(0) }
    Row(modifier = Modifier.fillMaxSize()) {
        // Left frosted glass navigation sidebar
        Column(
            modifier = Modifier
                .width(sidebarWidth)
                .fillMaxHeight()
                .background(sidebarBg)
                .padding(horizontal = 10.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingsSearchField(searchQuery, onSearchChange, isZh)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .desktopVerticalScroll(navScroll),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                quickLinks()
                DexSettingResultList(searchResults, isZh, onSelectResult)
                if (categories.isEmpty() && searchResults.isEmpty()) {
                    OpalText(
                        text = packText("ui.dex_settings_app.no_matching_settings.c0860de4", "No matching settings", "未找到匹配设置", isZh),
                        fontSize = 12.sp,
                        color = OpalPalette.TextMuted,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                    )
                } else {
                    settingsNavigationGroups(categories, isZh, customCategoryOrder).forEach { (heading, entries) ->
                        OpalText(heading, fontSize = 10.sp, color = OpalPalette.TextMuted,
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 9.dp, top = 9.dp, bottom = 3.dp))
                        entries.forEach { cat ->
                            SettingsNavRow(cat, isZh, cat == selectedCategory, compact = true) { onSelectCategory(cat) }
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .width(0.8.dp)
                .fillMaxHeight()
                .background(OpalPalette.DividerColor),
        )

        // Right scrollable detail content pane
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(horizontal = 18.dp, vertical = 14.dp),
        ) {
            val appearance = LocalDesktopChromeAppearance.current
            val scrolls = DexSettingsCategory.entries.map { rememberScrollState() }
            AnimatedContent(
                targetState = selectedCategory,
                transitionSpec = {
                    fadeIn(DesktopMotionStyle.PANEL_ENTER.spec(appearance)) togetherWith
                        fadeOut(DesktopMotionStyle.HANDOFF.spec(appearance))
                },
                modifier = Modifier.fillMaxSize(),
                label = "settingsPage",
            ) { page ->
                val detailScroll = scrolls[page.ordinal]
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsPageHeader(page, isZh)
                    SettingsDetailPane(detailScroll, 14.dp) { detailContent(page) }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.SettingsDetailPane(
    scroll: ScrollState,
    spacing: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val viewport = remember(scroll) { SettingSearchViewport(scroll) }
    Box(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { viewport.bounds = it }) {
        CompositionLocalProvider(LocalSettingSearchViewport provides viewport) {
            Column(
                modifier = Modifier.fillMaxSize().desktopVerticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(spacing),
                content = content,
            )
        }
    }
}

@Composable
private fun DexSettingsPhoneLayout(
    isZh: Boolean,
    inDetail: Boolean,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    searchResults: List<SettingId>,
    onSelectResult: (SettingId) -> Unit,
    categories: List<DexSettingsCategory>,
    customCategoryOrder: Boolean,
    quickLinks: @Composable () -> Unit,
    selectedCategory: DexSettingsCategory,
    onOpenCategory: (DexSettingsCategory) -> Unit,
    onBackToList: () -> Unit,
    detailContent: @Composable ColumnScope.(DexSettingsCategory) -> Unit,
) {
    val listScroll = rememberScrollState()
    LaunchedEffect(searchQuery) { listScroll.scrollTo(0) }
    val detailScroll = DexSettingsCategory.entries.map { rememberScrollState() }[selectedCategory.ordinal]

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 14.dp),
    ) {
        if (!inDetail) {
            Column(Modifier.fillMaxSize().desktopPanelEntrance(travelDp = 4f)) {
                SettingsSearchField(searchQuery, onSearchChange, isZh)
                Spacer(Modifier.height(12.dp))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .desktopVerticalScroll(listScroll),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    quickLinks()
                    DexSettingResultList(searchResults, isZh, onSelectResult)
                    if (categories.isEmpty() && searchResults.isEmpty()) {
                        OpalText(
                            text = packText("ui.dex_settings_app.no_matching_settings_found.aff0ed1b", "No matching settings found", "未找到匹配设置，试试其他关键词", isZh),
                            fontSize = 13.sp,
                            color = OpalPalette.TextMuted,
                            modifier = Modifier.padding(vertical = 20.dp),
                        )
                    } else {
                        settingsNavigationGroups(categories, isZh, customCategoryOrder).forEach { (heading, entries) ->
                            OpalText(heading, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                                color = OpalPalette.TextMuted, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(OpalPalette.GlassSurface)) {
                                entries.forEachIndexed { index, cat ->
                                    if (index > 0) Box(Modifier.padding(start = 54.dp, end = 12.dp)) { DexSettingsDivider() }
                                    SettingsNavRow(cat, isZh, false, compact = false) { onOpenCategory(cat) }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize().desktopPanelEntrance(travelDp = 4f)) {
                SettingsPageHeader(selectedCategory, isZh, onBack = onBackToList)
                Spacer(Modifier.height(10.dp))
                SettingsDetailPane(detailScroll, 12.dp) { detailContent(selectedCategory) }
            }
        }
    }
}

@Composable
private fun DexSettingsCategoryContent(
    category: DexSettingsCategory,
    bridge: BridgeClient,
    uiState: WorkspaceUiState,
    isZh: Boolean,
    onPickCustomWallpaper: () -> Unit,
    onOpenWidgetStore: () -> Unit,
    onToggleWidgetEdit: () -> Unit,
    onOpenKeyBindings: () -> Unit,
    onOpenFaq: () -> Unit,
    onOpenBarIcons: () -> Unit,
    onSelectSetting: (SettingId) -> Unit,
    onUploadLogs: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (category) {
        DexSettingsCategory.APPEARANCE -> DexAppearanceSettingsSection(
            bridge = bridge,
            uiState = uiState,
            isZh = isZh,
            onOpenWidgetStore = onOpenWidgetStore,
            onToggleWidgetEdit = onToggleWidgetEdit,
            onDismiss = onDismiss,
        )
        DexSettingsCategory.THEME -> DexThemeCenter(isZh, uiState, onPickCustomWallpaper, onOpenBarIcons)
        DexSettingsCategory.ABOUT -> DexAboutSettingsSection()
        DexSettingsCategory.PLUGINS -> {
            val status by bridge.statusFlow.collectAsState()
            io.github.lengsukq.opaldesk.ui.ExtensionCenter(status.connected, isZh,
                onOpenMoonlightLab = { onSelectSetting(SettingId.MOONLIGHT) },
                onOpenWidgets = { onDismiss(); onOpenWidgetStore() })
        }
        DexSettingsCategory.LABS -> DexLabsSettingsSection(bridge, isZh, onSelectSetting)
        DexSettingsCategory.DOCK -> DexDockSettingsSection(uiState, isZh)
        DexSettingsCategory.DISPLAY_CAST -> DexDisplayCastSettingsSection(
            bridge = bridge, isZh = isZh, onOpenLabs = { onSelectSetting(SettingId.PREFER_AV1) },
        )
        DexSettingsCategory.AUDIO -> DexAudioSettingsSection(isZh)
        DexSettingsCategory.INPUT_IME -> DexInputImeSettingsSection(
            bridge = bridge,
            isZh = isZh,
            onOpenKeyBindings = onOpenKeyBindings,
            onOpenExperiment = onSelectSetting,
            onDismiss = onDismiss,
        )
        DexSettingsCategory.WINDOWS -> DexWindowsSettingsSection(
            bridge = bridge,
            uiState = uiState,
            isZh = isZh,
        )
        DexSettingsCategory.SYSTEM_DIAG -> DexSystemDiagSettingsSection(
            bridge = bridge,
            isZh = isZh,
            onOpenFaq = onOpenFaq,
            onUploadLogs = onUploadLogs,
            onDismiss = onDismiss,
        )
    }
}
