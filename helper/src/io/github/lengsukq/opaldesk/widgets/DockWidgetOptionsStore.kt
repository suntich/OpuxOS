package io.github.lengsukq.opaldesk.widgets

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import io.github.lengsukq.opaldesk.ui.packText

/** Per-type display preferences for the Dock smart stack, independent of desktop instances. */
internal object DockWidgetOptionsStore {
    private const val PREFS = "opaldesk_dock_widget_options"
    private val state = MutableStateFlow<Map<String, Int>>(emptyMap())
    private var initialized = false

    @Synchronized
    fun observe(context: Context): StateFlow<Map<String, Int>> {
        if (!initialized) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            state.value = DockWidgetType.entries.associate { it.id to prefs.getInt(it.id, 0).coerceIn(0,1) }
            initialized = true
        }
        return state
    }

    @Synchronized
    fun set(context: Context, type: DockWidgetType, index: Int) {
        observe(context)
        val safe = index.coerceIn(0,1)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(type.id, safe).apply()
        state.value = state.value + (type.id to safe)
    }

    fun labels(type: DockWidgetType, isZh: Boolean): List<String> = when (type) {
        DockWidgetType.PERF_POWER -> listOf(packText("ui.dock_widget_options_store.gpu_first.f91bb434", "GPU first", "GPU 优先", isZh), packText("ui.dock_widget_options_store.ram.c1823d61", "RAM", "内存", isZh))
        DockWidgetType.TIME_STATUS_COMBO -> listOf(packText("ui.dock_widget_options_store.cpu_load.6ac0099e", "CPU load", "CPU 负载", isZh), packText("ui.dock_widget_options_store.battery_temp.90643b62", "Battery temp", "电池温度", isZh))
        DockWidgetType.BATTERY_CHARGE -> listOf(packText("ui.dock_widget_options_store.temperature.82633495", "Temperature", "电池温度", isZh), packText("ui.dock_widget_options_store.charge_state.07a85ccf", "Charge state", "充放电状态", isZh))
        DockWidgetType.MINI_MEDIA -> listOf(packText("ui.dock_widget_options_store.3_controls.18325465", "3 controls", "三键控制", isZh), packText("ui.dock_widget_options_store.2_controls.90e7d825", "2 controls", "双键控制", isZh))
        DockWidgetType.TALLY -> listOf(packText("ui.dock_widget_options_store.step_1.235b9657", "Step: 1", "每次 1 个", isZh), packText("ui.dock_widget_options_store.step_5.8687848e", "Step: 5", "每次 5 个", isZh))
        DockWidgetType.TIME_WEATHER -> listOf("°C","°F")
        DockWidgetType.NET_FPS -> listOf(packText("ui.dock_widget_options_store.refresh_rate.755d4de5", "Refresh rate", "刷新率", isZh), packText("ui.dock_widget_options_store.network.1de38811", "Network", "网络状态", isZh))
    }
}
