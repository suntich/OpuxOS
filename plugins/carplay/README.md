# OpalDesk CarPlay 手机发送端

连接需要 API 3。请先激活引擎，从[官方插件中心](../README.md)安装与当前渠道匹配的签名包。旧 API 2 只能检查设置。协议实现和回归测试不代表厂商认证或通用兼容性，请在驻车时配对和操作。

开发联调时，`bash scripts/verify-official-plugin-build.sh --keep-lab` 导出的调试 APK 和车机包仅限同批次使用。临时公钥隔离插件、版本记录和配置；换批次需重新导入。两种车机插件可共存，独立桌面同一时间只允许一个占用。新开发以[投屏 SDK](../PROJECTION-SDK.md)和[实际协议适配](src/io/github/lengsukq/opaldesk/extensions/carplay/protocol/)为准。

## 附近车机提示

自动弹窗需要支持此功能的新版主应用，仅升级插件不会新增弹窗。引擎连接且插件已安装时，打开手机端插件中心，保持插件设置收起。首次点“查找附近车机”授权，之后进入页面会自动扫描 20 秒。请在驻车时开启车机配对页。发现候选设备会弹出列表，点选后才会发起配对或连接。ICCOA 依据 BLE 服务或名称识别，CarPlay 依据经典蓝牙服务、名称或车载音响类别识别。普通车载音响也可能入选，未出现提示时可使用下方手动流程。退出页面即停止自动扫描。

## 无线连接

1. 在车机打开无线 CarPlay 配对页。在插件中心打开 CarPlay，选「无线」→「系统蓝牙配对」，在 Android 中配对后返回。
2. 点“查找车机”，选择已通过系统蓝牙配对的设备。插件通过安全 RFCOMM 在 iAP2 握手中读取 DER X.509 证书，自动计算 SHA-256 指纹并验证支持的 RSA/ECDSA 挑战签名。首次使用没有预置可信指纹的设备时，只有签名通过才会提示明确确认首次信任。此模式未验证厂商证书链，仅限确认是自己车机的驻车实验；拒绝、超时或签名错误均不继续。有厂商提供的可信指纹时，仍可在高级设置填写，手动指纹优先校验，不匹配不得自动降级。需要未支持的证书格式或专有认证时仍无法连接。
3. 确认后，插件通过系统 Wi-Fi 请求加入车机提供的 WPA2 热点。仅接受该网络网关作为无线接收端。车机完成身份验证并给出可用热点后，蓝牙引导通道关闭不再打断 Wi-Fi 连接。仅拒绝可选 HID / EA 字段时允许重新请求一次完整身份，不能跳过证书或挑战验证。使用车机声明或同一对端 mDNS 解析的 AirPlay 端口，均未收到时最多等待 5 秒，再使用配置值。
4. 首次连接时，先发送 AirPlay Pair Setup 请求，收到有效 M2 后提示输入由车机或授权测试台提供的 4 至 16 位配对码。插件不预置默认码。Pair Setup 和 Pair Verify 均通过后，按设备以单条加密记录保存配对身份和已验证的证书指纹；旧记录在新记录保存成功后迁移。再次连接自动核对两种身份；证书变化时拒绝连接，不静默接受。确认车机重置后可选择“忘记配对”，同时清除两种身份和 iAP2 握手历史。首次信任确认需同步更新主应用与插件。手动指纹可指定适用的蓝牙 MAC，留空保留旧版全局手动配置行为。

## 有线连接

仅适用于系统已建立 USB 数据网络、车机已开放 AirPlay 服务且支持上述配对方式的设备。选「USB 网络」→「连接 USB 网络」。无法自动识别唯一接收端时，在高级设置填写该接口同网段的车机地址及 AirPlay 端口。不使用 ICCOA AOA，也不切换 USB 角色、加载内核驱动或实现 iPhone USB 枚举。仅有普通 USB 互联口且系统未暴露数据网络的车机无法使用这条路径。

## 媒体与验证

手机端处理 iAP2、网络、控制邀请、配对和 AirPlay 会话。Daemon 使用独占桌面、H.264、限桌面应用的 PCM 和按显示器路由的触控。首版支持不超过 1920×1080 总像素、30 fps、双方协商的 48 kHz 双声道 PCM 和已识别的 HID 描述符。媒体使用有界本地套接字队列。已开始投屏后发生链路丢失时最多自动重试两次。手机面板和通知均可结束会话。

