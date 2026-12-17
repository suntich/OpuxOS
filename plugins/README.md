# OpalDesk 官方插件

插件源码与 OpalDesk 共用一个仓库，但正式模式下独立编译、下载、验证和加载。
用户不需要安装第二个 APK，也不需要在手机上编译源码。

用户可从主端插件中心安装官方扩展。正式渠道使用主仓库 main 的 `plugins/dist/<id>/`；内测渠道使用 Su163 仓库 plugin-beta 分支的 `plugins/dist-beta/<id>/`。客户端不跨渠道回退。仅正式渠道原本支持旧 Release 的插件在正式清单返回 404 时保留同渠道旧入口，选定签名清单后下载来源不再切换。普通局域网投屏无需安装插件。请使用与主机兼容的签名包；安装和启用为独立操作。

开发者请先阅读 [官方插件注册与开发指南](REGISTRATION.md)，其中包含 SDK 契约、设置项声明、专用面板注册及新增插件 ID 的完整步骤。

## 目录与运行边界

- `plugins/moonlight/src/`：HTTP/HTTPS、配对与信任管理、RTSP/SDP、mDNS 注册、专属媒体会话、音视频封包与传输、输入协议、Concentus 回退编码及 SDK 入口。
- `plugins/ipv6/src/`：公网 IPv6 地址发现、连接策略和 SDK 实现入口。
- `plugins/ipv6/helper/src/`：Cloudflare、阿里云 DNS、DNSPod、DuckDNS 的服务商协议及请求签名。
- `shared/plugins/src/`：Daemon 与 Helper 共用的签名验证、包解析及 DDNS 插件接口。
- [宿主 SDK](../bridge/src/io/github/lengsukq/opaldesk/daemon/plugin/sdk/)：按插件契约提供设置、网络和投屏会话能力。
- [CarPlay](carplay/README.md)、[ICCOA](iccoa/README.md)：手机端连接器和 Daemon 投屏实现打在同一签名包内，复用[投屏 SDK](PROJECTION-SDK.md)。
- `bridge/native/`：Moonlight ENet、Opus、FEC 原生构建源。

正式构建不包含上述插件实现类及 Moonlight 原生库；预览模式可以内置实现。
核心保留桌面资源、编码表面、输入、TLS 鉴权及硬性安全限制。
Moonlight 核心保留宿主租约、硬件与输入适配、JNI 绑定、FEC Java 回退、
协议 DTO、安全的 LAN 地址检查及轻量启停调度；专属协议与 Concentus 在插件内。
IPv6 的 DDNS 服务商代码也在插件中，由 Helper 按需加载同一个签名包，
独立使用构建时固定的公钥验签并校验当前安装版本。包的 IPC 传输上限为
256 KiB，只允许读取已提交的 IPv6 版本；不接受调用者提供的文件路径。
凭据存储、配置校验、限定服务商的 HTTPS 传输和配对安全校验仍在宿主。
凭据不会传给 Daemon。插件未安装、公网未启用或正在更新卸载时，
DDNS 不启动更新任务，退出活跃状态后释放插件实例及网络回调。

## 独立构建

```bash
bash scripts/verify-android.sh :bridge:stageMoonlightPluginPayload :bridge:stageIpv6PluginPayload
```

产物：
- `bridge/build/plugins/moonlight/plugin.dex`
- `bridge/build/plugins/moonlight/libopal_enet.so`
- `bridge/build/plugins/ipv6/plugin.dex`

`.oplugin` 是 OpalDesk 自定义签名代码容器，不是 APK 或 Android 应用包。
下载后由 Daemon 验证，再通过 InMemoryDexClassLoader 加载固定 SDK 入口。
Moonlight 和 IPv6 公网实现运行于 Daemon，IPv6 的 DDNS 实现运行于 Helper。
这是同进程执行的官方受信任代码，不是第三方插件沙箱。社区组件、主题和语言使用[数据资源包](../docs/EXTENSION_CENTER.md)，不复用插件签名或 DEX 入口。

## 签名格式

正式包 OPL1（内测包 OPB1）包含：magic、长度前缀 ASCII ID、int64 版本、int32 Host API、
长度前缀 ASCII ABI、int64 载荷长度、长度前缀 SHA-256、uint16 签名长度、
DER 签名和载荷。所有整数为大端序。

签名为 SHA256withECDSA，覆盖以 LF 分隔并结尾的 ASCII 字段：
`OpalDeskPlugin/1`（内测为 `OpalDeskPlugin/1/beta`）、ID、版本、API、ABI、长度、SHA-256。
插件载荷使用 OPC2：四字节 magic、int32 DEX 长度、int32 native 长度，
然后依次为 DEX（最大 2 MiB）和可选 ARM64 ELF（最大 4 MiB）。
IPv6 和两种车机插件必须为零 native 长度；Moonlight 必须包含 DEX 和 native。
宿主公钥在构建时固定；包和目录索引不能提供信任密钥。

