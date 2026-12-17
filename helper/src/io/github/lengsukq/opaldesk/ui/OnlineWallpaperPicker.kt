package io.github.lengsukq.opaldesk.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes
import io.github.lengsukq.opaldesk.ui.packStringResource as text
import io.github.lengsukq.opaldesk.wallpaper.OnlineWallpaper
import io.github.lengsukq.opaldesk.wallpaper.OnlineWallpaperStore
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Browsing doesn't mutate settings. The caller commits the verified local file to its own slot. */
@Composable
internal fun OnlineWallpaperPicker(onDismiss: () -> Unit, onPicked: (String) -> Unit, currentId: String? = null) {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { OnlineWallpaperStore(context) }
    val prefs = remember(context) { context.getSharedPreferences("online-wallpaper", Context.MODE_PRIVATE) }
    var route by remember { mutableStateOf(prefs.getString("route", null) ?: GitHubDownloadRoutes.DIRECT) }
    var detail by remember { mutableStateOf<OnlineWallpaper?>(null) }
    var routesOpen by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf<Job?>(null) }
    fun back() {
        when {
            downloading != null -> {
                downloading?.cancel()
                downloading = null
            }
            routesOpen -> routesOpen = false
            detail != null -> detail = null
            else -> onDismiss()
        }
    }

    OpalPortalDialog("online-wallpapers", onDismissRequest = ::back) {
        val routeValid = GitHubDownloadRoutes.wallpaperRoutes.any { it.id == route }
        val active = if (routeValid) route else GitHubDownloadRoutes.DIRECT
        val downloaded by produceState(emptySet<OnlineWallpaper>(), store, detail) { value = store.downloaded() }
        val scroll = rememberLazyGridState()
        Box(
            Modifier.fillMaxSize().background(OpalPalette.ScrimColor)
                .pointerInput(Unit) { detectTapGestures { } }.padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.sizeIn(maxWidth = 780.dp, maxHeight = 610.dp).fillMaxSize()
                    .liquidGlassSurface(OpalShapes.panel, fill = OpalPalette.LiquidPopoverFill, borderWidth = .7.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val selected = detail
                GalleryHeader(
                    selected, active, routesOpen, downloading != null, ::back,
                    onRoute = { routesOpen = !routesOpen },
                )
                if (!routeValid) OpalText(text(R.string.online_wallpaper_route_changed), fontSize = 12.sp)
                if (routesOpen && downloading == null) WallpaperRoutePicker(
                    routeId = active,
                    onSelect = {
                        if (GitHubDownloadRoutes.wallpaperRoutes.any { item -> item.id == it }) {
                            route = it
                            prefs.edit().putString("route", it).apply()
                            routesOpen = false
                        }
                    },
                )
                if (selected == null) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(142.dp), state = scroll, modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(OnlineWallpaper.entries, key = { it.id }) { item ->
                            val current = currentId == item.id && item in downloaded
                            val card = Modifier.fillMaxWidth().aspectRatio(1.55f)
                                .clip(OpalShapes.control).semantics { this.selected = current }
                                .desktopMotionClick { detail = item; routesOpen = false }
                            GalleryPreview(store, item, active, item in downloaded, card, showCaption = true, current = current)
                        }
                    }
                    OpalText(text(R.string.online_wallpaper_note), color = OpalPalette.TextSecondary, fontSize = 12.sp)
                } else {
                    GalleryDetail(
                        store, selected, active, selected in downloaded, downloading != null,
                        onJob = { job ->
                            if (job != null && downloading != null) {
                                job.cancel()
                            } else {
                                downloading = job
                                routesOpen = false
                                job?.start()
                            }
                        }, onPicked = onPicked,
                    )
                }
            }
        }
    }
}

@Composable
private fun GalleryHeader(
    item: OnlineWallpaper?, route: String, routesOpen: Boolean, busy: Boolean, onBack: () -> Unit, onRoute: () -> Unit,
) {
    val routeLabel = if (route == GitHubDownloadRoutes.DIRECT) R.string.online_wallpaper_direct else R.string.online_wallpaper_proxy
    val exit = when {
        busy -> R.string.online_wallpaper_cancel
        item != null -> R.string.online_wallpaper_back
        else -> R.string.online_wallpaper_close
    }
    Row(
        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OpalText(
            text(item?.title ?: R.string.online_wallpaper_gallery),
            Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2,
        )
        if (!busy) GalleryIcon(
            ChromeGlyph.SETTINGS, text(R.string.online_wallpaper_route, text(routeLabel)), routesOpen, onRoute,
        )
        val glyph = if (item != null && !busy) ChromeGlyph.BACK else ChromeGlyph.CLOSE
        GalleryIcon(glyph, text(exit), false, onBack)
    }
}

@Composable
private fun GalleryIcon(glyph: ChromeGlyph, label: String, active: Boolean, action: () -> Unit) {
    val tint = if (active) OpalPalette.AccentBlue else OpalPalette.TextPrimary
    Box(
        Modifier.size(44.dp).clip(OpalShapes.capsule).semantics { contentDescription = label }
            .desktopMotionClick(onClick = action),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(36.dp).background(tint.copy(alpha = if (active) .15f else .055f), OpalShapes.capsule),
            contentAlignment = Alignment.Center,
        ) { OpalGlyphIcon(glyph, tint, size = 17.dp) }
    }
}

