# OpalDesk ICCOA Carlink 手机发送端

实验版将独立桌面投到车机。已验证协议回环与 Android 动态加载，尚未用原厂车机验证兼容性、画质、音画同步或触控精度。请先在停放的车辆或测试台上验证。插件不根据车速自动断开，响应车机暂停、恢复和结束请求。驾驶时请勿操作桌面。

常规安装请从[官方插件中心](../README.md)获取对应渠道的 API 3 包，连接逻辑见[投屏 SDK](../PROJECTION-SDK.md)。下文的本地试用针对 `bash scripts/verify-official-plugin-build.sh --keep-lab` 导出的同批次调试包。每批调试 APK 按临时公钥隔离引擎的插件包、版本记录和插件配置。换批次后请重新导入所需的同批插件。两个插件可以单独安装，也可以共存，同一时间只有一个可以占用独立桌面。

## 附近车机提示

自动弹窗需要支持此功能的新版主应用，仅升级插件不会新增弹窗。引擎连接且插件已安装时，打开手机端插件中心，保持插件设置收起。首次点“查找附近车机”授权，之后进入页面会自动扫描 20 秒。请在驻车时开启车机配对页。发现候选设备会弹出列表，点选后才会发起配对或连接。ICCOA 依据 BLE 服务或名称识别，CarPlay 依据经典蓝牙服务、名称或车载音响类别识别。普通车载音响也可能入选，未出现提示时可使用下方手动流程。退出页面即停止自动扫描。

## 本地试用

1. 在测试设备上使用同一目录的 `helper-debug.apk` 与 `iccoa.oplugin`。每次验证生成独立的临时公钥，不能与正式版或其他批次混用。APK 与现有安装可能签名冲突，请保留原有数据。完成 OpalDesk 引擎激活，结束其他独占投屏会话。
2. 在手机插件中心本地导入 `iccoa.oplugin`，进入 ICCOA Carlink 设置。默认最高 30 fps、8 Mbps，声音和反控开启。帧率、码率、声音、反控和水平／垂直触控偏移在重新连接后生效。
3. 无线优先。打开车机 Carlink 的热点配对页，在手机点“查找车机”，授权附近设备和本地网络，核对名称和地址尾号并选择自己的车机，输入车机显示的六位码，确认系统 Wi-Fi 请求。支持车机 WPA2 热点（1002）和 Wi-Fi Direct 自主群组（1001）。后者要求系统支持 P2P、车机提供符合 Android 要求的 DIRECT- 群组名与密码，且手机没有其他冲突群组。广播 ICCOA 服务和已保存的车机会优先展示。系统只返回名称时，展开「其他蓝牙设备」查找；耳机或音响也会出现，服务标记不代表身份已验证。部分车机会限制手机厂商身份。
4. 有线时请使用数据线连接车机互联口，待车机切换至 Android Open Accessory 模式后选择「USB」→「连接 USB 配件」并确认系统授权。匹配 ICCOA / CarLink 配件和包含配对字段的序列号。当前 AOA 配置使用 57209 认证和 15550 媒体端口。
5. 手机面板或常驻通知可断开。手机保存随机客户端标识。首次认证成功且收到已验证的加密 CONTROL 帧后，才会用 Android Keystore 加密保存双方配对身份。不会保存配对码或热点密码。再次选择相同蓝牙地址可快速认证。车机更换密钥时，请在设备列表点“忘记配对”后重新输入验证码。声音仅采集宿主授权的桌面应用，设备不支持时可能无声。失败时记录车型、车机固件、手机系统、连接方式、阶段和错误码，请勿分享配对码、热点密码或 USB 序列号。

从 0.2.4 起，车机明确上报抬手但已清空触点时，沿用本次手势最后的有效位置。暂停、取消或断开不会触发点击。图标偏小时，可在 DeX 设置搜索「外接桌面界面缩放」，尝试 150% 至 175%。此项也会影响其他外接屏。

从 0.2.3 起，默认在手机端启用 Carlink 通知后进入配对，不额外写入车机的 CCCD。部分车机不会确认该写入，旧版会报 ble_subscribe_timeout。若输入配对码后出现 ble_offer_timeout，可在插件设置中开启「写入车机蓝牙通知配置（CCCD）」并重新连接。两种模式均保留身份校验。

从 0.2.2 起，插件扫描时跳过不可连接的 BLE 广播。首次 GATT 建连超时或断开时会重试一次，仅限开始配对前。MTU 回调缺失时，等待 2.5 秒后继续发现服务。诊断日志中的 ble_connect_timeout、ble_services_timeout、ble_subscribe_timeout 和 ble_offer_timeout 分别对应蓝牙建连、服务发现、通知订阅和等待车机网络参数。

已开始投屏的会话遇到网络或控制链路中断时，宿主最多重试两次，间隔 2.5 秒和 5 秒。用户断开、明确的车机结束指令和认证失败不会触发自动重试。蓝牙地址变化时需要重新选择。

同目录的 `carplay.oplugin` 为 CarPlay 实验包。使用条件和授权步骤见 CarPlay 试用说明（仓库内 `plugins/carplay/README.md`，试用包内 `carplay/README.md`）。

## 如何判断连接到了哪一步

- 蓝牙已连上但未发现服务：请先确认车机已进入 **ICCOA CarLink** 配对页，核对名称与地址尾号。手机能播放蓝牙音乐不代表支持车联。
- 验证码提交后一直等待：保持车机配对页打开；若提示没有收到网络参数，请按提示核对 CCCD 通知设置。收到系统 Wi-Fi 请求后，请允许连接。
- 车机返回拒绝：这与手机找不到蓝牙服务不同。先检查车机授权设置。若仍失败，请保留返回值并反馈，不要反复删除已保存的身份。
- 未检测到 USB 配件：请先核对有线 CarLink 模式、数据线和端口。充电成功或存在 USB 网卡都不代表已进入 AOA 模式。

## 实现和验证

Helper 端 IccoaConnector 负责 BLE、配对、AUTH、CONTROL、WFD RTSP、UIBC 与 AOA 分路。Daemon 端 IccoaExtensionImpl 通过通用 ProjectionProvider 使用独占桌面、H.264、限定 UID 的 AAC-LC、触控与按键。无线媒体经移交的 TCP socket 发送，USB 经本地 socket 与 AOA 复用。两种连接共用 MPEG-TS、RTP/TCP 和有界队列。

在仓库根目录运行

```bash
bash scripts/verify-android.sh -PiccoaLab=true :iccoa-lab:test :iccoa-lab:dexIccoaLab
bash scripts/verify-official-plugin-build.sh --keep-lab
# 已连接一台授权 Android 设备时可追加 ART 验证
bash scripts/verify-official-plugin-build.sh --keep-lab --device
```

输出在 `build/projection-lab.*`。用 `shasum -a 256 -c SHA256SUMS` 在产物目录校验。脚本不安装 APK，不保留临时插件私钥。省略 `--keep-lab` 不导出试用包。仅限本地调试，不可发布。

Wi-Fi 回环覆盖指定网络接口的认证与加密确认，USB 模拟车机覆盖分路、协商、音视频封装及输入。ART 冒烟测试用合成帧和本地 socket 检查动态插件发送及退出。BLE、系统授权、USB 实际传输、硬件编码和真实车机仍需联调。

代码包含 [OneAboveAll1964](https://github.com/OneAboveAll1964) 开发的 FT 组件。请保留随附的 ICCOA 第三方说明、LICENSE 和 NOTICE。