```bash
python3 scripts/package-official-plugin.py \
  --id moonlight --version-name 1.0.0 --abi arm64-v8a \
  --dex bridge/build/plugins/moonlight/plugin.dex \
  --native bridge/build/plugins/moonlight/libopal_enet.so \
  --key /path/to/private-release-key.pem \
  --output dist/opaldesk-moonlight.oplugin

python3 scripts/package-official-plugin.py \
  --id ipv6 --version-name 1.0.0 --abi any \
  --dex bridge/build/plugins/ipv6/plugin.dex \
  --key /path/to/private-release-key.pem \
  --output dist/opaldesk-ipv6.oplugin
```

不要提交私钥。安装只接受经过身份认证的 Helper 提供的只读文件描述符，
并校验索引、包签名、摘要、兼容性和固定类入口。安装完成不等于启用服务。
Moonlight 原生库加载后，更新与卸载前必须重启引擎；IPv6 更新前需要关闭公网连接。
IPv6 卸载只关闭公网连接，不关闭局域网监听。

## 插件页面与设置注册

手机控制台提供独立的「插件」页面，DeX 设置提供「插件中心」分类。
安装、更新、卸载与配置入口统一收口，不在显示、互联页面重复维护。
Helper 的 `OfficialPluginCatalog` 集中登记官方插件 ID、展示名称、固定发布渠道、
下载大小限制、版本状态及会话变更约束；页面、下载器和更新检查复用该目录。

插件实现通过 SDK 的 `settings()` 返回 `PluginSettings` 声明：
每个 Option 包含稳定 ID、类型、中英文标题及说明。支持 INFO（说明）、
SECTION（分组标题）、HOST_PANEL（宿主面板）、SWITCH（开关）、SELECT（选项）、
SLIDER（整数范围及步长）、INPUT（非敏感文本）、ACTION（恢复默认设置）。
面板由宿主按 `pluginId.optionId` 注册渲染器。通用组件无需注册专用渲染器。
Moonlight 注册 streaming 及详细诊断开关；IPv6 注册 public_access、ddns、
待配对数量上限及邀请有效期。IPv6 参数在下次开启公网访问时应用，
不会突破宿主 TLS 安全上限。
宿主校验数量、字段长度、重复 ID 和跨插件面板权限，不接受任意类名或 UI 代码。
安装前验证声明，已安装插件按需读取配置描述，未安装插件不会执行代码或注册面板。
插件卸载/更新清除声明缓存；公网与配对操作仍遵守原有权限及手机主屏限制。

通用配置由 Daemon 按插件 ID 分文件、原子持久化；正式/预览配置隔离。
读写绑定已安装版本，校验设置类型及取值。未知字段不生效，失效取值回退默认，
配置在卸载及重装后保留，可通过恢复默认清除。恢复默认不修改配对信任、DDNS 凭据。
INPUT 不用于保存密码或 Token；ACTION 当前只允许宿主执行恢复默认，
不接受任意命令。新增官方插件仍须在宿主登记其受信任 ID、装载适配及需要的
专用面板渲染器，通用页面无需新增导航分支。

## 版本与更新

每个插件独立使用 MAJOR.MINOR.PATCH，版本编码为
`MAJOR * 1000000 + MINOR * 1000 + PATCH`，各段 0–999。
Host API 独立于插件业务版本，按[受信登记表](../shared/plugins/official-plugins.json)核对：Moonlight API 4、IPv6 API 1、CarPlay 和 ICCOA API 3。旧 CarPlay API 2 只保留设置检查，不能启动连接。不要复用版本号发布不同内容。

每次打包生成完整 `.oplugin` 与对应 `.oplugin.manifest`（签名头）。
插件中心自动或手动检查轻量索引，显示当前版本、最新版本及更新状态；
安装时再次验证索引与实际包一致。独立持久化版本/摘要记录及待安装事务，
支持安全修复、中断恢复、防降级和拒绝同版本不同内容。

## 发布流程

优先使用本地统一构建脚本，不再需要为每个插件创建 Release：

```bash
# 从最新 main 开始，使用仓库外的正式签名私钥路径
bash scripts/build-plugins.sh --key /path/to/private-release-key.pem
bash scripts/build-plugins.sh moonlight --key /path/to/private-release-key.pem
bash scripts/build-plugins.sh ipv6 --key /path/to/private-release-key.pem
```

也可通过环境变量 `OPALDESK_PLUGIN_KEY_FILE` 指定私钥文件路径。脚本使用 Gradle 增量构建，核对固定公钥，比较实际 payload 摘要与签名中记录的 Host API；两者均不变时保留原版本和签名，任一变化时递增版本并重新签名和验证。

