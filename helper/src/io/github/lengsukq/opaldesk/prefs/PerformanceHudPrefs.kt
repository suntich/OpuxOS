package io.github.lengsukq.opaldesk.prefs

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Opt-in package list in the existing AppPrefs store. No collector runs while disabled. */
internal object PerformanceHudPrefs {
    private const val KEY = "performance_hud_apps"
    private const val METRIC_PREFIX = "performance_hud_metrics:"
    enum class Metric(val labelRes: Int) {
        PRESENTED(io.github.lengsukq.opaldesk.R.string.app_hud_presented_fps),
        LAYER(io.github.lengsukq.opaldesk.R.string.app_hud_layer_fps),
        HISTORY(io.github.lengsukq.opaldesk.R.string.app_hud_history),
        RESOLUTION(io.github.lengsukq.opaldesk.R.string.app_hud_resolution),
        LOAD(io.github.lengsukq.opaldesk.R.string.app_hud_load),
        FREQUENCY(io.github.lengsukq.opaldesk.R.string.app_hud_frequency),
        TEMPERATURE(io.github.lengsukq.opaldesk.R.string.app_hud_temperature),
        POWER(io.github.lengsukq.opaldesk.R.string.app_hud_power),
    }
    val defaults = setOf(Metric.PRESENTED, Metric.RESOLUTION, Metric.LOAD, Metric.POWER)
    private val enabled = MutableStateFlow<Set<String>>(emptySet())
    val enabledApps = enabled.asStateFlow()
    private val _metrics = MutableStateFlow<Map<String, Set<Metric>>>(emptyMap())
    val metrics = _metrics.asStateFlow()

    fun hydrate(prefs: SharedPreferences) {
        enabled.value = prefs.getStringSet(KEY, emptySet()).orEmpty().toSet()
        _metrics.value = prefs.all.keys.filter { it.startsWith(METRIC_PREFIX) }.associate { key ->
            key.removePrefix(METRIC_PREFIX) to prefs.getStringSet(key, emptySet()).orEmpty()
                .mapNotNull { name -> Metric.entries.firstOrNull { it.name == name } }.toSet()
        }
    }

    @Synchronized
    fun setMetric(ctx: Context, pkg: String, metric: Metric, value: Boolean) {
        val prefs = AppPrefs.sharedPrefs(ctx) ?: return
        val next = (_metrics.value[pkg] ?: defaults).toMutableSet()
        if (value) next.add(metric) else next.remove(metric)
        prefs.edit().putStringSet(METRIC_PREFIX + pkg, next.map { it.name }.toSet()).apply()
        _metrics.value = _metrics.value + (pkg to next.toSet())
    }

    @Synchronized
    fun setEnabled(ctx: Context, pkg: String, value: Boolean) {
        val prefs = AppPrefs.sharedPrefs(ctx) ?: return
        val next = prefs.getStringSet(KEY, emptySet()).orEmpty().toMutableSet()
        if (value) {
            if (next.size >= 512 && pkg !in next) return
            next.add(pkg)
        } else next.remove(pkg)
        prefs.edit().putStringSet(KEY, next.toSet()).apply()
        enabled.value = next.toSet()
    }
}
