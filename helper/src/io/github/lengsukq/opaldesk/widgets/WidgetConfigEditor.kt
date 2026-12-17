package io.github.lengsukq.opaldesk.widgets

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import io.github.lengsukq.opaldesk.ui.desktopVerticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.ui.*
import io.github.lengsukq.opaldesk.widgets.data.WidgetWeatherRepository
import io.github.lengsukq.opaldesk.widgets.data.WeatherCityOption
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import io.github.lengsukq.opaldesk.ui.packText

internal fun DesktopWidgetInstance.options(): JSONObject =
    runCatching { JSONObject(configJson) }.getOrDefault(JSONObject())

internal fun JSONObject.stringList(key: String): List<String>? =
    optJSONArray(key)?.let { arr -> (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.distinct() }

internal val QUICK_TILE_IDS = listOf("screen_blackout", "split_layout", "trackpad", "mute", "spotlight", "control_center", "widget_store", "edit_layout")

/** One bounded, scrollable editor for all desktop widgets. Only Save commits the draft. */
@Composable
internal fun WidgetConfigEditor(
    instance: DesktopWidgetInstance,
    apps: List<WidgetAppShortcut>,
    isZh: Boolean,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    fun tr(zh: String, en: String) = if (isZh) zh else en
    val ctx = LocalContext.current
    var draft by remember(instance.id) { mutableStateOf(instance.configJson) }
    val config = remember(draft) { runCatching { JSONObject(draft) }.getOrDefault(JSONObject()) }
    fun update(block: (JSONObject) -> Unit) {
        val next = runCatching { JSONObject(draft) }.getOrDefault(JSONObject())
        block(next)
        draft = next.toString()
    }
    fun bool(key: String, value: Boolean) { update { it.put(key, value) } }
    fun number(key: String, value: Int) { update { it.put(key, value) } }
    fun str(key: String, value: String) { update { it.put(key, value) } }
    fun selectIds(key: String, ids: List<String>) { update { it.put(key, JSONArray(ids)) } }
    val spec = DesktopWidgetCatalog.specOf(instance.type)

    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onDismiss() } })
        OpalGlassCard(
            modifier = Modifier.padding(14.dp).widthIn(max = 440.dp).fillMaxWidth()
                .heightIn(max = (maxHeight - 28.dp).coerceAtLeast(1.dp))
                .pointerInput(Unit) { detectTapGestures {} },
            cornerRadius = 18.dp,
            fillColor = OpalPalette.GlassPopover.copy(alpha = 1f),
            contentPadding = PaddingValues(14.dp),
        ) {
            OpalText(packText("ui.widget_config_editor.edit_widget.39feb1c6", "Edit Widget", "编辑小组件", isZh), fontSize = 16.sp, fontWeight = FontWeight.Bold)
            OpalText(spec.title(isZh), fontSize = 12.sp, color = OpalPalette.TextSecondary)
            Spacer(Modifier.height(8.dp))
            Column(Modifier.weight(1f, fill = false).desktopVerticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                OpalSwitchRow(packText("ui.widget_config_editor.compact_style.1bec7869", "Compact style", "紧凑样式", isZh), packText("ui.widget_config_editor.show_essential_content.aa3d7e34", "Show essential content", "减少辅助信息，保留核心操作", isZh), config.optBoolean("compactStyle", false), { bool("compactStyle", it) })
                OpalText(packText("ui.widget_config_editor.card_opacity.1ab06af9", "Card opacity", "卡片透明度", isZh), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                OpalSegmentedRow(listOf(packText("ui.widget_config_editor.glass.4d5ec2de", "Glass", "通透", isZh), packText("ui.widget_config_editor.default.febae9b7", "Default", "标准", isZh), packText("ui.widget_config_editor.solid.d7ce1aad", "Solid", "实色", isZh)),
                    config.optInt("cardOpacity", 1).coerceIn(0, 2), { number("cardOpacity", it) })
                when (instance.type) {
                    DesktopWidgetType.COMMUNITY_COMPONENT -> CommunityWidgetSettings(config, apps, isZh, ::update)
                    DesktopWidgetType.SYSTEM_APP_WIDGET -> {
                        OpalText(packText("ui.widget_config_editor.content_is_managed_by_the.7bcf0e53", "Content is managed by the original app", "组件内容由原应用管理", isZh), fontSize = 12.sp)
                        val id = SystemWidgetHost.id(instance)
                        if (id != null) OpalButton(label = packText("ui.widget_config_editor.configure_widget.876ca2b6", "Configure widget", "重新配置组件", isZh), onClick = {
                            if (SystemWidgetPickerActivity.reconfigure(ctx, id)) onDismiss()
                        }, compact = true, filled = false)
                    }
                    DesktopWidgetType.WEATHER_FORECAST -> {
                        OpalSegmentedRow(listOf("°C", "°F"), if (config.optBoolean("fahrenheit")) 1 else 0, { bool("fahrenheit", it == 1) })
                        OpalSegmentedRow(listOf(packText("ui.widget_config_editor.hourly.b88d6480", "Hourly", "逐时", isZh), packText("ui.widget_config_editor.4_days.37de5361", "4 days", "四天", isZh)), if (config.optBoolean("daily")) 1 else 0, { bool("daily", it == 1) })
                        var query by remember { mutableStateOf("") }
                        var results by remember { mutableStateOf<List<WeatherCityOption>>(emptyList()) }
                        var searching by remember { mutableStateOf(false) }
                        var useShared by remember { mutableStateOf(false) }
                        LaunchedEffect(query, isZh) {
                            results = emptyList()
                            if (query.trim().isNotEmpty()) {
                                searching = true; delay(320)
                                results = WidgetWeatherRepository.searchCities(query.trim(), isZh)
                            }
                            searching = false
                        }
                        OpalText(packText("ui.widget_config_editor.city.b2c5e6fb", "City", "城市", isZh) + " · " + (config.optJSONObject("city")?.optString("name") ?: packText("ui.widget_config_editor.shared_city.dc9e54f5", "Shared city", "跟随全局", isZh)), fontSize = 12.sp)
                        OpalButton(label = packText("ui.widget_config_editor.follow_shared_city.7b7b65f0", "Follow shared city", "跟随全局天气", isZh), filled = false, compact = true, onClick = { update { it.remove("city"); it.remove("setSharedCity") } })
                        OpalTextInput(value = query, onValueChange = { query = it }, placeholder = packText("ui.widget_config_editor.search_city.4e702987", "Search city", "搜索城市", isZh), modifier = Modifier.fillMaxWidth())
                        OpalSwitchRow(packText("ui.widget_config_editor.set_shared_city_too.86a434a7", "Set shared city too", "同时设为全局城市", isZh), packText("ui.widget_config_editor.sync_hub_and_dock_weather.263d0bd5", "Sync Hub and Dock weather", "同步中枢与 Dock 天气", isZh), useShared, { useShared = it })
                        if (searching) OpalText(packText("ui.widget_config_editor.searching.61d8e033", "Searching…", "搜索中…", isZh), fontSize = 11.sp)
                        else if (query.isNotBlank() && results.isEmpty()) OpalText(packText("ui.widget_config_editor.no_cities_found_try_another.34d4b1f2", "No cities found. Try another name.", "未找到城市，试试城市英文名", isZh), fontSize = 11.sp, color = OpalPalette.TextSecondary)
                        else (if (query.isBlank()) WidgetWeatherRepository.popularCities(isZh) else results).forEach { city ->
                            OpalButton(label = listOf(city.name, city.admin).filter { it.isNotBlank() }.joinToString(" · "),
                                filled = config.optJSONObject("city")?.let { it.optDouble("lat") == city.latitude && it.optDouble("lon") == city.longitude } == true, compact = true, onClick = {
                                    update {
                                        it.put("city", JSONObject().put("name",city.name).put("admin",city.admin).put("lat",city.latitude).put("lon",city.longitude))
                                        if (useShared) it.put("setSharedCity", true) else it.remove("setSharedCity")
                                    }
                                }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    DesktopWidgetType.CLOCK_TIMER -> {
                        WidgetDurationChoice(packText("ui.widget_config_editor.focus_minutes.b3111a95", "Focus minutes", "专注分钟", isZh), listOf(15,25,45,60), config.optInt("focusMinutes",25), 120) { number("focusMinutes", it) }
                        WidgetDurationChoice(packText("ui.widget_config_editor.break_minutes.29c46f6e", "Break minutes", "休息分钟", isZh), listOf(3,5,10,15), config.optInt("breakMinutes",5), 60) { number("breakMinutes", it) }
                    }
                    DesktopWidgetType.APP_GROUP_LAUNCHER -> {
                        OpalTextInput(value = config.optString("groupName"), onValueChange = { str("groupName",it.take(32)) }, placeholder = packText("ui.widget_config_editor.group_name.a5170d6c", "Group name", "应用组名称", isZh), modifier = Modifier.fillMaxWidth())
                        val ids = config.stringList("apps") ?: apps.take(8).map { it.packageName }
                        var query by remember { mutableStateOf("") }
                        OpalText(packText("ui.widget_config_editor.tap_to_select_selection_order.34da34d9", "Tap to select; selection order is launch order", "点击选择；选中的应用按添加顺序启动", isZh), fontSize = 11.sp, color = OpalPalette.TextSecondary)
                        OpalTextInput(value = query, onValueChange = { query = it }, placeholder = packText("ui.widget_config_editor.search_apps.3647efcf", "Search apps", "搜索应用", isZh), modifier = Modifier.fillMaxWidth())
                        val selected = ids.mapNotNull { id -> apps.firstOrNull { it.packageName == id } }
                        val available = apps.filter { it.packageName !in ids && (it.label.contains(query,true) || it.packageName.contains(query,true)) }
                        (selected + available.take(60)).distinctBy { it.packageName }.forEach { app ->
                            val index = ids.indexOf(app.packageName)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                OpalButton(label = (if (index >= 0) "${index+1}. " else "+ ") + app.label,
                                    filled = index >= 0, compact = true, enabled = index >= 0 || ids.size < 12,
                                    onClick = { selectIds("apps", if (index >= 0) ids - app.packageName else (ids + app.packageName).take(12)) }, modifier = Modifier.weight(1f))
                                if (index >= 0) {
                                    OpalButton(label = "↑", compact = true, filled = false, enabled = index > 0, onClick = { selectIds("apps", ids.toMutableList().apply { add(index - 1, removeAt(index)) }) })
                                    OpalButton(label = "↓", compact = true, filled = false, enabled = index < ids.lastIndex, onClick = { selectIds("apps", ids.toMutableList().apply { add(index + 1, removeAt(index)) }) })
                                }
                            }
                        }
                    }
                    DesktopWidgetType.QUICK_ACTION_TILES -> {
                        val ids = config.stringList("tiles") ?: QUICK_TILE_IDS
                        val names = listOf(packText("ui.widget_config_editor.screen.d9976777", "Screen", "手机息屏", isZh), packText("ui.widget_config_editor.split.e5e57d2c", "Split", "分屏", isZh), packText("ui.widget_config_editor.trackpad.0617abe3", "Trackpad", "触控板", isZh), packText("ui.widget_config_editor.mute.c6fd39c2", "Mute", "静音", isZh), packText("ui.widget_config_editor.search.29e85750", "Search", "搜索", isZh), packText("ui.widget_config_editor.controls.54cf98f8", "Controls", "控制中心", isZh), packText("ui.widget_config_editor.widget_store.b51f836a", "Widget store", "组件商店", isZh), packText("ui.widget_config_editor.edit_layout.2ffcda74", "Edit layout", "编辑布局", isZh))
                        (ids + QUICK_TILE_IDS).distinct().filter { it in QUICK_TILE_IDS }.forEach { id ->
                            val name = names[QUICK_TILE_IDS.indexOf(id)]
                            val index = ids.indexOf(id)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                OpalButton(label = (if (index >= 0) "${index+1}. " else "+ ") + name,
                                    filled = index >= 0, compact = true, enabled = index < 0 || ids.size > 1,
                                    onClick = { selectIds("tiles", if (index >= 0) ids - id else ids + id) }, modifier = Modifier.weight(1f))
                                if (index >= 0) {
                                    OpalButton(label = "↑", compact = true, filled = false, enabled = index > 0, onClick = { selectIds("tiles", ids.toMutableList().apply { add(index - 1, removeAt(index)) }) })
                                    OpalButton(label = "↓", compact = true, filled = false, enabled = index < ids.lastIndex, onClick = { selectIds("tiles", ids.toMutableList().apply { add(index + 1, removeAt(index)) }) })
                                }
                            }
                        }
                    }
                    DesktopWidgetType.MEDIA_PLAYER -> OpalSwitchRow(packText("ui.widget_config_editor.media_rhythm_animation.6944bdaf", "Media rhythm animation", "媒体节奏动画", isZh), packText("ui.widget_config_editor.disable_to_reduce_gpu_updates.3f8a3257", "Disable to reduce GPU updates", "关闭可减少 GPU 刷新", isZh), config.optBoolean("mediaMotion",true), { bool("mediaMotion",it) })
                    DesktopWidgetType.WORKSTATION_STATUS -> OpalSwitchRow(packText("ui.widget_config_editor.window_count.61c8e8d1", "Window count", "窗口数量", isZh), packText("ui.widget_config_editor.show_running_windows.90f03f8e", "Show running windows", "展示正在运行的窗口数", isZh), config.optBoolean("windowCount",true), { bool("windowCount",it) })
                    DesktopWidgetType.NOTIFICATION_OTP -> OpalSwitchRow(tr("隐藏验证码速览", "Hide OTP preview"), packText("ui.widget_config_editor.privacy_while_sharing.63443a31", "Privacy while sharing", "保护屏幕共享时的隐私", isZh), config.optBoolean("hideOtp",false), { bool("hideOtp",it) })
                    DesktopWidgetType.QUICK_NOTES -> {
                        OpalTextInput(value = config.optString("customTitle"), onValueChange = { str("customTitle",it.take(32)) }, placeholder = packText("ui.widget_config_editor.note_title.5b778a37", "Note title", "便签标题", isZh), modifier = Modifier.fillMaxWidth())
                        WidgetNumberChoice(packText("ui.widget_config_editor.font_size.0e7b6dbf", "Font size", "字体大小", isZh), listOf(11,13,15,17),config.optInt("noteFont",13)) { number("noteFont",it) }
                    }
                    DesktopWidgetType.TODO_CHECKLIST -> {
                        OpalTextInput(value = config.optString("customTitle"), onValueChange = { str("customTitle",it.take(32)) }, placeholder = packText("ui.widget_config_editor.checklist_title.4616592e", "Checklist title", "清单标题", isZh), modifier = Modifier.fillMaxWidth())
                        OpalSwitchRow(packText("ui.widget_config_editor.hide_completed.d4a3068b", "Hide completed", "隐藏已完成", isZh), "", config.optBoolean("hideDone",false), { bool("hideDone",it) })
                    }
                    DesktopWidgetType.CALENDAR_MONTH -> {
                        OpalText(packText("ui.widget_config_editor.start_of_week.e1d586cd", "Start of week", "每周起始日", isZh), fontSize = 12.sp)
                        OpalSegmentedRow(listOf(packText("ui.widget_config_editor.monday.17400d39", "Monday", "星期一", isZh),packText("ui.widget_config_editor.sunday.db2f8b11", "Sunday", "星期日", isZh)), if (config.optBoolean("mondayFirst",isZh)) 0 else 1, { bool("mondayFirst",it == 0) })
                    }
                    DesktopWidgetType.DISPLAY_CARD -> {
                        OpalText(packText("ui.widget_config_editor.compact_detail.c2e82dd2", "Compact detail", "紧凑布局优先显示", isZh), fontSize = 12.sp)
                        OpalSegmentedRow(listOf(packText("ui.widget_config_editor.refresh_rate.13462c61", "Refresh rate", "刷新率", isZh), packText("ui.widget_config_editor.density.bcc38282", "Density", "逻辑密度", isZh)),
                            if (config.optBoolean("preferDensity")) 1 else 0, { bool("preferDensity", it == 1) })
                    }
                    DesktopWidgetType.SYSTEM_MONITOR -> WidgetNumberChoice(packText("ui.widget_config_editor.sample_interval_s.c4e851f8", "Sample interval (s)", "采样间隔（秒）", isZh), listOf(2,5,10,30),config.optInt("sampleSeconds",5)) { number("sampleSeconds",it) }
                    DesktopWidgetType.DESKTOP_HUB -> {
                        OpalText(packText("ui.widget_config_editor.initial_page.d6f328af", "Initial page", "默认页面", isZh), fontSize = 12.sp)
                        OpalSegmentedRow(listOf(packText("ui.widget_config_editor.home.53537527", "Home", "总览", isZh), packText("ui.widget_config_editor.controls.54cf98f8", "Controls", "控制", isZh), packText("ui.widget_config_editor.media.cb5bd8ed", "Media", "媒体", isZh), packText("ui.widget_config_editor.alerts.a68cee59", "Alerts", "通知", isZh)),
                            config.optInt("hubPage",0).coerceIn(0,3), { number("hubPage",it) })
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OpalButton(label = tr("恢复外观","Reset style"), filled = false, compact = true, onClick = { update { it.put("compactStyle", false); it.put("cardOpacity", 1) } }, modifier = Modifier.weight(1f))
                OpalButton(label = tr("取消","Cancel"), filled = false, compact = true, onClick = onDismiss, modifier = Modifier.weight(1f))
                OpalButton(label = packText("ui.widget_config_editor.save.5300b8c3", "Save", "保存", isZh), compact = true, onClick = {
                    val next = runCatching { JSONObject(draft) }.getOrDefault(JSONObject())
                    if (instance.type == DesktopWidgetType.WEATHER_FORECAST && next.optBoolean("setSharedCity")) {
                        next.optJSONObject("city")?.let { city ->
                            WidgetWeatherRepository.selectCity(ctx, WeatherCityOption(city.optString("name"),city.optString("admin"),city.optDouble("lat"),city.optDouble("lon")))
                        }
                    }
                    next.remove("setSharedCity")
                    onSave(next.toString()); onDismiss()
                }, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun WidgetDurationChoice(title: String, values: List<Int>, selected: Int, max: Int, onSelect: (Int) -> Unit) {
    val safe = selected.coerceIn(1, max)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OpalText(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        OpalButton(label = "−", compact = true, filled = false, enabled = safe > 1, onClick = { onSelect(safe - 1) })
        OpalText("$safe", fontSize = 12.sp, color = OpalPalette.AccentBlue)
        OpalButton(label = "+", compact = true, filled = false, enabled = safe < max, onClick = { onSelect(safe + 1) })
    }
    OpalGlassSlider(value = safe.toFloat(), valueRange = 1f..max.toFloat(), onCommit = { onSelect(kotlin.math.round(it).toInt().coerceIn(1,max)) }, modifier = Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        values.forEach { value -> OpalButton(label = "$value", compact = true, filled = safe == value, onClick = { onSelect(value) }, modifier = Modifier.weight(1f)) }
    }
}

@Composable
private fun WidgetNumberChoice(title: String, values: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    OpalText(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    OpalSegmentedRow(values.map(Int::toString), values.indexOf(selected).coerceAtLeast(0), { onSelect(values[it]) })
}
