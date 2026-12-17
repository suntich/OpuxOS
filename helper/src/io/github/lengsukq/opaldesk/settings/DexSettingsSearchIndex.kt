package io.github.lengsukq.opaldesk.settings

import java.util.Locale
import io.github.lengsukq.opaldesk.ui.packText

/** Stable navigation identity. Search text and translations never decide which row to reveal. */
internal enum class SettingId(
    val category: DexSettingsCategory,
    val titleZh: String,
    val titleEn: String,
    val keywords: String = "",
    private val needsConnection: Boolean = false,
) {
    PROFILE_SLOTS(DexSettingsCategory.APPEARANCE, "桌面配置槽位", "Desktop profiles", "桌面配置插槽 (1–5) 切换 保存 slot profile slots (1–5)"),
    STARTUP_MODE(DexSettingsCategory.APPEARANCE, "默认启动模式", "Default startup mode", "槽位 插槽 启动 桌面 台前调度 多任务 launch slot stage multitask"),
    AUTO_RESTORE(DexSettingsCategory.APPEARANCE, "工作区记忆", "Workspace memory",
        "自动恢复桌面布局 保存布局 继续上次 工作区模板 Auto-restore Desktop Layout resume templates"),
    AUTO_MATCH(DexSettingsCategory.APPEARANCE, "按显示设备自动匹配槽位", "Auto-match slot by display", "按显示设备自动匹配插槽"),
    WIDGETS(DexSettingsCategory.APPEARANCE, "桌面小组件", "Desktop Widgets"),
    WIDGET_STORE(DexSettingsCategory.APPEARANCE, "组件商店", "Widget Store"),
    EDIT_DESKTOP(DexSettingsCategory.APPEARANCE, "编辑桌面", "Edit Desktop"),
    LANGUAGE(DexSettingsCategory.APPEARANCE, "应用语言", "Language"),
    DOCK_POSITION(DexSettingsCategory.DOCK, "显示与位置", "Visibility & placement", "Dock 位置 Dock Position"),
    BAR_LAYOUT(DexSettingsCategory.DOCK, "工具栏布局", "Toolbar layout", "布局与工具栏 顶栏 窗口栏 Dock 编辑 排序 添加 移除 layout & toolbars"),
    BAR_APPEARANCE(DexSettingsCategory.DOCK, "图标与菜单栏外观", "Icons & menu bar appearance",
        "图标风格 图标样式 顶栏 Dock 底栏 网络 Wi-Fi WiFi 通知 电池 电量 充电 时间 日期 秒数 时钟 星期 标题 12 小时 24 小时 图标与菜单栏外观 icon style date clock seconds notifications network battery time title"),
    DOCK_VISIBLE(DexSettingsCategory.DOCK, "显示 Dock 栏", "Show Dock"),
    TOP_VISIBLE(DexSettingsCategory.DOCK, "显示顶部菜单栏", "Show Top Menu Bar"),
    DOCK_EDGE(DexSettingsCategory.DOCK, "Dock 停靠边缘", "Dock Edge", "Dock 位置"),
    ORB(DexSettingsCategory.DOCK, "小白点模式", "Floating Orb", "悬浮球"),
    ORB_ENABLE(DexSettingsCategory.DOCK, "启用小白点模式", "Enable Floating Orb"),
    ORB_OPACITY(DexSettingsCategory.DOCK, "小白点透明度", "Orb Opacity"),
    ORB_SNAP(DexSettingsCategory.DOCK, "靠边自动吸附", "Auto-snap to edge"),
    ORB_HOVER(DexSettingsCategory.DOCK, "鼠标悬浮自动展开", "Expand on pointer hover"),
    ORB_DIM(DexSettingsCategory.DOCK, "闲置半透明", "Dim when idle"),
    DOCK_STYLE(DexSettingsCategory.DOCK, "Dock 尺寸与外观", "Dock size & style"),
    DOCK_SIZE(DexSettingsCategory.DOCK, "Dock 尺寸", "Dock Size", "底栏尺寸 缩放"),
    DOCK_GLASS(DexSettingsCategory.DOCK, "玻璃质感", "Glass Finish"),
    DOCK_PILL(DexSettingsCategory.DOCK, "悬浮胶囊样式", "Floating Pill Style"),
    DOCK_HIDE(DexSettingsCategory.DOCK, "自动隐藏 Dock", "Auto-hide Dock", "自动隐藏底栏 延时 delay"),
    DOCK_ELEMENTS(DexSettingsCategory.DOCK, "底栏元素", "Dock Elements"),
    DOCK_SEARCH(DexSettingsCategory.DOCK, "Dock 搜索图标", "Dock search icon", "显示搜索图标 Show Search Button"),
    DOCK_SETTINGS(DexSettingsCategory.DOCK, "Dock 设置图标", "Dock settings icon", "显示设置图标 Show Settings Button"),
    DOCK_RUNNING(DexSettingsCategory.DOCK, "显示运行中应用", "Show Running Apps"),
    DOCK_DOTS(DexSettingsCategory.DOCK, "显示运行指示点", "Show Running Dots"),
    DOCK_RESET(DexSettingsCategory.DOCK, "恢复默认 Dock", "Reset Default Dock"),
    DISPLAY(DexSettingsCategory.DISPLAY_CAST, "分辨率、DPI 与帧率", "Display & DPI", "清晰度 画质 resolution quality fps density"),
    FPS(DexSettingsCategory.DISPLAY_CAST, "目标帧率 (FPS)", "Target FPS"),
    WINDOW_DPI(DexSettingsCategory.DISPLAY_CAST, "窗口内容 DPI 缩放", "Window DPI Scale"),
    CUSTOM_DPI(DexSettingsCategory.DISPLAY_CAST, "全局自定义 DPI", "Global Custom DPI"),
    CLARITY(DexSettingsCategory.DISPLAY_CAST, "窗口渲染清晰度", "Window Clarity"),
    EXTERNAL_SCALE(DexSettingsCategory.DISPLAY_CAST, "外接桌面界面缩放", "External UI Scale"),
    DESKTOP_SCALE(DexSettingsCategory.DISPLAY_CAST, "桌面界面缩放", "Desktop UI scale"),
    LOCAL_SCALE(DexSettingsCategory.DISPLAY_CAST, "本机桌面界面缩放", "Local UI Scale"),
    WIRED(DexSettingsCategory.DISPLAY_CAST, "有线外接屏", "Wired display", "外接屏自动模式 独立演示 投影 projection presentation"),
    WIRED_ROTATION(DexSettingsCategory.DISPLAY_CAST, "有线外接屏旋转（USB-C / DP）", "Wired display rotation (USB-C / DP)", "方向 rotate"),
    WIRED_COMPAT(DexSettingsCategory.DISPLAY_CAST, "有线外屏稳定兼容模式", "Wired display compatibility", "有线外接屏兼容性 稳定 stability"),
    NATIVE_OUTPUT(DexSettingsCategory.DISPLAY_CAST, "外接屏原生 1:1 输出", "External Native 1:1"),
    AUTO_RESOLUTION(DexSettingsCategory.DISPLAY_CAST, "自动应用自定义分辨率", "Auto-apply Custom Resolution"),
    WIRELESS(DexSettingsCategory.DISPLAY_CAST, "无线投屏", "Wireless Cast", "无线投屏与联动"),
    WIFI(DexSettingsCategory.DISPLAY_CAST, "无线投屏服务 (Wi-Fi TLS)", "Wireless Cast (Wi-Fi TLS)"),
    BITRATE(DexSettingsCategory.DISPLAY_CAST, "默认投屏码率", "Default Cast Bitrate"),
    CAST_AUDIO_QUALITY(DexSettingsCategory.DISPLAY_CAST, "投屏音质", "Cast audio quality", "投屏音频质量 音频码率"),
    CAST_AUTOMATION(DexSettingsCategory.DISPLAY_CAST, "投屏与外接联动", "Casting & display actions"),
    BLACKOUT_MODE(DexSettingsCategory.DISPLAY_CAST, "息屏方式", "Screen-off mode", "物理息屏 真正息屏 伪息屏 黑屏 blackout"),
    BLACKOUT(DexSettingsCategory.DISPLAY_CAST, "外接/投屏时自动息屏", "Auto screen-off on cast"),
    HOST_SCREEN_POWER(DexSettingsCategory.DISPLAY_CAST, "手机主屏电源", "Host Screen Power", needsConnection = true),
    TRACKPAD_AUTO(DexSettingsCategory.DISPLAY_CAST, "外接时自动打开触控板", "Auto-open Trackpad"),
    AUTO_DEX(DexSettingsCategory.APPEARANCE, "打开应用自动进入 DeX 模式", "Auto-Enter DeX on Launch"),
    AUDIO_OUTPUT(DexSettingsCategory.AUDIO, "音频输出与投屏", "Audio Output"),
    AUDIO_ROUTE(DexSettingsCategory.AUDIO, "投屏音频分流模式", "Cast Audio Routing Mode"),
    MIC(DexSettingsCategory.AUDIO, "接收端麦克风回传", "Remote Microphone", "允许远端麦克风回传 mic uplink"),
    CAMERA(DexSettingsCategory.AUDIO, "虚拟摄像头回传", "Remote Camera", "允许 Root 摄像头映射 camera mapping"),
    NOTIFICATION_ACCESS(DexSettingsCategory.AUDIO, "通知与媒体权限", "Notification Access"),
    IME(DexSettingsCategory.INPUT_IME, "输入法", "Input Method"),
    LOCKED_IME(DexSettingsCategory.INPUT_IME, "锁定输入法", "Preferred input method", "固定键盘 locked ime"),
    IME_LOCATION(DexSettingsCategory.INPUT_IME, "输入法显示位置", "Keyboard Display Location"),
    PERIPHERALS(DexSettingsCategory.INPUT_IME, "键鼠与快捷键", "Keys & shortcuts", "外接设备与快捷键 External Input & Shortcuts"),
    KEY_BINDINGS(DexSettingsCategory.INPUT_IME, "键鼠映射", "Key & Mouse Bindings"),
    POINTER(DexSettingsCategory.INPUT_IME, "鼠标与触控板", "Mouse & trackpad", "指针 光标 pointer cursor"),
    EXTERNAL_INPUT(DexSettingsCategory.INPUT_IME, "外设绑定与路由", "Peripheral binding & routing"),
    TRACKPAD_SPEED(DexSettingsCategory.INPUT_IME, "虚拟触控板灵敏度", "Virtual Trackpad Speed", "触控板与指针灵敏度 Trackpad & Pointer Speed"),
    MOUSE_TARGET(DexSettingsCategory.INPUT_IME, "外接鼠标默认目标屏", "Default Mouse Target"),
    PERIPHERAL_ROUTING(DexSettingsCategory.LABS, "原生外设路由（Beta）", "Native Peripheral Routing (Beta)", "实验室 labs 触控 笔 pen touch"),
    GLOBAL_PERIPHERAL_BINDING(DexSettingsCategory.INPUT_IME, "外接桌面全局绑定", "Bind Peripherals to External Desktop"),
    PERIPHERAL_DIAG(DexSettingsCategory.INPUT_IME, "外接设备诊断", "Peripheral Diagnostics"),
    EXTERNAL_GESTURES(DexSettingsCategory.LABS, "外接屏导航手势（Beta）", "External Navigation Gestures (Beta)", "边缘 四指 edge gestures"),
    SHORTCUTS(DexSettingsCategory.INPUT_IME, "全局快捷键", "Global Shortcuts"),
    TOUCH_GESTURES(DexSettingsCategory.INPUT_IME, "桌面触控手势", "Desktop touch gestures"),
    MULTI_TOUCH(DexSettingsCategory.INPUT_IME, "启用多指手势", "Enable multi-touch gestures"),
    WINDOWS(DexSettingsCategory.WINDOWS, "窗口行为", "Window behavior", "窗口与多任务 Windows & Multitasking"),
    WINDOW_SIZE(DexSettingsCategory.WINDOWS, "默认应用窗口尺寸", "Default App Window Size"),
    ORIENTATION(DexSettingsCategory.WINDOWS, "跟随应用方向请求", "Follow App Orientation"),
    WINDOW_MEMORY(DexSettingsCategory.WINDOWS, "窗口记忆", "Remember App Window"),
    CURRENT_MODE(DexSettingsCategory.WINDOWS, "当前工作模式", "Current workspace mode", "DeX 桌面 切换模式 switch mode"),
    STAGE_LAYOUT(DexSettingsCategory.WINDOWS, "台前调度布局", "Stage Manager layout", "任务组 缩略图 预览"),
    STAGE_TOP(DexSettingsCategory.WINDOWS, "台前调度 · 顶部菜单栏", "Stage Manager · Menu bar", "台前调度 顶栏"),
    STAGE_DOCK(DexSettingsCategory.WINDOWS, "台前调度 · Dock 栏", "Stage Manager · Dock", "台前调度 底栏"),
    STAGE_RAIL(DexSettingsCategory.WINDOWS, "台前调度 · 预览栏位置", "Stage Manager · Preview rail", "缩略图 侧边栏 任务组 位置 thumbnails"),
    STAGE_AUTO_HIDE(DexSettingsCategory.WINDOWS, "自动隐藏任务组缩略图", "Auto-hide recent groups", "隐藏预览栏 台前调度"),
    STAGE(DexSettingsCategory.WINDOWS, "台前调度", "Stage Manager"),
    MULTITASK(DexSettingsCategory.WINDOWS, "多任务工作区", "Multitasking Workspace", "主窗口 预览 拖动 多任务模式 preview"),
    SWAP_HEADER(DexSettingsCategory.WINDOWS, "互换窗口左右按钮", "Swap Window Header Buttons"),
    KEEP_LAYOUT(DexSettingsCategory.APPEARANCE, "退出时记住窗口布局", "Keep Layout on Exit"),
    RESOURCES(DexSettingsCategory.WINDOWS, "窗口与资源管理", "Window resources", "虚拟屏 配额 性能 内存 休眠 vd budget memory"),
    RESOURCE_MODE(DexSettingsCategory.WINDOWS, "智能资源调度", "Smart resource management", "省内存 性能优先 performance"),
    WINDOW_QUOTA(DexSettingsCategory.WINDOWS, "活跃窗口上限", "Active window limit", "并发活跃窗口配额 VirtualDisplay Active Window Pool Quota"),
    INPUT_COMPAT(DexSettingsCategory.INPUT_IME, "输入兼容性", "Input compatibility"),
    INPUT_BACKEND(DexSettingsCategory.INPUT_IME, "输入后端", "Input backend", "窗口输入注入后端 智能自动 系统直通 UHID window input backend"),
    MOUSE_INPUT(DexSettingsCategory.INPUT_IME, "鼠标输入模式", "Mouse Input Mode", "鼠标兼容模式 原生鼠标 触摸兼容 Mouse Compatibility"),
    MAINTENANCE(DexSettingsCategory.APPEARANCE, "应用排列与桌面图标", "App order & desktop icons", "桌面与维护 Desktop & Maintenance"),
    SORT_APPS(DexSettingsCategory.APPEARANCE, "按常用频率排序应用", "Sort Apps by Usage"),
    GUIDE_ICON(DexSettingsCategory.APPEARANCE, "显示桌面使用指南图标", "Show Guide Icon"),
    SETTINGS_ICON(DexSettingsCategory.APPEARANCE, "显示桌面 DeX 设置图标", "Show desktop DeX Settings icon", "显示桌面设置图标 DeX 设置快捷方式 Show desktop settings icon"),
    ENGINE(DexSettingsCategory.SYSTEM_DIAG, "引擎与激活", "Engine & Activation"),
    SHIZUKU(DexSettingsCategory.SYSTEM_DIAG, "启动时自动通过 Shizuku 激活", "Auto-activate via Shizuku"),
    ROOT(DexSettingsCategory.SYSTEM_DIAG, "启动时自动尝试 Root 激活", "Auto-activate via Root"),
    DIAGNOSTICS(DexSettingsCategory.SYSTEM_DIAG, "诊断与帮助", "Diagnostics & Help"),
    LOGS(DexSettingsCategory.SYSTEM_DIAG, "上传诊断日志", "Upload Logs"),
    FAQ(DexSettingsCategory.SYSTEM_DIAG, "常见问题 FAQ", "FAQ"),
    PROTOCOL(DexSettingsCategory.SYSTEM_DIAG, "协议版本", "Protocol version"),
    UPDATES(DexSettingsCategory.ABOUT, "在主控台管理更新", "Manage updates in console", "检查升级 版本更新 check update"),
    VERSION(DexSettingsCategory.ABOUT, "应用版本", "Version"),
    BUILD(DexSettingsCategory.ABOUT, "构建号", "Build number"),
    REPO(DexSettingsCategory.ABOUT, "GitHub 仓库", "GitHub repository"),
    PLUGIN_CENTER(DexSettingsCategory.PLUGINS, "插件中心", "Plugin Center", "官方插件中心 Official plugins"),
    MOONLIGHT(DexSettingsCategory.LABS, "Moonlight 串流", "Moonlight streaming", "投屏协议 发送 低延迟 plugin protocol beta"),
    LABS_OVERVIEW(DexSettingsCategory.LABS, "实验室", "Labs", "Beta 内测 实验性 投屏协议 低延迟 experimental lab low latency"),
    USB_TETHER(DexSettingsCategory.LABS, "USB 网络共享直连", "USB tethering", "实验性 USB 网络共享 (Beta) 有线 无 ADB RNDIS beta"),
    PREFER_AV1(DexSettingsCategory.LABS, "优先 AV1 接收", "Prefer AV1 when receiving", "优先 AV1 接收（内测） Receive with AV1 (Beta) 硬件解码 画质 codec"),
    IPV6(DexSettingsCategory.PLUGINS, "IPv6 公网远程控制", "IPv6 public remote access"),
    DDNS(DexSettingsCategory.PLUGINS, "DDNS 动态域名", "DDNS Dynamic DNS"),
    ACCENT(DexSettingsCategory.THEME, "主题强调色", "Accent color"),
    RESET_ACCENT(DexSettingsCategory.THEME, "恢复默认强调色", "Reset accent"),
    APPEARANCE_WALLPAPER(DexSettingsCategory.APPEARANCE, "主题与壁纸", "Theme & Wallpaper"),
    THEME_WALLPAPER(DexSettingsCategory.THEME, "主题与壁纸", "Theme & Wallpaper", "外观 深色 浅色 暗色 跟随系统 appearance dark light"),
    ICON_STYLE(DexSettingsCategory.THEME, "应用图标风格", "App icon style"),
    SCHEMES(DexSettingsCategory.THEME, "主题方案", "Theme schemes"),
    CUSTOM_WALLPAPER(DexSettingsCategory.THEME, "自定义壁纸", "Custom wallpaper"),
    VIDEO_WALLPAPER(DexSettingsCategory.THEME, "动态视频壁纸", "Video wallpaper"),
    CHROME_SPEED(DexSettingsCategory.THEME, "窗口动画速度", "Window animation speed", "动效速度 动画倍率 motion speed"),
    CHROME_SHRINK(DexSettingsCategory.THEME, "关闭时收缩", "Shrink on close", "收缩幅度 缩小 close shrink amount"),
    CHROME_GLASS(DexSettingsCategory.THEME, "玻璃通透度", "Glass transparency", "玻璃透明度 毛玻璃 磨砂 opacity frosted glass");

    // Several routes intentionally lead to the same control.
    val anchor: SettingId get() = when (this) {
        APPEARANCE_WALLPAPER -> THEME_WALLPAPER
        VIDEO_WALLPAPER -> CUSTOM_WALLPAPER
        DDNS -> IPV6
        else -> this
    }

    fun title(isZh: Boolean) = packText("settings.item." + name.lowercase(Locale.ROOT), titleEn, titleZh, isZh)
    fun available(connected: Boolean) = !needsConnection || connected
    val searchText = "$titleZh $titleEn $keywords".lowercase(Locale.ROOT)
}

internal object DexSettingsSearchIndex {
    // Preserve aliases for matching, but show each physical control only once.
    fun destinations(query: String, connected: Boolean): List<SettingId> =
        search(query, connected).map { if (it.category != it.anchor.category) it.anchor else it }
            .distinctBy { it.anchor }

    fun search(query: String, connected: Boolean = false): List<SettingId> {
        val normalized = query.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return emptyList()
        val terms = normalized.split(Regex("\\s+"))
        return SettingId.entries.filter { result ->
            val labels = result.searchText + " " + result.title(false).lowercase(Locale.ROOT)
            result.available(connected) && terms.all { it in labels }
        }.sortedBy { result ->
            when {
                result.titleZh.equals(normalized, true) || result.titleEn.equals(normalized, true) -> 0
                result.titleZh.startsWith(normalized, true) || result.titleEn.startsWith(normalized, true) -> 1
                else -> 2
            }
        }
    }
}
