package io.github.lengsukq.opaldesk.settings

import androidx.compose.ui.graphics.Color
import io.github.lengsukq.opaldesk.prefs.OpalLocalePolicy
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import java.util.Locale

enum class DexSettingsCategory {
    APPEARANCE,
    THEME,
    DOCK,
    DISPLAY_CAST,
    AUDIO,
    INPUT_IME,
    WINDOWS,
    SYSTEM_DIAG,
    PLUGINS,
    ABOUT,
    LABS,
}

enum class DexSettingsLayoutMode {
    COMPACT_PHONE,
    MEDIUM_TABLET,
    EXPANDED_PC,
}

/**
 * Pure responsive layout breakpoint classifier for DeX Settings:
 * - `< 520.dp`: single-pane phone flow (category list -> detail page)
 * - `520.dp..719.dp`: compact tablet dual-pane (172.dp sidebar)
 * - `>= 720.dp`: full PC / external monitor macOS-style dual-pane (214.dp sidebar)
 */
fun computeDexSettingsLayoutMode(widthDp: Float): DexSettingsLayoutMode = when {
    widthDp < 520f -> DexSettingsLayoutMode.COMPACT_PHONE
    widthDp < 720f -> DexSettingsLayoutMode.MEDIUM_TABLET
    else -> DexSettingsLayoutMode.EXPANDED_PC
}

data class DexSettingsCategoryMeta(
    val category: DexSettingsCategory,
    val titleZh: String,
    val titleEn: String,
    val subtitleZh: String,
    val subtitleEn: String,
    val keywords: List<String>,
    val badgeColor: Color,
    val glyph: ChromeGlyph,
) {
    fun title(isZh: Boolean): String = io.github.lengsukq.opaldesk.ui.packText(
        "settings.group." + category.name.lowercase(java.util.Locale.ROOT) + ".title", titleEn, titleZh, isZh)
    fun subtitle(isZh: Boolean): String = io.github.lengsukq.opaldesk.ui.packText(
        "settings.group." + category.name.lowercase(java.util.Locale.ROOT) + ".subtitle", subtitleEn, subtitleZh, isZh)
}

