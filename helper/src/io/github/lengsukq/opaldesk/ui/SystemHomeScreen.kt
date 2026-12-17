package io.github.lengsukq.opaldesk.ui

import android.content.ComponentName
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.compositor.AppCatalogRepository
import io.github.lengsukq.opaldesk.compositor.InstalledAppEntry
import io.github.lengsukq.opaldesk.compositor.LocalAppCatalogRevision
import io.github.lengsukq.opaldesk.compositor.rememberCatalogAppIcon
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Always expose recovery actions, even if application discovery or engine connection fails. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SystemHomeScreen(
    notice: Int, onEnter: () -> Unit, onConsole: () -> Unit, onConfigure: () -> Unit,
    onChangeHome: () -> Unit, onOpenApp: (ComponentName) -> Unit,
) {
    val ctx = LocalContext.current
    val wallpaper by AppPrefs.wallpaperPresetFlow.collectAsState()
    val revision by AppCatalogRepository.revision.collectAsState()
    var retry by remember { mutableIntStateOf(0) }
    var apps by remember(revision, retry) { mutableStateOf<List<InstalledAppEntry>?>(null) }
    val checking = notice == R.string.system_home_checking
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    LaunchedEffect(revision, retry, checking, lifecycle) {
        if (lifecycle != Lifecycle.State.RESUMED || apps != null) return@LaunchedEffect
        // Skip the common fast handoff, but keep the launcher usable even with a stalled engine.
        if (checking) delay(250)
        apps = try {
            // Only same-profile launchers can be opened with an ordinary unprivileged launcher Intent.
            AppCatalogRepository.loadDeviceLaunchers(ctx, forceReload = retry > 0).filter { it.activityClass.isNotBlank() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: RuntimeException) {
            OpalLogStore.w("SystemHome", "Failed to load local launchers", error)
            emptyList()
        }
    }
    HostConsoleBackdrop(wallpaper) {
        CompositionLocalProvider(LocalAppCatalogRevision provides revision) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(76.dp),
                modifier = Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing)
                    .widthIn(max = 840.dp).fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    MacGlassSectionCard {
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OpalText("OpalDesk", Modifier.align(Alignment.CenterVertically).padding(end = 8.dp),
                                fontSize = 23.sp, fontWeight = FontWeight.Bold)
                            HostSessionAction(stringResource(R.string.system_home_configure), onConfigure)
                        }
                        if (notice != 0) OpalText(stringResource(notice), Modifier.padding(top = 8.dp),
                            color = OpalPalette.TextSecondary, fontSize = 13.sp)
                        Spacer(Modifier.height(12.dp))
                        if (!checking) {
                            val label = if (notice == R.string.system_home_inactive) R.string.system_home_activate
                                else R.string.system_home_enter
                            HostSessionLauncher(stringResource(label), ChromeGlyph.HOME_DESKTOP, onEnter, Modifier.fillMaxWidth())
                            Spacer(Modifier.height(8.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HostSessionAction(stringResource(R.string.system_home_console), onConsole, Modifier.weight(1f))
                            HostSessionAction(stringResource(R.string.system_home_change), onChangeHome, Modifier.weight(1f))
                        }
                    }
                }
                if (!apps.isNullOrEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        ConsoleSectionTitle(stringResource(R.string.system_home_all_apps))
                    }
                } else if (apps != null) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        SettingsLink(ChromeGlyph.RELOAD, stringResource(R.string.common_retry),
                            stringResource(R.string.system_home_list_error)) { retry++ }
                    }
                }
                items(apps.orEmpty(), key = { it.appKey }) { app ->
                    Column(
                        Modifier.clip(OpalShapes.control).clickable(role = Role.Button) {
                            onOpenApp(ComponentName(app.pkg, app.activityClass))
                        }.padding(4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        val icon = rememberCatalogAppIcon(app.pkg)
                        if (icon != null) DesktopStyledAppIcon(icon, null, Modifier.size(48.dp))
                        else OpalGlyphIcon(ChromeGlyph.APPS_GRID, OpalPalette.TextSecondary, 48.dp)
                        OpalText(app.label, fontSize = 12.sp, textAlign = TextAlign.Center, maxLines = 2)
                    }
                }
            }
        }
    }
}
