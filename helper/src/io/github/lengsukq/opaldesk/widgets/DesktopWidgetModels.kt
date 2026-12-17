package io.github.lengsukq.opaldesk.widgets

import android.graphics.Bitmap
import io.github.lengsukq.opaldesk.ui.packText
import java.util.Locale
import io.github.lengsukq.opaldesk.protocol.AppProfileKey

enum class DesktopWidgetCategory {
    MEDIA,
    TIME,
    SYSTEM,
    INFO,
    PRODUCTIVITY,
}

enum class DesktopWidgetType {
    DESKTOP_HUB,
    MEDIA_PLAYER,
    CLOCK_TIMER,
    WORKSTATION_STATUS,
    NOTIFICATION_OTP,
    QUICK_NOTES,
    APP_GROUP_LAUNCHER,
    TODO_CHECKLIST,
    WEATHER_FORECAST,
    SYSTEM_MONITOR,
    CALENDAR_MONTH,
    QUICK_ACTION_TILES,
    SYSTEM_APP_WIDGET,
    DISPLAY_CARD,
    COMMUNITY_COMPONENT,
}

enum class WidgetSizeClass {
    COMPACT,
    MEDIUM,
    EXPANDED,
}

data class DesktopWidgetSpec(
    val type: DesktopWidgetType,
    val category: DesktopWidgetCategory,
    val titleZh: String,
    val titleEn: String,
    val subtitleZh: String,
    val subtitleEn: String,
    val defaultColSpan: Int,
    val defaultRowSpan: Int,
    val minColSpan: Int,
    val minRowSpan: Int,
    val maxColSpan: Int,
    val maxRowSpan: Int,
    val accentColorHex: Long,
    val allowMultiple: Boolean = true,
) {
    fun title(isZh: Boolean): String = packText("widget." + type.name.lowercase(Locale.ROOT) + ".title", titleEn, titleZh, isZh)
    fun subtitle(isZh: Boolean): String = packText("widget." + type.name.lowercase(Locale.ROOT) + ".subtitle", subtitleEn, subtitleZh, isZh)
}

data class DesktopWidgetInstance(
    val id: String,
    val type: DesktopWidgetType,
    val col: Int,
    val row: Int,
    val colSpan: Int,
    val rowSpan: Int,
    val configJson: String = "{}",
    val adaptiveWidthUnits: Int = 0,
    val adaptiveRowSpan: Int = 0,
)

data class WidgetMediaSnapshot(
    val title: String,
    val artist: String,
    val appName: String,
    val isPlaying: Boolean,
    val hasSession: Boolean,
    val artworkBitmap: Bitmap? = null,
    val needsNotificationAccess: Boolean = false,
)

data class WidgetNotificationItem(
    val key: String,
    val appName: String,
    val title: String,
    val text: String,
    val timestampMs: Long,
)

data class WidgetAppShortcut(
    val packageName: String,
    val label: String,
    val userId: Int = 0,
    val profileType: String = "",
) {
    val appKey: String get() = AppProfileKey.format(packageName, userId)
}

data class WidgetWorkstationSnapshot(
    val batteryPercent: Int,
    val isCharging: Boolean,
    val isConnected: Boolean,
    val connectionLabel: String,
    val activeWindowCount: Int,
    val isPhoneScreenOff: Boolean,
    val isMuted: Boolean,
)

data class DesktopWidgetCallbacks(
    val onMediaPrev: () -> Unit,
    val onMediaPlayPause: () -> Unit,
    val onMediaNext: () -> Unit,
    val onTogglePhoneScreenOff: () -> Unit,
    val onOpenTrackpad: () -> Unit,
    val onToggleMute: () -> Unit,
    val onOpenControlCenter: () -> Unit,
    val onCopyText: (String) -> Unit,
    val onReadClipboard: () -> String?,
    val onLaunchApp: (String) -> Unit,
    val onSplitLaunchApps: (String, String) -> Unit,
    val onUpdateWidgetConfig: (widgetId: String, configJson: String) -> Unit,
    val onOpenSpotlight: () -> Unit = {},
    val onOpenWidgetStore: () -> Unit = {},
    val onToggleWidgetEditMode: () -> Unit = {},
    val onOpenNotifications: () -> Unit = {},
    val onOpenNotificationAccess: () -> Unit = {},
    val onOpenSettings: () -> Unit = {},
    val onLaunchCommunityApps: (List<String>, stillAllowed: () -> Boolean) -> Unit = { _, _ -> },
)

