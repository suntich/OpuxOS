# Daemon 依赖、会话和回归验证

## 包边界

一级包按 Java 源码中的导入和全限定名统计，包含 shared/plugins 中的宿主契约。root 表示 daemon 根包。完整边表在 [daemon-edges.txt](../scripts/baselines/daemon-edges.txt)。同包引用、反射和运行时调用不在静态图中。

| 调用方 | 原依赖 | 当前归属 |
|---|---|---|
| compositor | ipc、stream | WindowContract 定义窗口常量，Binder 保留数值别名，util 提供 JSON |
| input | stream | UHID 设备、协议和报告辅助类归 input |
| audio、video | stream | 麦克风与相机格式归各自子系统，AAC 配置在传输边界编码 |
| security | stream | HotspotAuthenticator 负责认证，BLE 只保留传输数据 |
| util、platform | stream | 直接使用 util.SimpleJson |
| audio | plugin | AudioCaptureControl 由宿主音频域定义；只有 ProjectionPcmLease 以 SDK 的 PcmCapture 身份提供可撤销的采集能力 |
| compositor | input | RenderedWindowGeometry 保存不可变的窗口几何、遮挡和层级；RemoteInputHitMap 保留时效、坐标变换和命中逻辑 |
| input、platform、stream | ipc | InputContract、DisplayContract、TlsBindScope、WindowContract 与 DaemonConfig 分别拥有对应数值；BridgeProtocol 只保留对外别名。关屏请求由装配层注入，验证和 Bundle 编解码留在 HelperClientBridge |

### 如何读包图

每个方向的一对包只计一条边。静态边不代表运行时回调、递归次数或死锁。强连通分量（SCC）表示组内任意两个包都能沿依赖路径互达，并不要求两者直接引用。

| 阶段 | 全图有向边 | 含环的 SCC | 该 SCC 的包数 | 组内边 |
|---|---:|---:|---:|---:|
| 最初基线 | 56 | 1 | 12 | 未记录 |
| 上一轮 | 49 | 1 | 9 | 36 |
| 拆出输入、音频契约后 | 44 | 1 | 8 | 29 |
| 拆出 contract、config、geometry 时 | 55 | 0 | 0 | 0 |

新增的单向依赖包括对 contract、config、geometry 的引用，包边总数增多，但原来 8 个包之间的循环已消除。这里只统计 Java 包静态依赖，不代表线程、资源和会话不存在运行时互锁。

- stream 负责组装插件的投屏资源；协商和协议实现留在 Moonlight 包。宿主插件 SDK 不引用 stream 或其他宿主实现，CarPlay 私有协议类型不属于宿主 ABI。
- 包图变化需要审查并同步基线。检查器拒绝任何循环，即使基线也含有该循环。
- SDK 基线的顶层类型必须与源码一致。遇到旧编译目录残留类型时，先运行 `./gradlew :bridge:clean :bridge:classes`，再校验 ABI，不能直接把残留类型写入基线。

以上数字是迁移记录，不是实时统计。查看当前图用 `python3 scripts/verify-architecture.py --print-graph .`，用 `python3 scripts/verify-architecture.py` 检查基线及循环。通过静态检查不代表真机上没有竞态。

## 寻址、发现与会话准入

- [CastPort](../shared/network/src/io/github/lengsukq/opaldesk/net/CastPort.java) 解析 Android 手动输入。未填写端口才使用默认值（常规投屏为 19878）；显式空端口、0、超过 65535 或非十进制输入无效。带端口的 IPv6 写成 `[地址]:端口`。复核各端行为用[共用样例](../shared/opalcast/test-vectors/cast-ports.tsv)。ADB 动态转发的本机端口不代表远端监听端口。
- [网络地址策略](../shared/network/policy/src/io/github/lengsukq/opaldesk/net/NetworkAddressPolicy.java)与[设备信任](device-trust.md)分开。地址用于寻址，不是身份。改变网络或绑定范围时，检查 [BridgeClientRemoteCast](../helper/src/io/github/lengsukq/opaldesk/BridgeClientRemoteCast.kt) 发布的生效状态和 [OpalPeerDiscovery](../helper/src/io/github/lengsukq/opaldesk/cast/OpalPeerDiscovery.kt) 的异步回调；覆盖注册失败后重试、旧回调到达及 Binder 更替。
- [ClientSession](../bridge/src/io/github/lengsukq/opaldesk/daemon/stream/ClientSession.java) 按包名和 Android 用户构造独立应用的 `appKey`。检查 [RemoteSessionRegistry](../bridge/src/io/github/lengsukq/opaldesk/daemon/stream/RemoteSessionRegistry.java) 时，分别验证同包分身共存、同一身份重连、准备中占位、旧会话迟到、容量已满及独占投屏冲突。不要把所有拒绝都报成满额。

