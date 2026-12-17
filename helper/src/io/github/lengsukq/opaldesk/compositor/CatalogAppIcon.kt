package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext

// One collector per workspace. Standalone console panels can also render outside its provider.
internal val LocalAppCatalogRevision = compositionLocalOf<Long?> { null }

/** Identical launcher metadata does not imply an identical icon after an APK update. */
@Composable
internal fun rememberCatalogAppIcon(pkg: String, userId: Int = 0, profileType: String = ""): ImageBitmap? {
    if (pkg.isBlank()) return null
    val ctx = LocalContext.current
    val revision = LocalAppCatalogRevision.current ?: AppCatalogRepository.revision.collectAsState().value
    val icon = remember(pkg, userId, profileType, revision) {
        mutableStateOf(AppCatalogRepository.getCachedIcon(pkg, userId))
    }
    if (icon.value == null) {
        LaunchedEffect(ctx, icon) {
            val loaded = AppCatalogRepository.loadAppIconAsync(ctx, pkg, userId, profileType)
            if (AppCatalogRepository.revision.value == revision) icon.value = loaded
        }
    }
    return icon.value
}