object DesktopWidgetCatalog {
    val specs: List<DesktopWidgetSpec> = listOf(
        DesktopWidgetSpec(
            type = DesktopWidgetType.DESKTOP_HUB,
            category = DesktopWidgetCategory.SYSTEM,
            titleZh = "桌面灵动中枢",
            titleEn = "Desktop Hub",
            subtitleZh = "无限循环 4 页液态中枢：状态总览、快捷控制、正在播放与通知验证码",
            subtitleEn = "Infinite 4-page liquid glass hub: overview, controls, media & alerts",
            defaultColSpan = 6,
            defaultRowSpan = 3,
            minColSpan = 4,
            minRowSpan = 2,
            maxColSpan = 8,
            maxRowSpan = 4,
            accentColorHex = 0xFF38BDF8L,
            allowMultiple = false,
        ),
        DesktopWidgetSpec(
            type = DesktopWidgetType.CLOCK_TIMER,
            category = DesktopWidgetCategory.TIME,
            titleZh = "时钟与番茄专注",
            titleEn = "Clock & Focus Timer",
            subtitleZh = "液态数字时钟、日期与 25 分钟番茄计时器",
            subtitleEn = "Live digital clock, date & 25-min Pomodoro timer",
            defaultColSpan = 4,
            defaultRowSpan = 2,
            minColSpan = 2,
            minRowSpan = 2,
            maxColSpan = 6,
            maxRowSpan = 4,
            accentColorHex = 0xFF0A84FFL,
            allowMultiple = true,
        ),
        DesktopWidgetSpec(
            type = DesktopWidgetType.MEDIA_PLAYER,
            category = DesktopWidgetCategory.MEDIA,
            titleZh = "音乐与媒体控制",
            titleEn = "Now Playing Media",
            subtitleZh = "实时专辑封面、曲目信息与一键切歌暂停",
            subtitleEn = "Live album art, track metadata & playback controls",
            defaultColSpan = 4,
            defaultRowSpan = 2,
            minColSpan = 3,
            minRowSpan = 2,
            maxColSpan = 6,
            maxRowSpan = 4,
            accentColorHex = 0xFFFF2D55L,
            allowMultiple = false,
        ),
        DesktopWidgetSpec(
            type = DesktopWidgetType.WORKSTATION_STATUS,
            category = DesktopWidgetCategory.SYSTEM,
            titleZh = "工作站状态与捷径",
            titleEn = "Workstation Status",
            subtitleZh = "电量、连接状态、手机熄屏、触控板与静音开关",
            subtitleEn = "Battery, link status, phone blackout, trackpad & mute",
            defaultColSpan = 4,
            defaultRowSpan = 2,
            minColSpan = 2,
            minRowSpan = 2,
            maxColSpan = 6,
            maxRowSpan = 4,
            accentColorHex = 0xFF30D158L,
            allowMultiple = false,
        ),
        DesktopWidgetSpec(
            type = DesktopWidgetType.NOTIFICATION_OTP,
            category = DesktopWidgetCategory.INFO,
            titleZh = "通知与验证码速览",
            titleEn = "Notifications & OTP",
            subtitleZh = "自动提取短信验证码一键复制，聚合最新提醒",
            subtitleEn = "Auto-detect OTP codes for 1-tap copy & live alerts",
            defaultColSpan = 4,
            defaultRowSpan = 3,
            minColSpan = 3,
            minRowSpan = 2,
            maxColSpan = 6,
            maxRowSpan = 5,
            accentColorHex = 0xFFFF9F0AL,
            allowMultiple = false,
        ),
        DesktopWidgetSpec(
            type = DesktopWidgetType.QUICK_NOTES,
            category = DesktopWidgetCategory.PRODUCTIVITY,
            titleZh = "桌面便签与剪贴板",
            titleEn = "Quick Notes & Clip",
            subtitleZh = "随时记录灵感片段，支持一键读取与复制剪贴板",
            subtitleEn = "Scratchpad notes with quick clipboard paste & copy",
            defaultColSpan = 4,
            defaultRowSpan = 3,
            minColSpan = 2,
            minRowSpan = 2,
            maxColSpan = 6,
            maxRowSpan = 5,
            accentColorHex = 0xFFBF5AF2L,
            allowMultiple = true,
        ),
        DesktopWidgetSpec(
            type = DesktopWidgetType.APP_GROUP_LAUNCHER,
            category = DesktopWidgetCategory.PRODUCTIVITY,
            titleZh = "应用组与分屏启动器",
            titleEn = "App Group & Split",
            subtitleZh = "收藏常用工作流应用，一键单开或左右双开分屏",
            subtitleEn = "Pinned workflow apps with 1-click split-screen launch",
            defaultColSpan = 4,
            defaultRowSpan = 2,
            minColSpan = 3,
            minRowSpan = 2,
            maxColSpan = 6,
            maxRowSpan = 4,
            accentColorHex = 0xFF64D2FFL,
            allowMultiple = true,
        ),
        DesktopWidgetSpec(
            type = DesktopWidgetType.TODO_CHECKLIST,
            category = DesktopWidgetCategory.PRODUCTIVITY,
            titleZh = "轻量待办清单",
            titleEn = "Todo Checklist",
            subtitleZh = "快速勾选今日任务、新增条目与完成进度统计",
            subtitleEn = "Check off daily tasks, add items & track progress",
            defaultColSpan = 4,
            defaultRowSpan = 3,
            minColSpan = 3,
            minRowSpan = 2,
            maxColSpan = 6,
            maxRowSpan = 5,
            accentColorHex = 0xFF34C759L,
            allowMultiple = true,
        ),
        DesktopWidgetSpec(
            type = DesktopWidgetType.WEATHER_FORECAST,
            category = DesktopWidgetCategory.INFO,
            titleZh = "实况天气",
            titleEn = "Live Weather",
            subtitleZh = "零 Key 实况气温、体感湿度、逐时与未来 4 天预报及城市切换",
            subtitleEn = "Live temperature, feels-like, hourly & 4-day forecast with city search",
            defaultColSpan = 4,
            defaultRowSpan = 2,
            minColSpan = 2,
            minRowSpan = 2,
            maxColSpan = 6,
            maxRowSpan = 4,
            accentColorHex = 0xFF38BDF8L,
            allowMultiple = true,
        ),
        DesktopWidgetSpec(
            type = DesktopWidgetType.DISPLAY_CARD,
            category = DesktopWidgetCategory.SYSTEM,
            titleZh = "显示器名片",
            titleEn = "Display Card",
            subtitleZh = "查看此桌面的分辨率、刷新率与逻辑密度，一键复制用于排障",
            subtitleEn = "See and copy this desktop display’s resolution, refresh rate and logical density",
            defaultColSpan = 4, defaultRowSpan = 2,
            minColSpan = 2, minRowSpan = 2, maxColSpan = 6, maxRowSpan = 4,
            accentColorHex = 0xFF5B8DEFL,
            allowMultiple = false,
        ),
        DesktopWidgetSpec(
            type = DesktopWidgetType.SYSTEM_MONITOR,
            category = DesktopWidgetCategory.SYSTEM,
            titleZh = "性能仪表盘",
            titleEn = "System Monitor",
            subtitleZh = "液态玻璃圆弧仪表盘，实时监测内存、存储、网速、电池功耗与温度",
            subtitleEn = "Liquid glass arc gauges for live RAM, storage, network, battery power & temperature",
            defaultColSpan = 4,
            defaultRowSpan = 2,
            minColSpan = 2,
            minRowSpan = 2,
            maxColSpan = 6,
            maxRowSpan = 4,
            accentColorHex = 0xFF30D158L,
            allowMultiple = false,
        ),
        DesktopWidgetSpec(
            type = DesktopWidgetType.CALENDAR_MONTH,
            category = DesktopWidgetCategory.TIME,
            titleZh = "极简月历",
            titleEn = "Calendar",
            subtitleZh = "液态玻璃月视图网格，今日发光高亮、便捷切月与一键回今天",
            subtitleEn = "Minimalist liquid glass monthly grid with glowing today & quick jump",
            defaultColSpan = 3,
            defaultRowSpan = 3,
            minColSpan = 3,
            minRowSpan = 3,
            maxColSpan = 6,
            maxRowSpan = 5,
            accentColorHex = 0xFF5E5CE6L,
            allowMultiple = true,
        ),
        DesktopWidgetSpec(
            type = DesktopWidgetType.QUICK_ACTION_TILES,
            category = DesktopWidgetCategory.SYSTEM,
            titleZh = "快捷方格磁贴",
            titleEn = "Quick Tiles",
            subtitleZh = "圆角毛玻璃快捷方格，一键息屏、分屏、触控板、静音与系统捷径",
            subtitleEn = "Frosted square quick tiles for blackout, split view, trackpad & mute",
            defaultColSpan = 2,
            defaultRowSpan = 2,
            minColSpan = 2,
            minRowSpan = 2,
            maxColSpan = 4,
            maxRowSpan = 3,
            accentColorHex = 0xFF0A84FFL,
            allowMultiple = true,
        ),
    )

