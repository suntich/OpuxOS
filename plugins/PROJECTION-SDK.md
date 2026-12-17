# 统一投屏 SDK

## 已实现的宿主边界

插件拥有发现、认证、协议协商、会话编排、音视频封装及网络传输；宿主拥有系统权限、硬件资源与生命周期。通用 SDK 位于 `bridge/src/.../daemon/plugin/sdk/projection/`。

| 契约 / 实现 | 职责 |
| --- | --- |
| ProjectionExtension | 投屏插件公共元数据契约 |
| ProjectionResources | 宿主发放的独占显示、编码、PCM、原生输入能力 |
| ProjectionSession | 协议会话状态、几何、UID 同步、关闭与排空 |
| ProjectionDesktopResources | 实际虚拟显示、现有编码器、输入路由、音频租约 |
| ProjectionSessionGate / ProjectionSessions | 复用原有生命周期及外部会话引用，过期回调不能结束新会话 |
| DesktopOwnership / RemoteSessionRegistry | 原有全局准入与互斥租约；不是新增第二套仲裁器 |
| ProjectionCapabilities / ProjectionEncoderCapabilities | 实际硬件编码能力查询，与 GameStream SDP 解耦 |
| ProjectionNetwork / ProjectionNetworkLease | 选定网络和本地地址下的 TCP/UDP 能力，限量并随会话关闭 |

视频回调保留现有编码缓冲区、有效长度和 release callback，不增加逐帧 Binder 调用；原生输入仍通过已有 per-display router。H.264/HEVC 的协商参数与 FEC、加密、包尺寸分开。PCM 维持 48 kHz stereo、UID 隔离和硬件时间戳。网络绑定不改变进程默认网络，CarPlay 的 TCP、UDP 与发现操作绑定到所选网络，编码回调使用本地有界队列。

## API 3 手机连接入口

[ICCOA Carlink](iccoa/README.md) 和 [CarPlay](carplay/README.md) 各自复用同一份已签名 DEX 的两个入口。该模式允许连接需要 Android 权限与系统界面的设备。协议发现、配对、解析和媒体封装保留在插件内部。

1. 用户从手机面板发起连接。Helper 前台服务通过 TX 117 读取固定 ID 和版本的签名包，独立验签并校验加载器、入口和 API。共享接口 `ProjectionConnector` 由宿主提供。
2. Helper 管理权限、网络请求、USB 授权和断开通知。`ProjectionTransport` 把监听限制在选定的本地地址，只接收指定对端，关闭时回收全部套接字。无需更改进程默认网络。
3. 插件完成认证与协商后，TX 118 一次移交媒体和控制套接字。Daemon 复核插件版本、套接字和独占桌面准入，在 `ProjectionSessions.launch` 中构造 `ProjectionProvider.Session`。控制流承载该插件自己的事件。视频和音频不经过逐帧 Binder 调用。
4. 现有视频回调和按显示器输入路由继续由宿主管理。两种车机插件的 AAC 和 PCM 租约仅授权桌面应用 UID，无法隔离时停止采集。断开、异常或宿主撤销会结束会话，排空后释放占用。

## 迁移

- Moonlight API 4 直接使用 ProjectionResources、ProjectionCapabilities 和 ProjectionSession。插件独立完成 RTSP 协商、SDP 解析、封装和输入解码。宿主保留独占租约、硬件能力查询与 JNI 绑定。Moonlight API 4 要求宿主提供 RoutedPcmCapture（对其他连接器仍为可选）。插件只调用 startGranted()；宿主负责 UID 授权、隔离和刷新，插件不能自行扩展采集范围。
- OpalCast 的 daemon-wide 外部会话断开、几何、占用判断及音频 UID 同步已改为共享会话入口，H.264/HEVC/AV1 视频回调统一经过 ProjectionVideoCallbacks，保留原协议配置字节、帧缓冲区和 release callback。现有多设备/镜像/独立窗口通道仍由原多会话架构管理，未强行套用独占 DeX 资源模型。尚未将 OpalCast 整体搬入插件。
- ICCOA 的热点、Wi-Fi Direct 和 USB AOA 共用一次认证后的协议会话。保存配对身份需要同时满足认证确认已发出和收到加密控制帧。
- CarPlay 由 Helper 端的签名入口处理蓝牙、配件挑战、热点入网、控制邀请和 AirPlay 验证。已建立的 USB 网络可以承载有线 AirPlay。Daemon 端通过本地套接字交付 H.264 和 PCM。只有经过验证的接收端声明的 HID 描述符可用于反控。
- 两个车机插件都有[官方签名目录和离线导入](README.md)，安装不代表自动连接或已验证具体车型。旧版 CarPlay API 2 包可查看设置。API 3 允许同一可信设备在已开始投屏后因传输故障重试两次。配对密钥按协议和设备分开，使用 Android Keystore 加密。车机身份变化需用户确认忘记旧身份后重新配对。
- Moonlight 的签名头和入口均须为 API 4。IPv6 仍为 API 1，OpalCast 仍为 v2。

