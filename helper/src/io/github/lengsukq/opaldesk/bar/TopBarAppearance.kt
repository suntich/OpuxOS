package io.github.lengsukq.opaldesk.bar

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class BatteryDisplay { PERCENT, ICON, INSIDE, OUTSIDE }
enum class ClockDisplay { LEGACY, SYSTEM, HOUR_24, HOUR_12 }
data class TopBarAppearance(
    val title: String = "OpalDesk",
    val battery: BatteryDisplay = BatteryDisplay.PERCENT,
    val clock: ClockDisplay = ClockDisplay.LEGACY,
    val showDate: Boolean = true,
    val showWeekday: Boolean = true,
    val showSeconds: Boolean = false,
    val icons: BarIconPreferences = BarIconPreferences(),
)
object TopBarAppearanceStore {
    private val state = MutableStateFlow(TopBarAppearance())
    private val observable = state.asStateFlow()
    private var hydrated = false
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("opal_topbar_appearance", Context.MODE_PRIVATE)
    @Synchronized
    fun observe(ctx: Context): kotlinx.coroutines.flow.StateFlow<TopBarAppearance> {
        if (!hydrated) {
            state.value = restore(prefs(ctx).all)
            hydrated = true
        }
        return observable
    }
    /** Invalid/obsolete individual keys must not reset unrelated clock, battery or icon choices. */
    internal fun restore(values: Map<String, *>): TopBarAppearance = TopBarAppearance(
        title = (values["title"] as? String ?: "OpalDesk").filterNot(Char::isISOControl).take(32),
        battery = BatteryDisplay.entries.find { it.name == values["battery"] } ?: BatteryDisplay.PERCENT,
        clock = ClockDisplay.entries.find { it.name == values["clock"] } ?: ClockDisplay.LEGACY,
        showDate = values["date"] as? Boolean ?: true,
        showWeekday = values["weekday"] as? Boolean ?: true,
        showSeconds = values["seconds"] as? Boolean ?: false,
        icons = BarIconPreferences.decode(values["icon_styles"] as? String),
    )

    @Synchronized
    fun update(ctx: Context, transform: (TopBarAppearance) -> TopBarAppearance): Boolean {
        observe(ctx)
        val next = transform(state.value).let { it.copy(title = it.title.filterNot(Char::isISOControl).take(32)) }
        if (next == state.value) return true
        val editor = prefs(ctx).edit().putString("title", next.title).putString("battery", next.battery.name)
            .putString("clock", next.clock.name).putBoolean("date", next.showDate)
            .putBoolean("weekday", next.showWeekday).putBoolean("seconds", next.showSeconds)
        if (next.icons != state.value.icons) editor.putString("icon_styles", next.icons.encode())
        if (!editor.commit()) return false
        state.value = next
        return true
    }
}
object TopBarClockFormatter {
    fun format(config: TopBarAppearance, now: Date, locale: Locale, system24: Boolean): Pair<String, String> {
        val use24 = when (config.clock) {
            ClockDisplay.LEGACY, ClockDisplay.HOUR_24 -> true
            ClockDisplay.HOUR_12 -> false
            ClockDisplay.SYSTEM -> system24
        }
        val time = (if (use24) "HH:mm" else "h:mm") + (if (config.showSeconds) ":ss" else "") + (if (use24) "" else " a")
        val date = listOfNotNull("M/d".takeIf { config.showDate }, "E".takeIf { config.showWeekday }).joinToString(" ")
        return SimpleDateFormat(time, locale).format(now) to if (date.isEmpty()) "" else SimpleDateFormat(date, locale).format(now)
    }
}
