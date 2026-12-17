# OpalDesk 跨端国际化规范

本文覆盖 Android 主端及 Android、macOS、Windows、Web 控制端。产品展示页的双语内容不使用控制端的资源包。开发时区分**内置词典**（简体中文、英语）与[社区语言包](EXTENSION_CENTER.md)，不要把“可以安装译文”理解成整套界面已有官方译本。

## 1. 语言选择与逐键回退

用户可在每个客户端单独设置第一、第二、第三语言，空列表跟随系统或浏览器。迁移时保留旧的显式选择。安装语言包不会自动改顺序；停用或卸载也不清空已选语言。语言标签按 BCP 47 规范化、去重。

每个允许翻译的键独立查找：

1. 在当前优先项中先查精确标签，再查同语言、同书写体系的兼容变体，例如 `zh-TW` 可匹配 `zh-Hant`，`pt-BR` 可匹配 `pt`。社区词条不在繁简之间互借，也不直接跳到另一个地区。
2. 该项有匹配的内置译文时可以使用。找不到有效值就试下一优先项；空文案、错误参数或无效格式不能阻断回退。
3. 优先项用尽后由客户端使用可信内置文案。以 [Android 规则](../shared/localization/src/io/github/lengsukq/opaldesk/l10n/LanguagePriority.kt)为例，首选中文时最终尝试简中、英语，否则使用英语。

例如用户选择日语 → 繁中 → 英语。新功能缺日语译文但有合规的繁中词条时，只有该键显示繁中，其他日语词条照常使用。授权、设备信任等受保护文案不进入这条社区翻译路径。

## 2. 客户端边界

- Android：主端与独立接收端共用语言优先级和数据包规则，但分别保存偏好。资源键分 `android-host`、`android-cast` 等命名空间。旧资源的位置参数导出为 `{arg1}`、`{arg2}` 等具名参数，类型和名字都要匹配。
- Web / Windows：共同维护 [词典解析](../site/cast/js/i18n.js)、[语言排序](../site/cast/js/language_priority.js)和[保护键策略](../site/cast/js/language_key_policy.js)，不要修改构建生成的 `windows/dist/`。浏览器/WebView 各自存储选择。Windows 原生托盘只接收“显示控制台、显示工具栏、手机文件、存储分析”四项经校验的纯文本标题；命令 ID、快捷键、退出、拨号及安全提示由客户端控制。
- macOS：使用 SwiftPM 编译词表和[语言包解析器](../macos/OpalDeskMac/Sources/OpalDeskCore/Localization/MacLanguagePacks.swift)。只导入明确审核、验签和摘要均通过的资源，详见[本地导入与格式规则](../macos/OpalDeskMac/LANGUAGE-PACKS.md)。

## 3. 术语表

| 简体中文 | English |
| --- | --- |
| 跟随系统 | Follow System |
| 简体中文 | Simplified Chinese |
| 控制台 | Console |
| 桌面工作站 | Desktop Workstation |
| 激活引擎 | Activate Engine |
| 无线投屏 | Wireless Cast |
| 独立小窗 | Standalone Window |
| 物理息屏 | Host Screen Off |
| 通知中心 | Notification Center |
| 媒体控制 | Media Controls |
| 蓝牙附近发现 | BLE Nearby Discovery |
| 诊断日志 | Diagnostics Log |
| 问题反馈 | Report Issue |

以下名称保持原样：OpalDesk、OpalCast、DeX、Wayland、WebCodecs、VirtualDisplay、ADB、Shizuku、mDNS、H.264、HEVC、AAC、APK、USB-C 和 HDMI。

## 4. 增加词条与回归

先在目标端定义稳定语义键、内置译文和参数类型，再核对[各端导出命令](EXTENSION_CENTER.md)生成的普通词条表。安全确认、密码、授权、信任及安装来源留在受保护资源中。翻译只能提供文本，不能提供 URL、HTML、动作、Intent、正则或格式程序。不要根据一次导出的数量判断后续版本的翻译覆盖率。

检查新旧偏好迁移、缺包与重装、长文案和窄屏、RTL 方向、参数隔离、复数、受保护词条不可覆盖，以及关闭网络时的默认显示。Web 使用浏览器 Intl，Android Cast API 21–23 的复数降级为 one/other；不要假定所有平台都具备相同的复数能力。Web/Windows 可在仓库根目录运行 `node --test site/cast/test/resource_language.test.mjs`。
