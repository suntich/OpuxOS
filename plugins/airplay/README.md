# OpalDesk AirPlay 插件（实验）

纯 JVM/Kotlin 实现的 AirPlay 屏幕镜像发送端官方插件（Host API 3，DEX-only，零原生库依赖）。

## 功能特性

- **局域网 mDNS/NSD 自动发现**：同时监听 `_airplay._tcp.`、`_raop._tcp.`、`_leboremote._tcp.`、`_db_cast_screen._tcp.`，支持 DNS-SD 名称反转义、64 位 `features` 位掩码解析、RAOP 元数据与乐播/HappyCast 端口关联。
- **多端口能力探测与自适应编码**：按优先级探测 `raopPort` → 广播端口 → `7000` → HappyCast 专用端口 `52244-52246`，解析接收端 `/info` Binary Plist 中的 `displays[0]` 分辨率、最大帧率与码率上限，自动计算偶数对齐的视频配置（默认 1920×1080@60fps / 16Mbps，最低 640×360 / 8Mbps）。
- **HAP 配对与凭据持久化**：支持临时配对（Transient Pairing）与 HAP SRP-6a 3072-bit PIN 码配对（`/pair-setup` + `/pair-verify`），Ed25519 私钥种子通过 `ProjectionPairStore` 绑定设备并由 Android Keystore AES-256-GCM 加密存储。
- **低延迟视频与音频传输**：复用 OpalDesk 宿主独占 `VirtualDisplay` 与硬件 H.264 编码器，经私有本地套接字对中继，封装 128 字节 AirPlay 镜像帧头（ChaCha20-Poly1305），支持 NTP 计时应答与可选 48 kHz 桌面音频推流。

## 适用范围

仅支持允许 HAP 加密配对的接收端。已保存凭据时必须先验证设备身份；验证失败不会删除凭据，也不会自动降级为明文。需在确认接收端后手动忘记配对才能重新配对。仅提供实验性独立桌面投屏，未逐型号验证 Apple TV、Mac 或第三方接收端，不支持绕过接收端认证或播放受保护内容。

## 构建与测试

```bash
./gradlew -PairplayLab=true :airplay-lab:test :airplay-lab:dexAirPlayLab
```