### 独立版本管理

```bash
# 查看签名验证通过的版本基线，无需私钥、不构建
bash scripts/build-plugins.sh --status
bash scripts/build-plugins.sh moonlight --status
# 明确指定某个插件版本（不能降低版本号）
bash scripts/build-plugins.sh moonlight --version 2.0.0
# 主版本 / 次版本 / 修订版本递增
bash scripts/build-plugins.sh ipv6 --bump minor
bash scripts/build-plugins.sh moonlight --bump patch
```

版本参数仅支持一次选择一个插件。payload 或 Host API 改变时默认递增修订版本；显式指定更高版本或 `--bump` 可以对相同内容重新签名。各段最大 999，自动递增时进位；禁止降级、版本耗尽或同版本不同摘要、不同 Host API。

#### 正式与内测插件渠道

| 渠道 | 本地产物 | 上传位置 | 包头和签名域 |
| --- | --- | --- | --- |
| 正式（默认 `--channel stable`） | `plugins/dist/<id>/opaldesk-<id>.oplugin` | `lengsukq/OpalDesk` → `main`，同目录 | `OPL1`，首行 `OpalDeskPlugin/1` |
| 内测（显式 `--channel beta`） | `plugins/dist-beta/<id>/opaldesk-<id>.oplugin` | `Su163/OpalDesk` → `plugin-beta`，同目录 | `OPB1`，首行 `OpalDeskPlugin/1/beta` |

- App 更新选择内测版后，插件中心顶部才显示「正式版 / 测试版」，首次默认测试版，之后记住用户选择。切回正式 App 更新渠道时仅查询正式目录，保留原安装的测试版标识，不自动降级、卸载或启用。空测试目录、访问失败和版本不兼容均独立提示，不回退正式源。下载和本地导入都须匹配当前插件渠道。
- 两边使用同一个固定官方公钥和相同 Host API；包头验证同时绑定签名域。重命名、改 magic 或拷贝另一渠道的 .manifest 不会通过。
- 每个发布目录独立生成 `registry.json`；审核并一起上传包、同名 `.manifest` 和对应目录的 registry。不上传空目录，不复制另一渠道的 registry。内测 raw 示例：`https://raw.githubusercontent.com/Su163/OpalDesk/plugin-beta/plugins/dist-beta/moonlight/opaldesk-moonlight.oplugin`（另有同地址加 `.manifest`）。
- 设备的插件版本下限跨渠道共享。发布前先核对两个渠道的最新签名版本；假设旧正式 Moonlight 为 1.0.3/API 3，首次内测可发 1.0.4/API 4，晋升正式则用至少 1.0.5/API 4 重新签名。不要用同号跨渠道覆盖；已换内测的设备只能切换到更高版本的正式包。
- 无密钥的本地检查：`bash scripts/build-plugins.sh moonlight --channel beta --dry-run`。使用已有 Gradle 产物，只检查 DEX/native 结构和本地签名基线、输出候选版本与 SHA-256；不运行 Gradle、不签名、不写分发目录。
- 内测签名：`bash scripts/build-plugins.sh moonlight --channel beta --key /outside/repo/official-key.pem`；看对应版本用 `--channel beta --status`；导入对应签名目录用 `--channel beta --import-signed /path/to/signed-beta`。验证线上资产可用 `bash scripts/verify-published-plugins.sh --channel beta --helper /path/to/host.apk`（默认只检查 Moonlight 和 IPv6；车机包分别加 `--only carplay`、`--only iccoa`）。若先只发布 Moonlight，用 `bash scripts/verify-published-plugins.sh --channel beta --only moonlight --helper /path/to/host.apk` 验证单个包，其他插件同理。

**Moonlight API 4 切换：** `--status` 可验证旧签名并把旧版本标记为历史基线，不代表新宿主能加载它。发布前用正式签名环境运行 `bash scripts/build-plugins.sh moonlight`，核对签名头中的 API 4 和递增的版本，随宿主协调交付包、manifest 与 registry。仅改 registry 不能改变签名头，不可用临时测试包替换正式包。IPv6、CarPlay 与 ICCOA 不需要因 Moonlight 切换而同步升版。

每次构建先验证仓库公开资产及本地已有产物，取其中较高的签名版本为基线；同版本不同摘要则停止。正式和内测均不自动回退；仅既有的显式正式迁移命令 `--migrate --legacy-gh` 可读取历史 Release。离线可用 `--baseline-dir` 和 `--other-baseline-dir` 分别指定当前渠道及另一渠道的已签名基线，发布前必须重新联网核对两个渠道的最新版本。首发没有基线时使用明确初始版本；已有任何分发文件缺少配对文件或验签失败都会停止。构建成功后按上表审核和上传所选渠道的包、签名头和 registry；脚本不会自动提交或推送。不要并行使用旧 Release 流程发布新版，不要并行发布或从过期工作树发布。版本号由已签名包决定，不手工修改 registry.json。

