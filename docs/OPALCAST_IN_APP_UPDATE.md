# OpalCast 应用内更新

适用范围：Android 接收端（:receiver）、macOS、Windows；Web 不提供安装器更新入口，OpalDesk 主端现有更新行为保持不变。

## 发布契约

沿用 lengsukq/OpalDesk GitHub Releases。现有流水线允许部分平台发布，因此不能单独依赖 `/releases/latest` 或仓库最新 tag。按稳定版本倒序选择包含本平台实际产物的 Release，跳过 draft、prerelease、无对应资产、debug、unsigned。仅接受严格数字版本（vX.Y.Z），比较版本数字而非字符串，禁止降级。

| 平台 | 稳定更新程序匹配的资产 |
| --- | --- |
| Android | `OpalCast_vX.Y.Z.apk`，独立包名 `io.github.lengsukq.opalcast` |
| macOS | `OpalCast_vX.Y.Z-macos.zip`，内含 OpalCast.app |
| Windows x64 | `OpalCast_vX.Y.Z-windows-x64-setup.exe` |

发布 tag 与实际内嵌版本应一致。Windows MSI、便携 ZIP 和 macOS DMG 可供手动分发，但不能替代上表的资产。主端内测仓库和插件目录各自独立，见[发布渠道](DEVELOPMENT.md)。需要安装 OpalCast 内测包时，从相应内测发布页手动选择。

## 客户端行为

用户在接收端手动检查。客户端从 GitHub Release 列表选择包含精确资产名称、有效 SHA-256 摘要与合法大小的较新稳定版本，跳过插件 Release、预发布及不适用资产。不提供自动安装，也不把下载完成当成升级完成。

| 平台 | 实际更新行为 |
| --- | --- |
| Android | APK 上限 256 MiB；Release JSON 上限 8 MiB；下载时检查实际字节数和 SHA-256，校验包名、签名集合和更高 versionCode；由系统安装器确认。取消或主页面销毁时尝试断开活跃 HTTP 连接，清理未完成文件；已校验 APK 可从关于页面继续安装。 |
| macOS | ZIP 上限 512 MiB；Release JSON 上限 8 MiB；按预计大小限制流式下载，分块计算 SHA-256、显示进度，取消或离开设置时取消任务并回收私有临时目录。校验通过后保存到 Downloads，由用户在 Finder 中查看、解压并退出应用后替换。尚未实现自动解压、bundle 标识/内嵌版本与 Developer ID 校验。 |
| Windows | 原生 Tauri 命令重新读取官方 Release，匹配 x64 setup.exe（当前自动选择不含 MSI），限制大小并校验摘要；使用临时文件，支持进度与取消标记。原生安装器签名、取消即时性和实际 Windows 安装仍需验证。 |
| Web | 不注入原生更新入口，不调用 Tauri 安装器命令。 |

Android 和 macOS 只允许受信任 GitHub HTTPS 地址及跳转域名；取消后不应继续触发安装交接。网络异常可能需要等底层连接超时或退出后才能重新操作。

实现位置：[Android](../receiver/src/io/github/lengsukq/opalcast/ui/CastUpdate.kt)、[macOS](../macos/OpalDeskMac/Sources/OpalDeskMac/UI/CastUpdateView.swift)、[Windows 原生命令](../windows/src-tauri/src/update.rs)与[本地前端入口](../windows/scripts/cast-update.js)。

## 回归检查

- 覆盖多端资产混合、仅主端发布、旧稳定版本、预发布、错误资产、版本降级、摘要错误、断网、下载取消、签名不匹配与重复点击。
- 检查活跃投屏及文件传输期间不重启、不安装；用户确认后才能退出并交接安装。
- Android JVM 测试及 APK 构建；macOS Swift 测试及 app 构建；Windows Rust、前端测试及真实 Windows 安装验证。
- 验证网络更新、异常取消/重试和原生安装时，记录各端版本、下载资产及验证结果。自动化用例、单端构建或仅看到发布页，都不代表其他端已通过验收。
