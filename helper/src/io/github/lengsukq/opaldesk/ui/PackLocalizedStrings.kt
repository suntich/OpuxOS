package io.github.lengsukq.opaldesk.ui

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import io.github.lengsukq.opaldesk.l10n.AndroidLanguageSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.lengsukq.opaldesk.l10n.AndroidPackLocale

@Composable
fun packStringResource(@StringRes id: Int, vararg args: Any): String {
    val language = AndroidPackLocale.current() ?: return if (args.isEmpty()) stringResource(id) else stringResource(id, *args)
    val snapshot = HostLanguagePresentation.snapshot() ?: language.state.collectAsState().value
    val resources = LocalContext.current.resources
    return if (args.isEmpty()) remember(id, snapshot, resources, LocalConfiguration.current) {
        language.resource(id, resources, args, snapshot)
    } else language.resource(id, resources, args, snapshot)
}

@Composable
internal fun packPluralStringResource(@PluralsRes id: Int, quantity: Int, vararg args: Any): String {
    val language = AndroidPackLocale.current()
        ?: return if (args.isEmpty()) pluralStringResource(id, quantity) else pluralStringResource(id, quantity, *args)
    val snapshot = HostLanguagePresentation.snapshot() ?: language.state.collectAsState().value
    return language.resource(id, LocalContext.current.resources, args, snapshot, quantity)
}

/** Reading this state is cheap outside Compose and automatically tracked while drawing a host screen. */
internal object HostLanguagePresentation {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val current = mutableStateOf<AndroidLanguageSnapshot?>(null)

    fun observe(language: AndroidPackLocale) {
        scope.launch { language.state.collect { current.value = it } }
    }

    fun snapshot(): AndroidLanguageSnapshot? = current.value
}

internal fun packText(
    key: String,
    english: String,
    chinese: String,
    isChinese: Boolean,
    values: Map<String, Any> = emptyMap(),
): String {
    val snapshot = HostLanguagePresentation.snapshot()
    val language = AndroidPackLocale.current()
    return if (snapshot != null && language != null)
        language.text(key, english, chinese, values, snapshot = snapshot)
    else io.github.lengsukq.opaldesk.l10n.packText(key, english, chinese, isChinese, values)
}
