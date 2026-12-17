# OpalCast Windows 控制端

Windows 客户端面向 Windows 10/11 x64，基于 Tauri v2 与 WebView2。它复用 `site/cast/` 的 Web 接收界面，并通过 Rust 原生层增加局域网发现、证书信任、USB ADB 转发、文件与剪贴板等桌面集成。

下载请查看 [最新正式版](https://github.com/lengsukq/OpalDesk/releases/latest) 或 [内测发布频道](https://github.com/Su163/OpalDesk/releases)。内置 ADB 和便携 ZIP 等能力以对应版本的发布说明和实际资产为准。

## 功能

- 通过 mDNS 发现局域网内的 OpalDesk 主机，也可以手动连接。
- 首次连接需确认主机身份；按完整 TLS 证书指纹保存信任，地址变化只更新连接路径。
- 在 WebView2 与主机 TLS/WebSocket 会话间建立本地桥接，无需用户绕过浏览器证书提示。
- 支持内置 ADB，默认无需安装 SDK；保留自定义路径与系统 SDK 回退，支持 USB forwarding 和无线调试连接主机守护进程。
- 复用 Web 接收界面处理视频、音频、输入、剪贴板、文件及可选远端媒体功能。
- 独立应用窗口用标题栏提供返回、置顶、静音和“更多”（比例、DPI、截图、录制和全屏）。可拖动应用名移动小窗，最小化、最大化和关闭仍使用系统按钮。系统不支持合并标题栏时，操作区固定在视频上方，不遮挡画面。
- 已认证的主桌面投屏优先使用[原生标题栏](src-tauri/src/commands/cast_titlebar.rs)，由[共享前端](../site/cast/js/cast_native_titlebar.js)判断窗口状态。非预览、非原生全屏且标题栏可用时，默认不再叠一条浮动工具栏；用户单独设置显示或隐藏时，以明确选择为准。
- 统一设备工作台、后台连接、文件任务、断点续传及设备归属，文件操作不要求同时开启投屏。

HEVC 解码、摄像头/麦克风、剪贴板和全屏行为会受 Windows 版本、WebView2、设备硬件与主机设置影响。AV1 取决于 WebView2 和设备实际解码能力；不支持时优先使用 H.264/HEVC。全屏、输入、硬件解码和多设备切换仍需要实际 Windows 设备验证。

## 开发环境

- Windows 10/11 x64
- Node.js 20 或更高版本
- Rust stable，目标 `x86_64-pc-windows-msvc`
- Visual Studio C++ Build Tools
- Microsoft Edge WebView2 Runtime
- Windows 自带的 tar.exe 与 PowerShell（构建时准备内置 ADB 与便携包）

## 构建与开发

在 Windows 终端中执行：

    cd windows
    npm install --no-audit --no-fund

    # 同步共享 Web 接收端资源与项目版本
    npm run sync-frontend

    # 前端测试与原生测试。准备 ADB 会下载并校验对应文件。
    npm test
    node scripts/prepare-adb.mjs
    cargo test --manifest-path src-tauri/Cargo.toml

    # 开发模式
    npm run dev

    # 构建 NSIS 与 MSI 安装包
    npm run build

`npm run build` 会先同步 `site/cast/` 前端资源，再调用 Tauri 打包器。Windows 构建自动运行 `node scripts/prepare-adb.mjs`，下载并校验固定版本的官方 ADB，随 NSIS/MSI 安装。Windows 安装包需要在 Windows 环境构建；macOS 或 Linux 不会产出 Windows 安装包。[同步脚本](scripts/sync-frontend.mjs)重建 `windows/dist/`，还会按主端版本同步包配置。请修改源文件，提交前核对版本差异。共享前端测试不能替代 Rust 测试及原生窗口验收；发布资产命名见 [Windows 工作流](../.github/workflows/windows-release.yml)。

## 内置 ADB

- Google 官方 Platform-Tools 37.0.3，构建时验证 ZIP 和各文件 SHA-256，只打包 `adb.exe`、两个 ADB DLL、`NOTICE.txt` 与版本信息，不提交二进制到 Git。
- 自动查找顺序为用户明确指定的路径、内置资源、系统 SDK/PATH。ADB 命令沿用现有后台进程执行方式，不自动安装 USB 驱动、不修改系统 PATH，也不关闭其他应用使用的 ADB 服务。
- 手机需开启 USB 调试并确认授权；若设备未被识别，请检查数据线和 Windows 设备管理器中的厂商 ADB 驱动。无线调试不依赖 USB 驱动。
- CI 同时生成便携 ZIP：解压全部文件后运行 `OpalCast.exe`（需要已安装 WebView2 Runtime）。本地可执行 `node scripts/prepare-adb.mjs --portable OpalCast-portable.zip`。
- ADB 来自 Android Open Source Project，官方 SDK 下载条款第 3.5 节规定开源组件的分发由其开源许可证约束；保留官方归档内完整 `NOTICE.txt`（含 Apache 2.0 和第三方许可）。来源：https://developer.android.com/tools/releases/platform-tools 。