object DexSettingsCatalog {
    val allMeta: List<DexSettingsCategoryMeta> = listOf(
        DexSettingsCategoryMeta(
            category = DexSettingsCategory.APPEARANCE,
            titleZh = "桌面与启动",
            titleEn = "Desktop & Startup",
            subtitleZh = "槽位、工作区记忆、小组件与应用语言",
            subtitleEn = "Profiles, workspace memory, widgets & language",
            keywords = listOf(
                "外观与桌面", "插槽", "应用列表", "排序", "指南", "方案", "组件", "商店", "语言", "中文", "英文",
                "appearance & desktop", "drawer", "sort", "slot", "profile", "widget", "language", "locale",
            ),
            badgeColor = Color(0xFF0A84FF),
            glyph = ChromeGlyph.HOME_HOUSE,
        ),
        DexSettingsCategoryMeta(
            category = DexSettingsCategory.THEME,
            titleZh = "主题与壁纸",
            titleEn = "Theme & Wallpaper",
            subtitleZh = "深浅模式、配色、应用图标与窗口动效",
            subtitleEn = "Light & dark, accent color, app icons & motion",
            keywords = listOf("外观", "浅色", "深色", "暗色", "appearance", "dark", "light", "motion", "强调色", "颜色", "图标风格", "主题中心", "theme center", "accent", "icon style", "theme scheme"),
            badgeColor = Color(0xFFAF52DE),
            glyph = ChromeGlyph.HOME_DESKTOP,
        ),
        DexSettingsCategoryMeta(
            category = DexSettingsCategory.DOCK,
            titleZh = "顶栏与 Dock 栏",
            titleEn = "Top Bar & Dock",
            subtitleZh = "显示与位置、图标、组件排列与悬浮球",
            subtitleEn = "Visibility, placement, icons, layout & orb",
            keywords = listOf(
                "图标风格", "图标样式", "icon style", "Wi-Fi", "电量", "顶栏", "顶部栏", "菜单栏", "状态栏", "topbar", "top bar", "menubar", "menu bar", "status bar",
                "dock", "底栏", "任务栏", "尺寸", "紧凑", "标准", "大号", "悬浮", "贴边", "自动隐藏", "搜索", "设置",
                "玻璃", "磨砂", "通透", "指示点", "小白点", "悬浮球", "吸附", "半透明",
                "taskbar", "size", "floating", "autohide", "glass", "frosted", "orb", "snap", "hover", "dim",
            ),
            badgeColor = Color(0xFF5856D6),
            glyph = ChromeGlyph.CONTROL_CENTER,
        ),
        DexSettingsCategoryMeta(
            category = DexSettingsCategory.DISPLAY_CAST,
            titleZh = "显示与投屏",
            titleEn = "Display & Casting",
            subtitleZh = "界面缩放、画质、外接屏与投屏联动",
            subtitleEn = "Clarity, DPI, FPS, wireless cast & auto screen-off",
            keywords = listOf(
                "显示", "有线", "旋转", "分辨率", "清晰度", "dpi", "缩放", "帧率", "fps", "投屏", "无线", "码率", "息屏", "黑屏", "触控板", "外接",
                "display", "resolution", "scale", "refresh", "cast", "wifi", "bitrate", "blackout", "trackpad", "external",
            ),
            badgeColor = Color(0xFF0284C7),
            glyph = ChromeGlyph.EXTERNAL_MONITOR,
        ),
        DexSettingsCategoryMeta(
            category = DexSettingsCategory.AUDIO,
            titleZh = "音频与媒体",
            titleEn = "Audio & Media",
            subtitleZh = "音频分流、麦克风、摄像头与通知权限",
            subtitleEn = "Phone speaker, cast audio routing & media permissions",
            keywords = listOf(
                "音频", "声音", "扬声器", "本机播放", "便携屏", "静音", "分流", "麦克风", "摄像头", "camera", "媒体", "通知使用权",
                "audio", "sound", "speaker", "mute", "route", "split", "mic", "media", "notification",
            ),
            badgeColor = Color(0xFFFF375F),
            glyph = ChromeGlyph.MIC,
        ),
        DexSettingsCategoryMeta(
            category = DexSettingsCategory.INPUT_IME,
            titleZh = "键鼠与输入法",
            titleEn = "Input & Keyboard",
            subtitleZh = "键鼠映射、手势、外设绑定与输入兼容性",
            subtitleEn = "Key bindings, gestures, peripherals & compatibility",
            keywords = listOf(
                "输入法", "键盘", "锁定", "键鼠", "映射", "鼠标", "触控板", "灵敏度", "快捷键", "uhid", "backend", "输入后端", "外设", "指针",
                "ime", "keyboard", "lock", "binding", "mouse", "pointer", "trackpad", "sensitivity", "shortcut",
                "手势", "多指", "gestures", "touch", "数位板", "数位屏", "触控笔", "手柄", "tablet", "stylus", "gamepad",
            ),
            badgeColor = Color(0xFFFF9F0A),
            glyph = ChromeGlyph.KEYBOARD,
        ),
        DexSettingsCategoryMeta(
            category = DexSettingsCategory.WINDOWS,
            titleZh = "窗口与多任务",
            titleEn = "Windows & Multitasking",
            subtitleZh = "当前模式、台前调度预览栏与窗口行为",
            subtitleEn = "Current mode, Stage Manager previews & window behavior",
            keywords = listOf(
                "窗口", "多任务", "分屏", "缩放", "布局", "恢复", "虚拟屏", "配额", "资源调度", "按钮", "互换", "红绿灯", "标题栏", "台前调度", "任务组", "stage manager", "task groups",
                "window", "multitask", "snap", "layout", "restore", "quota", "vd", "resource", "swap", "header", "traffic",
            ),
            badgeColor = Color(0xFF30D158),
            glyph = ChromeGlyph.EXPOSE,
        ),
        DexSettingsCategoryMeta(
            category = DexSettingsCategory.PLUGINS,
            titleZh = "插件中心",
            titleEn = "Plugins",
            subtitleZh = "按需安装、更新与插件配置",
            subtitleEn = "Install, update & configure extensions",
            keywords = listOf("插件", "扩展", "moonlight", "ipv6", "ddns", "plugin", "extension"),
            badgeColor = Color(0xFFAF52DE),
            glyph = ChromeGlyph.APPS_GRID,
        ),
        DexSettingsCategoryMeta(
            category = DexSettingsCategory.SYSTEM_DIAG,
            titleZh = "主机引擎与诊断",
            titleEn = "Engine & Diagnostics",
            subtitleZh = "Shizuku/守护进程状态、日志上传与常见问题",
            subtitleEn = "Shizuku/daemon status, logs & troubleshooting",
            keywords = listOf(
                "引擎", "守护进程", "shizuku", "root", "诊断", "日志", "上传", "faq", "帮助", "协议",
                "engine", "daemon", "diagnostics", "logs", "upload", "help", "protocol",
            ),
            badgeColor = Color(0xFF64748B),
            glyph = ChromeGlyph.CONSOLE,
        ),
        DexSettingsCategoryMeta(
            category = DexSettingsCategory.LABS,
            titleZh = "实验室",
            titleEn = "Labs",
            subtitleZh = "投屏、解码与有线桌面实验",
            subtitleEn = "Casting, decoding & wired desktop experiments",
            keywords = listOf("Beta", "实验", "内测", "USB 网络共享", "AV1", "Moonlight", "latency", "低延迟"),
            badgeColor = Color(0xFFB56830),
            glyph = ChromeGlyph.CONTROL_CENTER,
        ),
        DexSettingsCategoryMeta(
            category = DexSettingsCategory.ABOUT,
            titleZh = "关于与更新",
            titleEn = "About & updates",
            subtitleZh = "应用版本、构建号与 GitHub 仓库",
            subtitleEn = "Version, build number & GitHub repository",
            keywords = listOf("关于 OpalDesk", "About OpalDesk", "软件信息", "源码", "开源", "software", "source code", "release"),
            badgeColor = Color(0xFF526AA3),
            glyph = ChromeGlyph.SETTINGS,
        ),
    )

