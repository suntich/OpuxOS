# OpalDesk 开发与验证入口

从仓库根目录执行下列命令。先看 [协作约束](../AGENTS.md)，再按改动范围选择验证项。本文说明检出的源码，不代表相应版本已发布或在真机上验收通过。

## 从改动找到入口

| 修改对象 | 主入口 | 还要核对 |
| --- | --- | --- |
| 窗口、台前调度、多任务、工作区记忆 | [Android 窗口引擎](ANDROID_WINDOW_ENGINE_DESIGN.md) | [桌面会话](DESKTOP_SESSION_MATRIX.md)、[输入与显示](DISPLAY_OUTPUT_CORE.md) |
| 守护进程、Binder、网络 | [分层、准入和验证](DAEMON_ARCHITECTURE.md) | [跨端线格式](../shared/opalcast/README.md)、[设备信任](device-trust.md)、[文件与剪贴板](INTERCONNECT_ARCHITECTURE.md) |
| 投屏客户端 | [四端交互验收](OPALCAST_UI_OPTIMIZATION_PLAN.md) | [Windows](../windows/README.md)、[应用内更新](OPALCAST_IN_APP_UPDATE.md) |
| 官方可执行插件 | [宿主注册](../plugins/REGISTRATION.md)、[投屏 SDK](../plugins/PROJECTION-SDK.md) | [构建、验签与渠道](../plugins/README.md) |
| 组件、主题、翻译 | [扩展中心](EXTENSION_CENTER.md)、[资源格式](../shared/resourcepacks/README.md) | [跨端语言规范](I18N_SPEC.md)。资源包没有代码加载权限 |
| 诊断与自动化 | [本机 MCP](automation-mcp-plan.md) | [APK 与 R8 映射](r8-mapping.md)、[实机采样](DAEMON_ARCHITECTURE.md) |

## 从零开始

- 本地门禁用 Python 3.9+ 和 Git。新克隆先检查自定义 hooks，再按 [AGENTS](../AGENTS.md) 安装仓库 hooks。日常运行 `python3 scripts/clean-code-gate.py quick`；提交前对工作树运行 `python3 scripts/clean-code-gate.py full`、`git diff --check`，暂存后再检查 `git diff --cached --check`。源码门禁不编译客户端，也不验证设备表现。
- Android 使用 JDK 21、Gradle Wrapper、Android SDK Platform 37（CI 安装 `platforms;android-37.0`）、Build Tools 37.0.0。通过 `ANDROID_HOME` 或不入库的 `local.properties` 中的 `sdk.dir` 指向 SDK。Moonlight 原生构建另需 NDK，版本示例见 [CI](../.github/workflows/build.yml)。主端最低 API 30，独立接收端最低 API 21。
- 维护机把工作树和依赖放在外置盘。[verify-android.sh](../scripts/verify-android.sh) 固定使用该盘的 Gradle、JDK 和 SDK，找不到指定目录会退出。它先离线验证，失败后重试普通构建。其他机器直接运行下方 Wrapper 命令，可将 `GRADLE_USER_HOME`、`ANDROID_USER_HOME` 与 SDK 定位到自己的开发盘。不要把本机路径或签名材料提交到仓库。

### Android

```sh
./gradlew :bridge:test :helper:testDebugUnitTest :receiver:testDebugUnitTest
./gradlew :helper:assembleDebug :receiver:assembleDebug
python3 scripts/verify-architecture.py --classes bridge/build/classes/java/main
```

[常规模块](../settings.gradle.kts)只有 `:bridge`、`:helper`、`:receiver`。Helper 构建会把守护进程 JAR 装进主端 APK。第三条命令需要编译后的 Bridge 和 JDK 的 javap；怀疑历史 class 残留时先做干净的 Bridge 编译。仅在已授权的测试设备上运行 [dev-deploy.sh](../scripts/dev-deploy.sh)，它会操作设备，不是只读日志命令。

### Web、Windows、macOS

- Web：`node --test site/cast/test/*.test.mjs`。浏览器接收端源码在 [site/cast](../site/cast/)，与产品展示页分开。[Pages](../.github/workflows/pages.yml) 部署整个 `site/`，不是 Windows 的构建目录。
- Windows：[开发步骤](../windows/README.md)。Tauri 的同步脚本会重建前端目录并同步版本，在独立工作树运行，检查生成差异。共享前端测试不能代替 Rust 测试、WebView2 和原生窗口验收。
- macOS：在 macOS 14+、Swift 6 工具链下运行 `swift test --package-path macos/OpalDeskMac`；[SwiftPM](../macos/OpalDeskMac/Package.swift) 分开核心库与应用目标。[本地打包脚本](../scripts/build-macos-app.sh) 可以选择 DMG；应用内稳定更新匹配的是发布工作流的 ZIP。

## 构建、内测和正式发布是不同操作

1. 先冻结待测提交，在干净工作树中构建。记录 Git SHA、产品、版本、构建批次及签名来源。不同工作树产生的应用、映射和插件不要按文件名拼凑。没有发布授权时只做本地验证，不推送、不打远程标签、不触发发布工作流。
2. **主端内测**：[AppUpdateLogic](../helper/src/io/github/lengsukq/opaldesk/update/AppUpdateLogic.kt) 从 `Su163/OpalDesk` 的 Release 列表读取非草稿的 prerelease。标签格式是 `beta-vX.Y.Z-rN`；批次由 [Helper 构建](../helper/build.gradle.kts) 的 `opalBuildBatch` 设置为 `rN`，仅改 APK 文件名不能设置批次。主端可识别 `vX.Y.Z-rN-OpalDesk.apk`。独立 OpalCast 的稳定更新检查不负责分发这些内测包。
3. **正式应用**：`lengsukq/OpalDesk` 发布与 [构建工作流](../.github/workflows/build.yml) 配套的版本和分端资产。推送 `v*` 标签会触发构建；手动入口还有独立的发布与平台选项。不要把手动勾选 prerelease 当作切换到内测仓库。版本、渠道、目标仓库和资产名称需分别核对。
4. **插件与数据**：应用发布不自动晋升插件。测试插件目录只属于 `Su163/OpalDesk` 的 `plugin-beta` 分支，不能直接合到正式 `main`。语言、主题与组件包使用另一套验签配置，内置样例不代表生产目录上线。
5. 校验实际下载的产物、摘要、Android 签名、包名、版本及升级判断。将 [R8 映射](r8-mapping.md) 私下按 UUID 留存。逐端记录已测试、已打包、已上传和未验收项，不能用一个端的成功代替整次发布。
