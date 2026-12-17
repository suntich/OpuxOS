package io.github.lengsukq.opalcast.ui

import io.github.lengsukq.opalcast.net.CastTargetGate

internal enum class CastSetting(val terms: String, private val labSearchOnly: Boolean = false) {
    CODEC("画质与性能 视频与解码 视频解码 编码 硬解 性能 自动 推荐 codec video decoding hardware quality auto h264 h.264 hevc h265 h.265"),
    FPS("画质与性能 目标帧率 刷新率 自定义 高刷 185 fps hz frame rate refresh quality performance"),
    BITRATE("画质与性能 视频码率 默认码率 清晰度 网速 带宽 码率 比特率 自动 quality video performance bitrate mbps bandwidth auto"),
    LABS("实验室 实验性 内测 低延迟 labs experiment beta low latency"),
    USB("USB 网络共享 USB共享 有线 connection tethering network", labSearchOnly = true),
    AV1("AV1 实验解码 硬解 接收 AV1 experimental decoding", labSearchOnly = true),
    TRUST("连接与安全 清除信任设备 已信任设备 证书 配对 授权 connection security clear trusted devices certificate pairing"),
    THEME("外观与语言 主题 深色 浅色 系统 appearance theme dark light system"),
    TOOLBAR("外观 被投屏 接收 投屏工具栏 显示 隐藏 悬浮球 大小 尺寸 闲置 背景 白环 透明度 appearance receiver cast display show hide tools toolbar handle size idle transparency opacity"),
    LANGUAGE("外观与语言 中文 英文 系统 appearance language chinese english system"),
    ABOUT("关于与帮助 版本更新 意见反馈 社区 about version update help feedback github qq opalcast");

    fun matches(query: String): Boolean {
        if (query.isBlank()) return !labSearchOnly
        return query.trim().split(Regex("\\s+")).all { terms.contains(it, ignoreCase = true) }
    }
}

internal fun castDeviceKey(host: String, port: Int, verifiedFingerprint: String?) =
    verifiedFingerprint?.takeIf { it.isNotBlank() } ?: CastTargetGate.endpoint(host, port)

internal fun compactCastToolbar(widthDp: Float, fontScale: Float) =
    widthDp < 424f || (fontScale >= 1.3f && widthDp < 480f)
