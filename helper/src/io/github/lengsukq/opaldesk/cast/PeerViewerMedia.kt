package io.github.lengsukq.opaldesk.cast

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

internal fun PeerCastViewerActivity.startRemoteMicFromHost() {
    if (!connected || micCapturer != null) return
    val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    if (granted) {
        enableRemoteMic()
    } else {
        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }
}

internal fun PeerCastViewerActivity.toggleRemoteMic() {
    if (!connected) {
        Toast.makeText(this, "请等待投屏连接完成后再开启麦克风", Toast.LENGTH_SHORT).show()
        return
    }
    if (micEnabled) {
        disableRemoteMic()
        return
    }
    startRemoteMicFromHost()
}

internal fun PeerCastViewerActivity.enableRemoteMic() {
    val peer = client ?: return
    stopLocalMicCaptureOnly()
    val cap = PeerMicCapturer(
        sampleRate = PeerMicCapturer.DEFAULT_SAMPLE_RATE,
        onPcmFrame = { pcm -> client?.sendMicFrame(pcm) },
        onError = { err ->
            runOnUiThread {
                disableRemoteMic()
                Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
            }
        },
    )
    if (!cap.start()) {
        return
    }
    micCapturer = cap
    micEnabled = true
    peer.sendMicConfig(true, PeerMicCapturer.DEFAULT_SAMPLE_RATE, PeerMicCapturer.DEFAULT_CHANNELS)
}

internal fun PeerCastViewerActivity.disableRemoteMic() {
    stopLocalMicCaptureOnly()
    micEnabled = false
    client?.sendMicConfig(false, PeerMicCapturer.DEFAULT_SAMPLE_RATE, PeerMicCapturer.DEFAULT_CHANNELS)
}

internal fun PeerCastViewerActivity.stopLocalMicCaptureOnly() {
    micCapturer?.stop()
    micCapturer = null
}

internal fun PeerCastViewerActivity.startRemoteCameraFromHost() {
    if (!connected || cameraCapturer != null) return
    val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    if (granted) {
        enableRemoteCamera()
    } else {
        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }
}

internal fun PeerCastViewerActivity.toggleRemoteCamera() {
    if (!connected) {
        Toast.makeText(this, "请等待投屏连接完成后再开启摄像头映射", Toast.LENGTH_SHORT).show()
        return
    }
    if (cameraEnabled) {
        disableRemoteCamera()
        return
    }
    startRemoteCameraFromHost()
}

internal fun PeerCastViewerActivity.enableRemoteCamera() {
    val peer = client ?: return
    stopLocalCameraCaptureOnly()
    val desiredFacing = cameraFacing
    val cap = PeerCameraCapturer(
        context = this,
        initialFacing = desiredFacing,
        onJpegFrame = { jpeg -> client?.sendCameraFrame(jpeg) },
        onError = { err ->
            runOnUiThread {
                disableRemoteCamera()
                Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
            }
        },
    )
    if (!cap.start()) {
        return
    }
    cameraCapturer = cap
    cameraEnabled = true
    peer.sendCameraConfig(true, facing = desiredFacing)
}

internal fun PeerCastViewerActivity.flipRemoteCamera() {
    if (!connected || !cameraEnabled) return
    val next = if (cameraFacing == "back") "front" else "back"
    cameraFacing = next
    cameraCapturer?.switchFacing(next)
    client?.sendCameraConfig(true, facing = next)
}

internal fun PeerCastViewerActivity.disableRemoteCamera() {
    stopLocalCameraCaptureOnly()
    cameraEnabled = false
    client?.sendCameraConfig(false)
}

internal fun PeerCastViewerActivity.stopLocalCameraCaptureOnly() {
    cameraCapturer?.stop()
    cameraCapturer = null
}
