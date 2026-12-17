package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object WindowTitlePolicy {
    fun resolve(pkg: String, reported: String, catalogLabel: String?): String =
        catalogLabel?.trim()?.takeIf { it.isNotEmpty() && it != pkg }
            ?: reported.trim().takeIf { it.isNotEmpty() }
            ?: pkg
}

@Composable
internal fun rememberWindowAppTitle(window: CompositorWindow, catalogLabel: String? = null): String {
    val ctx = LocalContext.current
    val preferred = WindowTitlePolicy.resolve(window.pkg, window.title, catalogLabel)
    var resolved by remember(window.appKey, preferred) { mutableStateOf(preferred) }
    LaunchedEffect(window.appKey, preferred) {
        if (preferred != window.pkg) return@LaunchedEffect
        val label = withContext(Dispatchers.IO) {
            val entry = AppCatalogRepository.loadLaunchableApps(ctx).firstOrNull { it.appKey == window.appKey }
            entry?.label?.takeIf { it.isNotBlank() && it != window.pkg } ?: if (window.userId == 0) runCatching {
                val pm = ctx.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(window.pkg, 0)).toString()
            }.getOrNull() else null
        }
        resolved = WindowTitlePolicy.resolve(window.pkg, preferred, label)
    }
    return resolved
}