## 会话所有权

| 阶段 | 持有者 | 结束条件 |
|---|---|---|
| 桌面准入 | DesktopOwnership | 本地或物理桌面按 Binder 与 generation 释放。远程按会话 ID 完成 setup 和 disconnect。插件按独占 token 释放 |
| 传输 | RemoteSessionRegistry | 真实会话须完成退出、清理与准备后才允许外部独占投屏。纯目录订阅只允许 PING 与 LIST_APPS，不参与桌面准入或全局重置 |
| 远程准备 | OpalCastStandaloneSessionHandler | 登记前由准备流程持有编码器、显示和文件接收器。任何提前退出都回滚。登记后由 ActiveRemoteSession 接管 |
| 远程输入 | ActiveRemoteSession、PerDisplayInputRouter | 读取同一几何快照，先锁输入再锁几何。按键保留原目标。断开先阻止新输入，再释放该会话的键、鼠标和触摸 |
| 窗口 | CompositorEngine、VirtualDisplayPool | 关闭全部窗口时在场景锁内取走该批租约，锁外释放。新场景不属于旧批次。休眠仍按 LRU 和快照策略执行 |
| 剪贴板和文件 | RemoteClipboard、RemoteFileRequests | 交付前复核会话。每次请求单独持有 pull 和 offer，执行结束和入队失败均归还 |
| 插件 | ProjectionSessions、ProjectionSessionGate | close 可重试。排空超时或异常保留登记，旧回调必须同时匹配 owner 与对象身份 |

准入规则见 [桌面矩阵](DESKTOP_SESSION_MATRIX.md)。本地、外接直通以及编码输出继续使用各自路径。窗口拖动、原生事件和编码回调不查询新协议或增加 Binder 往返。独立清理步骤失败时记录诊断并继续，不能把失败视为已确认排空。

## 本地检查

在仓库根目录按需运行。先看[开发与验证入口](DEVELOPMENT.md)配置工具链和缓存。下列 Android 脚本依赖维护机外置盘目录；其他机器将 `bash scripts/verify-android.sh` 换成 `./gradlew` 并保留任务参数。`--keep-lab` 导出临时密钥验证用的调试包，不可发布。

