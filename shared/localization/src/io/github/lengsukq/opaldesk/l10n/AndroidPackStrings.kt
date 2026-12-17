package io.github.lengsukq.opaldesk.l10n

import android.content.Context
import android.icu.text.PluralRules
import android.os.Build
import android.text.BidiFormatter
import android.text.TextDirectionHeuristics
import java.text.NumberFormat
import java.util.Locale

internal object AndroidPackStrings {
    // Prompts, verification, native controls and identifiers keep the compiled copy.
    // Additional sensitive callers deliberately use Context.getString directly.
    private val protectedNames = Regex(
        "(permission|perm_|trust|auth|pair|install|uninstall|reset|remove|delete|clear|confirm|risk|safety|" +
            "certificate|private|privacy|credential|token|pin_|password|screen_off|blackout|unlock|denied|" +
            "network_public|public_|send_|share_|usb_|adb_|shizuku|sentry|feedback|channel|root|ipv6_|scan_hint|camera_error|" +
            "github_routes?_|update_route_|online_wallpaper_(route(?:_changed)?|direct|proxy)$|" +
            "activation_|automation_mcp_|grant|revoke|_perm$|_approval|_need_overlay|picker_overlay_|local_net_|interconnect_(enable_discovery|reverse_scan)|" +
            "settings_(call|ble|notif)_|notif_(enable|access)_|device_notification_copy|clipboard|" +
            "([._]|^)(mic|cam|camera|microphone)([._]|$)|cast_tools_(hint|media_active)|cast_edge_av_active|screen_on|disconnect|" +
            "(_|^)exit(_|$)|exiting|discard|([._]|^)close([._]|$)|wm_(restore|save|load)$|stop_engine|" +
            "common_(ok|cancel|yes|no|continue|apply|done|save|quit|close|agree|accept|allow|deny)$)",
    )
    private val specs = Regex("%(?:(\\d+)\\$)?[-+# 0,(<]*\\d*(?:\\.\\d+)?([sdif])|%%")
    private val percentMarker = Regex("%[^ %\\s]")

    fun permittedResource(name: String): Boolean = !protectedNames.containsMatchIn(name)

    fun permittedSemantic(key: String): Boolean =
        key == "extensions.installed" ||
            (permittedResource(key) && !key.contains(".secure.") && !key.startsWith("trust."))

    data class Arguments(val template: String, val values: Map<String, Any>)

    fun arguments(base: String, args: Array<out Any?>): Arguments? {
        if (args.isEmpty()) return Arguments(base, emptyMap())
        var position = 0
        var invalid = false
        val values = linkedMapOf<String, Any>()
        val template = specs.replace(base) { match ->
            if (match.value == "%%") return@replace "%"
            val index = match.groupValues[1].toIntOrNull()?.minus(1) ?: position++
            val value = args.getOrNull(index)
            val type = match.groupValues[2]
            if (value == null || !matchesFormatType(type, value)) {
                invalid = true
                return@replace match.value
            }
            val key = "arg${index + 1}"
            values[key] = value
            "{$key}"
        }
        if (invalid || values.size != args.size || percentMarker.containsMatchIn(specs.replace(base, ""))) return null
        return Arguments(template, values)
    }

    private fun matchesFormatType(type: String, value: Any): Boolean = when (type) {
        "s" -> true
        "d", "i" -> value is Byte || value is Short || value is Int || value is Long ||
            value is java.math.BigInteger
        "f" -> value is Float || value is Double || value is java.math.BigDecimal
        else -> false
    }

    fun plural(number: Double, locale: Locale): String =
        if (Build.VERSION.SDK_INT >= 24) pluralApi24(number, locale) else if (number == 1.0) "one" else "other"

    @android.annotation.TargetApi(24)
    private fun pluralApi24(number: Double, locale: Locale): String = PluralRules.forLocale(locale).select(number)

    fun displayValue(value: Any, locale: Locale): String =
        if (value is Number) NumberFormat.getNumberInstance(locale).format(value)
        else BidiFormatter.getInstance(locale).unicodeWrap(value.toString())

    fun isolate(value: String, tag: String, rtl: Boolean): String {
        val textRtl = android.text.TextUtils.getLayoutDirectionFromLocale(Locale.forLanguageTag(tag)) == 1
        return if (textRtl == rtl) value
        else BidiFormatter.getInstance(rtl).unicodeWrap(value,
            if (textRtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR)
    }
}

/** For application-controlled text. System-owned and security prompts keep their original lookups. */
fun Context.packString(id: Int, vararg args: Any?): String = resources.packResourceString(id, *args)

fun android.content.res.Resources.packResourceString(id: Int, vararg args: Any?): String =
    AndroidPackLocale.current()?.resource(id, this, args) ?: if (args.isEmpty()) getString(id) else getString(id, *args)

fun packText(
    key: String,
    english: String,
    chinese: String,
    isChinese: Boolean,
    values: Map<String, Any> = emptyMap(),
    trustedOnly: Boolean = false,
): String = AndroidPackLocale.current()?.text(key, english, chinese, values, trustedOnly)
    ?: builtinTemplate(if (isChinese) chinese else english, values)

private fun builtinTemplate(pattern: String, values: Map<String, Any>): String =
    NamedMessages.render(NamedMessage.Plain(pattern), values.keys, values, "en",
        { _, _ -> "other" }, { value, _ -> value.toString() }) ?: pattern

fun packArgument(value: Any?): Any = when (value) {
    is Number, is CharSequence, is Boolean -> value
    else -> value.toString()
}
