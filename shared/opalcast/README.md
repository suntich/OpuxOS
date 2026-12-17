# OpalCast TCP 帧契约

`wire.json` 是协议版本、帧头、负载上限和帧编号的基准。生产端仍用各自的编译期常量，不在运行时读取 JSON。Windows 与 Web 共用 `site/cast/js/protocol.js`。开关和能力协商不在这个契约内：`omittedDeclarations` 只列出某文件中没有声明的编号，不代表该端不支持对应能力。

新增或调整帧时，先更新规范，再用 `python3 scripts/verify-opalcast-wire.py --emit swift` 查看该端的声明，人工核对并同步到源码。可选端为 `host`、`android`、`swift`、`web`。生成命令只写标准输出，不覆盖文件。协议版本还需与根 Gradle 构建配置保持一致。

`test-vectors/frames.tsv` 中每一行依次为帧名、十进制编号、标志、微秒时间戳、Base64 负载（空负载用 `-`）、Base64 完整帧。修改编解码器时保留既有样本；新样本用独立方式核对字节，不要用待测编解码器直接刷新预期。

## 远程桌面主动结束

OpalCast v2 的 `DEVICE_STATE`（0x10）仍使用原有 JSON。主机确认用户退出当前
远程 DeX 桌面时，仅在这条主桌面连接的最后一帧附加 `"sessionEndReason":"dex_user_exit"`；
快照必须包含 `displayMode: 0`（DeX）。主机在有序写入终止帧后关闭连接，写入受阻时
仍会按超时关闭。未收到终止帧的客户端按普通网络中断处理。客户端只在当前已认证的主桌面
会话消费这个原因，返回设备页并取消该会话的重连。其他设备状态、独立应用、镜像与陪伴通道
不受影响。旧客户端可忽略可选字段，不需要提升协议版本或修改帧编号。

## 桌面快捷操作（可选，v2）

当前认证的主桌面连接只有在**虚拟桌面渲染器已确认**后才在完整
`DEVICE_STATE` 中声明 `workspaceQuickVersion: 1`。镜像、独立应用、仅设备互联、
仅应用目录、其他投屏插件和旧主机不会声明此版本。客户端不主动探测旧主机，不自动重放命令。

- 使用既有可靠流 `WINDOW_ACTION`，不新增帧编号。首次打开面板发
  `{"action":"workspace_quick","requestId":"<唯一 ID>","op":"snapshot"}`。
- 主机只对原会话回复完整 `DEVICE_STATE`，另含
  `workspaceQuick:{requestId,status,snapshot?}`；普通设备状态帧不含回执。
  `snapshot` 有 `scope`、`mode`（`dex` / `stage` / `multitask`）、
  可选 `slotLabel` 和分开的 `apps` / `windows` / `groups` / `layouts` 列表。
  列表项形如 `{id,label,detail?,active?,diagram?}`，不含窗口画面、文档标题或启动组件。
  任务组和布局可附加[示意图](../../helper/src/io/github/lengsukq/opaldesk/compositor/WorkspaceQuickDiagram.kt)：
  最多 10 个不同的非空矩形，坐标顺序为 `[left,top,right,bottom]`，相对画布归一到 0–1，保留至多两位小数。
  该字段不包含像素、应用身份或窗口 ID，不存在时仍可用文字；最近选择只影响排序，不改变操作权限。
- 像 `launch`、`focus`、`switch_group`、`restore_layout`、`minimize` 一样发送
  `scope` 和已签发的行 `id`，严格对应当前展示。恢复布局还必须经用户确认后发送
  `confirmed:true`；不会修改默认模式或自动重试。仅真实的台前任务组支持切换组。
- `ok` 表示状态已确认，`busy` / `stale` 建议刷新后自行决定是否重试；
  `partial` 表示有变更尚未确认，`failed` / `unsupported` 则不是成功。断线、
  不再声明能力或连接被替换时，客户端应丢弃面板和待处理请求。
- 仅允许从当前桌面发出的绑定请求：认证会话、实际显示、renderer generation、
  槽位/revision 与当前工作区模式必须一致。一次只执行一条请求；不通过此通道
  启动手机本机应用、关闭其他客户端、分享私密空间或授予系统权限。

## 可选 UDP 视频反馈与可靠流回退

- [协商入口](../../bridge/src/io/github/lengsukq/opaldesk/daemon/stream/RemoteAuthHandshakeHandler.java)在认证时判断是否能使用 UDP。macOS 的 Wi-Fi TLS 主桌面可先声明 `udpFrameAck`，等认证返回端口再建立 UDP；端口为零本身不是启用条件。应用目录和仅互联会话不走此路径。
- 双方启用反馈时，[发送端](../../bridge/src/io/github/lengsukq/opaldesk/daemon/stream/UdpVideoLease.java)在可靠流的 `VIDEO_CONFIG` 后发送 `PONG`（标志 `0x40`）。接收端用 `PING` 回显，既有大端 ID 的高低 32 位分别携带 UDP 会话 ID 和视频序号。通道就绪且当前配置得到确认后从关键帧切入；`PING`（`0x20`）只报告已认证的有序视频进度，不用音频或打洞包代替。
- 关键帧未确认或持续出帧但反馈未前进达到租约上限时，发送端关闭该 UDP 通道，在可靠流重发配置并请求关键帧。静止画面没有待确认关键帧时，不因空闲直接判定断流。这些反馈复用 v2 帧，不修改帧编号。
- Windows/Web 的[自动码率](../../site/cast/js/cast_session_transport.js)每个采样窗口只消费一次视频活动和新 RTT；缺样本或手动模式不自动调节。[调节策略](../../site/cast/js/desktop_bridge_policy.js)不会仅因实际帧率低于上限就降码率。

## 回归命令

在仓库根目录执行：

```sh
python3 scripts/verify-opalcast-wire.py
node --test site/cast/test/opalcast_wire_contract.test.mjs
bash scripts/verify-android.sh :bridge:test --tests '*OpalCastWireContractTest' :receiver:testDebugUnitTest --tests '*OpalCastWireContractTest' --rerun-tasks
swift test --package-path macos/OpalDeskMac --filter OpalCastWireContractTests
```

独立 CI 检查前两项。Python 静态核对各端常量并按帧头格式独立校验向量；后三条命令调用真实编解码器。仅变更共享向量时也需重跑 Gradle 测试，避免复用旧结果。