    private val byCategory: Map<DexSettingsCategory, DexSettingsCategoryMeta> =
        allMeta.associateBy { it.category }

    fun metaOf(category: DexSettingsCategory): DexSettingsCategoryMeta =
        byCategory[category] ?: allMeta.first()

    fun filterCategories(query: String): List<DexSettingsCategory> {
        val needle = query.trim().lowercase(Locale.ROOT)
        if (needle.isEmpty()) return DexSettingsCategory.entries
        return allMeta.filter { meta ->
            meta.titleZh.lowercase(Locale.ROOT).contains(needle) ||
                meta.titleEn.lowercase(Locale.ROOT).contains(needle) ||
                meta.subtitleZh.lowercase(Locale.ROOT).contains(needle) ||
                meta.subtitleEn.lowercase(Locale.ROOT).contains(needle) ||
                meta.keywords.any { it.lowercase(Locale.ROOT).contains(needle) }
        }.map { it.category }
    }
}

fun DexSettingsCategory.meta(): DexSettingsCategoryMeta = DexSettingsCatalog.metaOf(this)

fun DexSettingsCategory.displayTitle(isZh: Boolean): String = meta().title(isZh)

fun DexSettingsCategory.displaySubtitle(isZh: Boolean): String = meta().subtitle(isZh)

fun filterDexSettingsCategories(query: String): List<DexSettingsCategory> =
    DexSettingsCatalog.filterCategories(query)

internal fun isDexSettingsZh(languagePref: String): Boolean {
    val effective = OpalLocalePolicy.resolveEffectiveLanguageTag(
        pref = languagePref,
        systemLanguageTags = OpalLocalePolicy.readSystemLanguageTags(),
    )
    return effective == OpalLocalePolicy.LANG_ZH_CN
}
