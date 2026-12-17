package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.ui.packText

import android.widget.Toast
import android.view.Display
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import io.github.lengsukq.opaldesk.R
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.MoonlightHostState
import io.github.lengsukq.opaldesk.readMoonlightHostState
import io.github.lengsukq.opaldesk.moonlightCommand
import io.github.lengsukq.opaldesk.cast.OpalPeerCastMutex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Android device sends only. This entry is hidden in non-preview distributions. */
@Composable
internal fun MoonlightSharingSection(
    connected: Boolean,
    isZh: Boolean,
    showDiagnostics: Boolean = true,
    serviceControl: Boolean = false,
    onOpenRelated: (() -> Unit)? = null,
) {
    val ctx=LocalContext.current
    val onPhone=LocalView.current.display?.displayId==Display.DEFAULT_DISPLAY
    val scope=rememberCoroutineScope()
    var state by remember { mutableStateOf(MoonlightHostState()) }
    var busy by remember { mutableStateOf(false) }
    val role by OpalPeerCastMutex.roleFlow.collectAsState()
    LaunchedEffect(connected){
        if(!connected){state=MoonlightHostState();return@LaunchedEffect}
        while(true){
            val latest=withContext(Dispatchers.IO){BridgeClient.readMoonlightHostState()}
            if(!busy)state=latest
            delay(if(latest.enabled)1000 else 3000)
        }
    }
    fun command(op:Int,id:String="",pin:String=""){
        if(busy)return
        busy=true
        scope.launch {
            try{
                val result=withContext(Dispatchers.IO){BridgeClient.moonlightCommand(op,id,pin)}
                state=withContext(Dispatchers.IO){BridgeClient.readMoonlightHostState()}
                if(result.isNotEmpty()){
                    val message=when(result){
                        "lan_unavailable"->packText("ui.moonlight_sharing_section.connect_to_a_local_wi.4b647ae0", "Connect to a local Wi-Fi or Ethernet network", "请连接 Wi-Fi 或局域网网线", isZh)
                        "plugin_unavailable"->packText("ui.moonlight_sharing_section.moonlight_plugin_unavailable_check_t.95d5df4e", "Moonlight plugin unavailable; check the plugin center", "Moonlight 插件未安装或不可用，请检查插件中心", isZh)
                        "session_busy"->packText("ui.moonlight_sharing_section.end_the_other_casting_session.f53dbe17", "End the other casting session first", "请先结束其他投屏会话", isZh)
                        "expired"->if(isZh)"配对请求已失效，请重试" else "Pairing expired; try again"
                        else->packText("ui.moonlight_sharing_section.operation_failed_check_engine_lan.019ae8e7", "Operation failed; check engine, LAN and logs", "操作失败，请检查引擎、局域网和日志", isZh)
                    }
                    Toast.makeText(ctx,message,Toast.LENGTH_LONG).show()
                }
            }finally{busy=false}
        }
    }
    if (serviceControl) {
        OpalSwitchRow(
            title = stringResource(R.string.labs_moonlight),
            subtitle = stringResource(R.string.labs_moonlight_hint),
            checked = state.enabled,
            enabled = connected && state.available && onPhone && !busy && (!role.isReceiving || state.enabled),
            onCheckedChange = { enabled ->
                if (!enabled || !OpalPeerCastMutex.isReceivingActive) command(if (enabled) 1 else 2)
            },
        )
        when {
            !connected -> LabNote(R.string.labs_peripheral_offline)
            !state.available -> LabNote(R.string.labs_moonlight_unavailable)
            !onPhone -> LabNote(R.string.labs_moonlight_phone)
            role.isReceiving && !state.enabled -> LabNote(R.string.labs_moonlight_busy)
        }
        onOpenRelated?.let {
            SettingsLink(ChromeGlyph.APPS_GRID, stringResource(R.string.labs_moonlight_manage), onClick = it)
        }
        return
    }

    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
        .background(OpalPalette.ChipFill).padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        onOpenRelated?.let {
            SettingsLink(ChromeGlyph.CONTROL_CENTER, stringResource(R.string.labs_link_to),
                stringResource(R.string.labs_moonlight), onClick = it)
        }
        if (!state.available) LabNote(R.string.labs_moonlight_unavailable)
        if (!onPhone) LabNote(R.string.labs_moonlight_phone)
        if(state.enabled){
            OpalText(text=if(state.playing){packText("ui.moonlight_sharing_section.streaming.fe01e7a6", "Streaming", "投屏已连接", isZh)}else if(state.active){
                packText("ui.moonlight_sharing_section.starting_desktop_session.6c1c4fbd", "Starting desktop session", "正在建立桌面会话", isZh)
            }else{packText("ui.moonlight_sharing_section.waiting_for_moonlight.e7a8f746", "Waiting for Moonlight", "等待 Moonlight 连接", isZh)},
                fontSize=12.sp,color=OpalPalette.TextSecondary)
            OpalText(text=state.address, fontSize=15.sp)
            if(showDiagnostics) state.stats?.let{s->
                if(s.width>0&&s.height>0)OpalText(text="${s.width}×${s.height} @ ${s.fps} Hz · ${s.dpi} DPI",
                    fontSize=12.sp,color=OpalPalette.TextSecondary)
                OpalText(text=if(isZh)"平均发送 ${s.avgFps.toInt()} FPS · ${s.wireKbps.toInt()} kbps · 编码目标 ${s.encoderKbps} kbps"
                    else "Avg sent ${s.avgFps.toInt()} FPS · ${s.wireKbps.toInt()} kbps · Encoder target ${s.encoderKbps} kbps",
                    fontSize=11.sp,color=OpalPalette.TextMuted)
                OpalText(text=if(isZh)"编码 ${s.audioBackend} · Wi-Fi 锁 ${if(s.wifiLatencyLockHeld)"持有" else "未持有"} · 硬件时钟 ${s.audioCaptureClockPpm}ppm (${s.audioCaptureClockObservations}次)"
                    else "Codec ${s.audioBackend} · Wi-Fi lock ${s.wifiLatencyLockHeld} · HW clock ${s.audioCaptureClockPpm}ppm (${s.audioCaptureClockObservations})",
                    fontSize=11.sp,color=OpalPalette.TextMuted)
                OpalText(text=packText("ui.moonlight_sharing_section.capture_max_arg1_us_encode.b70d68f1", "Capture max {arg1}us · Encode avg {arg2}us · Wire avg/max {arg3}/{arg4}us · Queue max {arg5}us", "采集最大 {arg1}μs · 编码均值 {arg2}μs · 发送均值/最大 {arg3}/{arg4}μs · 排队最大 {arg5}μs", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(s.audioCaptureMaxUs), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(s.audioEncodeAvgUs), "arg3" to io.github.lengsukq.opaldesk.l10n.packArgument(s.audioWireAvgUs), "arg4" to io.github.lengsukq.opaldesk.l10n.packArgument(s.audioWireMaxUs), "arg5" to io.github.lengsukq.opaldesk.l10n.packArgument(s.audioQueueMaxUs))),
                    fontSize=11.sp,color=OpalPalette.TextMuted)
                OpalText(text=if(isZh)"音频 ${s.audioPacketsPerSecond.toInt()}包/秒 · 最大间隔 ${s.audioMaxSendGapMs}ms · 最大编码耗时 ${s.audioMaxEncodeMs}ms"
                    else "Audio ${s.audioPacketsPerSecond.toInt()} packets/s · Max gap ${s.audioMaxSendGapMs}ms · Max encode ${s.audioMaxEncodeMs}ms",
                    fontSize=11.sp,color=OpalPalette.TextMuted)
                OpalText(text=packText("ui.moonlight_sharing_section.encoded_buffer_arg1_ms_encoder.86f740a3", "Encoded buffer {arg1}ms · Encoder starvation {arg2} · Clock correction {arg3} samples", "编码缓冲 {arg1}ms · 编码欠载 {arg2} · 时钟纠偏 {arg3}采样", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(s.audioEncodedBufferedMs), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(s.audioEncoderStarvations), "arg3" to io.github.lengsukq.opaldesk.l10n.packArgument(s.audioClockCorrectedSamples))),
                    fontSize=11.sp,color=OpalPalette.TextMuted)
                OpalText(text=packText("ui.moonlight_sharing_section.audio_gaps_10_20_40ms.93495dba", "Audio gaps >10/20/40ms: {arg1}/{arg2}/{arg3}", "音频间隔超 10/20/40ms：{arg1}/{arg2}/{arg3}", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(s.audioGapsOver10Ms), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(s.audioGapsOver20Ms), "arg3" to io.github.lengsukq.opaldesk.l10n.packArgument(s.audioGapsOver40Ms))),
                    fontSize=11.sp,color=OpalPalette.TextMuted)
                OpalText(text=packText("ui.moonlight_sharing_section.audio_buffer_arg1_ms_underruns.5bbd4650", "Audio buffer {arg1}ms · Underruns {arg2} · Late {arg3} · Dropped {arg4} · Silent {arg5}", "音频缓冲 {arg1}ms · 欠载 {arg2} · 迟发 {arg3} · 丢帧 {arg4} · 静音帧 {arg5}", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(s.audioBufferedMs), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(s.audioUnderflows), "arg3" to io.github.lengsukq.opaldesk.l10n.packArgument(s.audioLatePackets), "arg4" to io.github.lengsukq.opaldesk.l10n.packArgument(s.audioDroppedFrames), "arg5" to io.github.lengsukq.opaldesk.l10n.packArgument(s.audioSilentFrames))),
                    fontSize=11.sp,color=OpalPalette.TextMuted)
                OpalText(text=if(isZh)"丢弃帧 ${s.droppedFrames} · FEC 报告 ${s.fecReports} · ${if(s.audioCaptureActive)"音频采集" else "静音降级"}"
                    else "Dropped ${s.droppedFrames} · FEC reports ${s.fecReports} · ${if(s.audioCaptureActive)"Audio capture" else "Silent fallback"}",
                    fontSize=11.sp,color=OpalPalette.TextMuted)
            }
            OpalText(text=if(isZh)"在 Moonlight 添加此 IP，选择 OpalDesk DeX。首次连接时，将客户端显示的四位 PIN 输入手机。"
                else "Add this IP in Moonlight and select OpalDesk DeX. Enter the client's four-digit PIN on the phone.",
                fontSize=11.sp,color=OpalPalette.TextMuted)
            OpalText(text=if(state.discovered){packText("ui.moonlight_sharing_section.lan_discovery_registered.1056b5a9", "LAN discovery registered", "局域网自动发现已注册", isZh)}
                else {if(isZh)"自动发现尚未就绪，请在 Moonlight 中手动添加上方 IP，并确认两端位于同一局域网。" else "Discovery pending; add the IP above manually and ensure both devices are on the same LAN."},
                fontSize=11.sp,color=OpalPalette.TextMuted)
            OpalText(text=packText("ui.moonlight_sharing_section.preview_resolution_and_codec_depend.f251c346", "Preview: resolution and codec depend on device capabilities. Encrypted video, audio and control; use trusted LANs.", "内测：分辨率和编码取决于设备能力。音视频及控制消息加密；仅在可信网络使用。", isZh),
                fontSize=11.sp,color=OpalPalette.TextMuted)
            if(state.active&&onPhone)OpalButton(label=if(isZh)"断开会话" else "Disconnect",enabled=!busy,compact=true,filled=false,onClick={command(5)})
            state.pending?.let{request->
                var pin by remember(request.id){mutableStateOf("")}
                OpalText(text=if(isZh)"配对请求 · ${request.peer}" else "Pairing request · ${request.peer}",fontSize=13.sp)
                OpalText(text=request.fingerprint.take(16),fontSize=11.sp,color=OpalPalette.TextMuted)
                if(onPhone){
                    OpalTextInput(value=pin,onValueChange={pin=it.filter{c->c in '0'..'9'}.take(4)},
                        placeholder=if(isZh)"输入 Moonlight 显示的 4 位 PIN" else "Moonlight 4-digit PIN",
                        modifier=Modifier.fillMaxWidth(),password=true)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        OpalButton(label=packText("ui.moonlight_sharing_section.reject.413e6255", "Reject", "拒绝", isZh),compact=true,filled=false,enabled=!busy,
                            onClick={pin="";command(4,request.id)})
                        OpalButton(label=if(isZh)"配对并信任" else "Pair & trust",compact=true,enabled=pin.length==4&&!busy,
                            onClick={val code=pin;pin="";command(3,request.id,code)})
                    }
                }
            }
            if(state.pins.isNotEmpty()){
                OpalText(text=if(isZh)"已信任设备" else "Trusted clients",fontSize=12.sp,color=OpalPalette.TextSecondary)
                state.pins.forEach{fingerprint->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                        OpalText(text=fingerprint.take(16),fontSize=12.sp)
                        if(onPhone)OpalButton(label=if(isZh)"撤销信任" else "Revoke",compact=true,filled=false,
                            enabled=!busy,onClick={command(6,fingerprint)})
                    }
                }
            }
        }
    }
}