~~~bash
bash scripts/verify-android.sh :bridge:test :helper:testDebugUnitTest :receiver:testDebugUnitTest :helper:assembleDebug :receiver:assembleDebug
python3 scripts/check-file-lines.py
python3 scripts/verify-architecture.py --classes bridge/build/classes/java/main
python3 scripts/verify-opalcast-wire.py
python3 scripts/plugin-policy.py
python3 scripts/test-build-plugins.py
python3 scripts/test-release-isolation.py
python3 scripts/test-cast-soak.py
node --test site/cast/test/*.test.mjs
swift test --package-path macos/OpalDeskMac
bash scripts/verify-official-plugin-build.sh --keep-lab
bash scripts/verify-moonlight-core.sh
bash scripts/verify-android.sh :bridge:testGameStreamEnetNative :bridge:testGameStreamAudioSoak -PgameStreamSoakSeconds=60
bash scripts/cast-benchmark.sh
~~~

源码行数检查覆盖 Git 已跟踪和未忽略的新建第一方源码，每个文件必须少于 800 行，无历史豁免。范围包括测试、构建脚本、网页、配置和本地化资源。第三方 vendor、ENet、Opus 和构建产物不计入，具体扩展名见 [检查脚本](../scripts/check-file-lines.py)。

Java 和 Kotlin 的 Binder 版本、描述符、事务编号与窗口常量应一致。检查器同时解析域常量别名，核对输入后端和状态、鼠标目标、硬件键盘、IME 显示策略、DeX 输入法模式、外屏缩放、音频路由和 TLS 监听范围。事务 60 已退役。编译后使用 javap 比对 SDK 的公开签名、继承关系、常量和 JVM 描述符。只有经过兼容性审查才可变更基线。查看候选结果可使用 --print-graph . 或 --print-abi --classes bridge/build/classes/java/main。

JVM 基准以 1024 次操作为一批，预热 200 批，采样 501 批。每列是各批次单次平均耗时的分位数，单位 ns。比较时在同一机器和 JDK 上交错执行两版各五次，取各列中位数。共享 CI 仅报告耗时趋势。窗口移动零 resize、缓冲区身份、有效长度、归还次数、队列顺序和租约隔离由确定性检查约束。

## 真机基准与多设备长稳

先在测试设备建立指定投屏。使用 adb devices 确认序列号，使用 adb -s "$PEER" shell dumpsys SurfaceFlinger --list 确认与目标画面对应的图层。使用连续运动内容，保持网络、设备、分辨率、刷新率和编码设置一致。脚本不会改变设备配对或系统设置。每次选择新的输出目录。

~~~bash
python3 scripts/cast-soak.py --host "$HOST" --peer "$PEER" --profile benchmark \
  --scenario wifi-desktop-h264-1080p60 --layer-device "$PEER" --layer "$LAYER" --out out/bench-base
python3 scripts/cast-soak.py --host "$HOST" --peer "$PEER" --profile benchmark \
  --scenario wifi-desktop-h264-1080p60 --layer-device "$PEER" --layer "$LAYER" \
  --baseline out/bench-base/report.json --out out/bench-current
python3 scripts/cast-soak.py --host "$HOST" --peer "$PEER" --peer "$SECOND" \
  --profile soak --scenario desktop-companion --out out/soak-pair
~~~

- benchmark 默认预热 30 秒，每次 120 秒，共 5 次。按接收端 SurfaceFlinger 实际呈现时间去重。帧率中位数下降超过 5% 或帧间隔 P95 上升超过 10% 标记 review，退出码 2。宿主首帧耗时只从编码器准备起算。队列丢弃和积压是会话结束时的计数，不等同于屏幕掉帧。外接直通应选主机上的原生图层。
- smoke、regression、soak、extended 分别为 10 分钟、1 小时、8 小时、24 小时。--seconds、--repeat 和 --interval 可覆盖时长、轮数及资源采样间隔。资源 CSV 记录 PID、RSS、线程、FD、进程 CPU 和显示数。FD 无权限时留空。仅提取白名单日志指标，未开启 Daemon 日志或未经历启停时相应指标可能缺失。
- 可选 --mcp-port 8766 --cycle 60 在已授权的本地 MCP 上周期性检查运行时。令牌来自 OPALDESK_MCP_TOKEN。追加 --window ID 仅对指定测试浮窗执行最大化和恢复。可选 --driver 指向测试台已有的可执行程序，依次收到 start、cycle、stop，后续位置参数为场景名、主机序列号及各 Android 对端序列号。退出非零表示场景失败。常规检查无需此参数。
- 依次覆盖 USB、局域网、桌面、镜像、独立应用、DP/HDMI 和可用插件。编码输出按设备能力覆盖 H.264、HEVC、AV1，1080p60、1440p60 与高刷。回归轮次由测试台或人工执行重连、旋转、改变尺寸和唤醒。macOS 与 Windows/Web 需要独立接收端操作及观测，不能将主机采样当成这些端的呈现数据。
- 离线标记 not_run，进程重启、数据残缺或执行失败标记 incomplete。monitor_only 只表示资源采集完成，sampled 只表示已取得呈现样本。验收还需核对真实场景、输入目标、会话恢复、异常记录和多轮资源是否持续增长。