@Composable
private fun ColumnScope.GalleryDetail(
    store: OnlineWallpaperStore,
    item: OnlineWallpaper,
    route: String,
    saved: Boolean,
    busy: Boolean,
    onJob: (Job?) -> Unit,
    onPicked: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val deliver by rememberUpdatedState(onPicked)
    var error by remember(item, route) { mutableIntStateOf(0) }
    val original = item.original
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val preview = Modifier.widthIn(max = 500.dp).fillMaxWidth()
            .aspectRatio(original.width.toFloat() / original.height).clip(OpalShapes.card)
        GalleryPreview(store, item, route, saved, preview, showCaption = false)
        OpalText(
            text(R.string.online_wallpaper_pixels, original.width, original.height, original.bytes / 1_000_000.0),
            fontWeight = FontWeight.Medium,
        )
        OpalText(item.credit + " · " + text(R.string.online_wallpaper_license), color = OpalPalette.TextSecondary, fontSize = 13.sp)
        OpalText(
            text(R.string.online_wallpaper_source),
            modifier = Modifier.desktopMotionClick {
                try {
                    uriHandler.openUri(item.source)
                } catch (_: RuntimeException) {
                    error = R.string.online_wallpaper_unsuitable
                }
            }.padding(10.dp),
            color = OpalPalette.AccentBlue,
        )
    }
    if (error != 0) OpalText(text(error), color = OpalPalette.AccentDanger, fontSize = 12.sp)
    val action = when {
        busy -> R.string.online_wallpaper_downloading
        saved -> R.string.online_wallpaper_use
        else -> R.string.online_wallpaper_download
    }
    OpalButton(text(action), onClick = {
        if (!busy) {
            error = 0
            onJob(scope.launch(start = CoroutineStart.LAZY) {
                val path = store.select(item, route)
                ensureActive()
                onJob(null)
                if (path != null) deliver(path) else error = R.string.online_wallpaper_error
            })
        }
    }, modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 340.dp).fillMaxWidth()
        .heightIn(min = 46.dp), enabled = !busy)
}

@Composable
private fun GalleryPreview(
    store: OnlineWallpaperStore,
    item: OnlineWallpaper,
    route: String,
    saved: Boolean,
    modifier: Modifier,
    showCaption: Boolean,
    current: Boolean = false,
) {
    var retry by remember(item) { mutableIntStateOf(0) }
    var loaded by remember(item, route, retry) { mutableStateOf(false) }
    var bitmap by remember(item, route, retry) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(item, route, retry) {
        bitmap = store.preview(item, route)?.asImageBitmap()
        loaded = true
    }
    val fallback = remember(item) { wallpaperPlaceholder(item) }
    Box(modifier.background(fallback), contentAlignment = Alignment.Center) {
        val image = bitmap
        if (image != null) {
            Image(image, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        } else if (loaded) {
            OpalText(
                text(R.string.online_wallpaper_retry),
                Modifier.clip(OpalShapes.capsule).background(Color.Black.copy(alpha = .35f))
                    .desktopMotionClick { retry++ }.padding(horizontal = 14.dp, vertical = 8.dp),
                color = Color.White, fontSize = 13.sp,
            )
        } else {
            OpalText(text(R.string.online_wallpaper_loading), color = Color.White, fontSize = 12.sp)
        }
        if (showCaption) {
            val gradient = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .68f)))
            OpalText(
                text(item.title),
                Modifier.align(Alignment.BottomStart).fillMaxWidth().background(gradient)
                    .padding(start = 10.dp, top = 16.dp, bottom = 8.dp, end = 8.dp),
                color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
            )
        }
        if (current) {
            val accent = OpalPalette.AccentBlue
            Canvas(Modifier.align(Alignment.TopEnd).padding(8.dp).size(21.dp)) {
                drawCircle(Color.White)
                drawCircle(accent, radius = size.width * .44f)
                val mid = Offset(size.width * .43f, size.height * .64f)
                drawLine(Color.White, Offset(size.width * .27f, size.height * .48f), mid, 1.8.dp.toPx(), StrokeCap.Round)
                drawLine(Color.White, mid, Offset(size.width * .74f, size.height * .34f), 1.8.dp.toPx(), StrokeCap.Round)
            }
        } else if (saved) OpalText(
            text(R.string.online_wallpaper_downloaded),
            Modifier.align(Alignment.TopEnd).padding(8.dp).background(Color.Black.copy(alpha = .5f), OpalShapes.capsule)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium,
        )
    }
}

// Lightweight palette cues while the grid is offline; never load a fallback photograph from disk.
private fun wallpaperPlaceholder(item: OnlineWallpaper): Brush {
    val horizon = when (item) {
        OnlineWallpaper.MEDANO, OnlineWallpaper.BALANCED_ROCK, OnlineWallpaper.HOWE_RIDGE -> Color(0xFFBC7564)
        OnlineWallpaper.DENALI, OnlineWallpaper.BOREAL -> Color(0xFF258674)
        OnlineWallpaper.PEBBLE_CREEK, OnlineWallpaper.SMOKIES -> Color(0xFF768DA8)
        OnlineWallpaper.SUNBEAM, OnlineWallpaper.TATOOSH -> Color(0xFF6A8A65)
        else -> Color(0xFF5191A6)
    }
    return Brush.linearGradient(listOf(horizon, Color(0xFF172839)))
}