在仓库根目录执行 `bash scripts/verify-official-plugin-build.sh --keep-lab --device` 可生成同批次测试包并检查 ART 加载。模拟接收端覆盖首次配对、签名拒绝、控制邀请、加密事件和 HID 绑定。设备测试使用合成帧，未验证车机发现、真实配件认证、USB 角色、硬件画质和音画同步。

After Pair Verify, the AirPlay session connects to the receiver's negotiated event port on the selected network. It uses independent event keys and record counters, handles fragmented RTSP requests, acknowledges CSeq and dispatches HID reports against the verified receiver's /info descriptors. Unknown devices and unsupported descriptors cannot inject touch. Tests cover record authentication, fragmentation and HID binding.

See [source provenance](MIGRATION.md) and [third-party notices](THIRD-PARTY-NOTICES.md).

## Historical planning notes

> The audit and go/no-go decision below describe the early experiment, not the current API 3 connector. Retained for provenance and validation limits.

### Reference audit (2026-12-12)

| Reference | Pinned HEAD | Initial license / scope |
| --- | --- | --- |
| [CarDeck](https://github.com/shaonialife/cardeck/tree/38a3f2f438d7e48272d3cf42fcecda725f98c5bf) | `38a3f2f438d7e48272d3cf42fcecda725f98c5bf` | MIT root license verified; Android sender; individual source provenance still pending. |
| [Slipstream](https://github.com/cfraz89/slipstream/tree/052800f37b119dc7d2ef8c57dde092f4a74ec5f9) | `052800f37b119dc7d2ef8c57dde092f4a74ec5f9` | Core MIT/Apache-2.0 per README; Android APK AGPL-3.0; audit module boundaries before reuse. |
| [HyperCar](https://github.com/fw867/hypercar/tree/9eafa22973fb6fcdc77be1de84ff5ae6adb02685) | `9eafa22973fb6fcdc77be1de84ff5ae6adb02685` | GPL-3.0 root license verified; compatibility research only. |
| [DiPlay](https://github.com/shihabal3amri/DiPlay/tree/bf1238ee49dde1f23dd0b8ced1f46893107095f8) | `bf1238ee49dde1f23dd0b8ced1f46893107095f8` | Receiver, not sender; mixed copyleft and experimental accessory identity, not approved as a distributable test dependency. |

CarDeck reports an Audi MIB3 video/touch demonstration, not an independently verified OpalDesk result. Its published test workflow skips accessory verification. DiPlay reports an extracted accessory identity. Neither establishes an acceptable authentication path for OpalDesk. Do not import identity assets, weaken trust checks, or embed reference APKs. CarDeck's declared Android dependencies include AndroidX and Shizuku; UI and privilege management are not candidates for wholesale reuse. File-level origin and transitive dependency checks remain mandatory before code import. No upstream implementation is copied in this phase.

### Go / no-go

1. Verify an authorized peer and documented trust mechanism, including invalid-peer rejection. No production transport until this gate passes.
2. Verify discovery, connection and bounded media negotiation on an authorized test bench, then an original head unit while parked. Record actual device/firmware and audio/input results.
3. Check source provenance, license notices and dependencies for every imported file. Keep GPL/AGPL implementation out of the MIT host.
4. Only after gates 1–3, register `carplay` using `plugins/REGISTRATION.md`. Reuse existing session leases, encoder, input and audio facilities. Keep Android permission prompts and network ownership in the appropriate host component; no new global window manager.
5. Default to restricted driving UI; without trustworthy parked state, no general desktop or video playback. Preserve original head-unit navigation and controls. Fail closed on authentication and resource conflicts.

### Verification

Run `bash scripts/verify-android.sh :bridge:test :helper:testDebugUnitTest :helper:assembleDebug` from the project root. The selected vendor modules and retained security adapter are JVM-test-only, not a vehicle compatibility claim.

### Status

Initial reference pins and root-license review complete. At the start of this audit the Mac mini ADB tablet was offline; no original vehicle was available for testing. Full file-level audit, authorized authentication, hardware negotiation, audio and input remain open. Do not publish a plugin or register a functional catalog entry based on this probe.