### Moonlight 升级

1. 保留旧宿主和匹配的已签名插件，另行备份旧版本数据。为新宿主准备版本号更高、由同一可信密钥签名的 API 4 包。构建脚本仅在核对历史版本及保留未更新的目录项时读取 API 1–3 旧包。新包须通过正式构建验证。
2. 更新宿主后，旧包在加载 DEX 前被拒绝，插件中心显示“需修复”。若下载渠道尚无 API 4 包，使用手机主屏导入匹配的签名包。渠道更新后也可检查更新并选择“修复插件”。无需删除设置或配对文件。
3. 验证插件设置、配对和会话启停。回退时使用匹配的宿主与插件及升级前备份。宿主拒绝降级，勿清除版本记录。

## 构建与验收

`bash scripts/verify-official-plugin-build.sh --keep-lab --device` 会为四个插件检查签名与 ART 加载。另以合成 H.264 帧验证 ICCOA 的 RTP 输出、CarPlay 的 H.264 传递及二者的关闭排空，并导出本地调试 APK 与两个车机实验包。此检查不包含车机实测。

```bash
bash scripts/verify-android.sh :bridge:test :helper:testDebugUnitTest :helper:assembleDebug :bridge:dexMoonlightPlugin -PcarplayLab=true :carplay-lab:dexCarPlayLab
bash scripts/verify-official-plugin-build.sh --bridge-only
python3 scripts/test-build-plugins.py
git diff --check
```

[统一构建脚本](../scripts/build-plugins.py)按各目录的 `plugin.json` 选择任务。CarPlay 和 ICCOA 分别使用 `:carplay-lab:dexCarPlayLab` 和 `:iccoa-lab:dexIccoaLab`，不把实现打进正式宿主 APK。脚本向底层打包工具传递对应的实验标志；签名流程仍区分正式和内测。临时测试包只配同批次的调试宿主。

通用 ProjectionSessions.launch 统一资源申请、构造、注册、启动及异常清理：构造失败关闭资源，启动失败由会话 drain，旧回调不能清除新会话。Moonlight 已使用此入口。ProjectionVideoCallbacksTest 验证三种编码的格式字节和 pooled buffer 引用完全一致。使用 scripts/verify-official-plugin-build.sh --device 可在一台已授权连接的 Android 设备上执行隔离 ART 加载检查；它不会安装 APK 或修改真实插件仓库。

### 历史验证记录（API 2）

本轮 `--device` 最终退出码 0：Moonlight API2（3 个设置）、IPv6 API1（6 个设置）、CarPlay API2（1 个设置）均实际通过 Android ART 签名包预检和动态加载。Bridge 574 项（568 通过、6 跳过），Helper 813 项全部通过，无失败/错误；Native ENet、临时签名包、Helper Debug APK、核心隔离、目录式构建测试与 git diff --check 均通过。实验产物已随脚本清理；未安装 APK、未启用车机连接，未完成真实车机协议及性能验收。

最终 Mac mini 构建成功：Bridge 574 个测试（568 通过，6 跳过），Helper 813 个全部通过，零错误失败；Moonlight DEX 604720 bytes。正式模式临时签名验证、Moonlight native ENet 测试、IPv6 打包和正式核心排除插件实现均通过；无生产签名或发布。新增实际 TCP/UDP loopback、过期会话回调、资源租约测试通过。真实安卓设备连接恢复，但未安装本轮 APK、未做硬件投屏性能或原厂车机验收。

## 契约回归

Helper 和 Daemon 通过 OfficialPluginVerifier.Id.matchesEntryApi 复核登记范围和实际入口版本。Helper 连接入口只接受当前连接版本。Daemon 继续支持登记范围内的历史签名版本。协议提供方在视频回调中只访问有效长度，非空 release 回调必须以原缓冲区调用一次，包含拒绝、发送异常与排空路径。close 可重复调用，awaitDrained 只有在该会话放完所持资源后才返回 true。

编译 Bridge 后运行 python3 scripts/verify-architecture.py --classes bridge/build/classes/java/main 检查公开 ABI。签名快照仅用于检测契约变化，历史 DEX 的 ART 加载仍需设备验证。参见[架构与验证指南](../docs/DAEMON_ARCHITECTURE.md)。