registry.json 是维护者可读的索引，不是信任根；客户端只从固定路径下载并由宿主独立验签。当前仍采用固定可信 ID 和 SDK，不支持任意第三方动态插件。

每个已获宿主支持的插件在 `plugins/<id>/plugin.json` 登记构建任务、Host API、ABI、原生库和验证任务。统一构建脚本自动扫描这些目录；描述文件不能授权新的运行时能力。不传插件 ID 时，脚本构建上述四个插件。两个车机模块按需启用各自的 Gradle 实验任务；连接器的 `localOnly` 标志不是目录排除规则。只更新一个插件时请显式传入 ID。

首次迁移已有的正式 Release 无须私钥或重新构建：

```bash
bash scripts/build-plugins.sh --migrate
# 若 Raw 网络不可用，仅在旧渠道首次迁移时使用已登录的 gh
bash scripts/build-plugins.sh --migrate --legacy-gh
```

日常查询或构建遇到 Raw 网络问题时，可以使用已登录的 GitHub CLI 访问所选渠道的固定分支提交，例如 `bash scripts/build-plugins.sh --status --github-cli` 或 `bash scripts/build-plugins.sh moonlight --github-cli`。不会因为网络错误盲目采用旧版本；仍会独立验签。

迁移验证现有包的固定公钥签名、摘要、ABI、DEX 隔离与 manifest 一致性，并原样保留版本。`--legacy-gh` 先检查远端 main 是否已经有对应插件目录；如已存在则停止，避免把旧 Release 当成最新版。迁移不自动推送。新内容仍需正式私钥签名。

手机主屏的官方插件中心支持「导入本地插件包」。选择与当前插件渠道匹配的官方签名 `.oplugin` 文件即可离线安装、修复或更新，无需另外提供 `.manifest`；签名头从包内提取，仍使用同一宿主签名、ABI、版本防降级及安装事务校验。预览密钥或其他插件的包不予安装。在线更新时，包下载固定使用已验证 manifest 的来源，不会在下载阶段混用仓库与旧 Release；资源发生变化时重新检查更新。

旧 GitHub Actions `plugins-release.yml` 保留为迁移期的人工构建备用，不应继续作为常规发布流程。
设置 Repository Variable `OPALDESK_PLUGIN_PUBLIC_KEY`（Base64 DER EC 公钥）
和 Secret `OPALDESK_PLUGIN_SIGNING_KEY`（对应 PEM 私钥）。
默认构建（含本地 R 版）使用 `official` 模式和仓库内的公开验证公钥
`plugins/official-public-key.txt`；CI 公钥变量必须与其一致，私钥不得提交。
正式构建不允许同时内置 Moonlight 原生库。仅用于开发的预览构建需显式指定
`-PofficialPluginMode=preview -PgameStreamNative=true`（并且不传官方公钥）。
轮换公钥时必须同步更新仓库公钥、CI 变量及已签名插件资产。

| 插件 | 仓库目录 | 资产 |
| --- | --- | --- |
| Moonlight | plugins/dist/moonlight | opaldesk-moonlight.oplugin 及 .manifest |
| IPv6 | plugins/dist/ipv6 | opaldesk-ipv6.oplugin 及 .manifest |
| CarPlay | plugins/dist/carplay | opaldesk-carplay.oplugin 及 .manifest |
| ICCOA | plugins/dist/iccoa | opaldesk-iccoa.oplugin 及 .manifest |

包与 manifest 在同一 Git 提交中发布，客户端仍检查两者一致性。旧客户端仍需旧 Release 资产，迁移期间不要删除。

主 APK 正式发布仍验证实际 APK/daemon 的固定公钥及代码隔离，但不再依赖插件远程资产是否可用。插件签名、摘要、SDK/ABI 验证由插件本地打包流程和宿主安装过程执行。

## 验证

```bash
bash scripts/verify-official-plugin-build.sh
# 仅验证 Daemon、独立 DEX、签名与核心类隔离（不构建 Helper）
bash scripts/verify-official-plugin-build.sh --bridge-only
```

使用临时测试密钥验证正式构建、签名头/包一致性、四个插件 DEX 的实际类定义，
以及正式 daemon JAR 与 Helper APK 中不包含插件实现类、Concentus 或 Moonlight 原生库。
该脚本会生成测试公钥绑定的本地 Debug APK，不可作为正式发布包。
仍须进行 Android 真机动态加载、Moonlight 端到端互操作、IPv6 公网访问、
更新/卸载及主线投屏性能回归后才能发布。