    private val systemSpec = DesktopWidgetSpec(
        type = DesktopWidgetType.SYSTEM_APP_WIDGET, category = DesktopWidgetCategory.SYSTEM,
        titleZh = "系统小组件", titleEn = "System widget", subtitleZh = "来自已安装的 Android 应用",
        subtitleEn = "From installed Android apps", defaultColSpan = 4, defaultRowSpan = 3,
        minColSpan = 2, minRowSpan = 2, maxColSpan = 12, maxRowSpan = 7,
        accentColorHex = 0xFF32ADE6L,
    )
    private val communitySpec = DesktopWidgetSpec(
        type = DesktopWidgetType.COMMUNITY_COMPONENT, category = DesktopWidgetCategory.INFO,
        titleZh = "社区组件", titleEn = "Community component",
        subtitleZh = "声明式资源", subtitleEn = "Data-only resource", defaultColSpan = 4, defaultRowSpan = 2,
        minColSpan = 2, minRowSpan = 2, maxColSpan = 8, maxRowSpan = 5, accentColorHex = 0xFF58D6C4L,
    )
    private val specMap = (specs + systemSpec + communitySpec).associateBy { it.type }

    fun specOf(type: DesktopWidgetType): DesktopWidgetSpec =
        specMap[type] ?: specs.first()

    fun specOf(instance: DesktopWidgetInstance): DesktopWidgetSpec = specOf(instance.type, instance.configJson)

    fun specOf(type: DesktopWidgetType, configJson: String): DesktopWidgetSpec {
        val base = specOf(type)
        if (type != DesktopWidgetType.SYSTEM_APP_WIDGET) return base
        return runCatching {
            val json = org.json.JSONObject(configJson)
            val minC = json.optInt("nativeMinCols", base.minColSpan).coerceIn(1, 12)
            // Older instances may have stored a fixed max equal to the default.
            // The host may allocate more space even if the provider does not reflow.
            val maxC = DesktopWidgetGridMath.DEFAULT_GRID_COLS
            val minR = json.optInt("nativeMinRows", base.minRowSpan).coerceIn(1, 7)
            val maxR = DesktopWidgetGridMath.DEFAULT_GRID_ROWS
            base.copy(minColSpan = minC, maxColSpan = maxC, minRowSpan = minR, maxRowSpan = maxR,
                defaultColSpan = json.optInt("nativeDefaultCols", base.defaultColSpan).coerceIn(minC, maxC),
                defaultRowSpan = json.optInt("nativeDefaultRows", base.defaultRowSpan).coerceIn(minR, maxR))
        }.getOrDefault(base)
    }

    fun byCategory(category: DesktopWidgetCategory?): List<DesktopWidgetSpec> =
        if (category == null) specs else specs.filter { it.category == category }
}
