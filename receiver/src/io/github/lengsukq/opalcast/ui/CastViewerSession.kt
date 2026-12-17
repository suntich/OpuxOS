package io.github.lengsukq.opalcast.ui

import io.github.lengsukq.opaldesk.l10n.packString

import android.os.SystemClock
import android.view.View
import android.widget.Toast
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opalcast.compat.AndroidApiCompat
import io.github.lengsukq.opalcast.net.OpalCastClient
import io.github.lengsukq.opalcast.net.UsbTetherDiscovery
import io.github.lengsukq.opalcast.net.WifiLowLatencyLock
import io.github.lengsukq.opalcast.policy.CameraGeometry
import io.github.lengsukq.opalcast.policy.ReceiverPolicy
import io.github.lengsukq.opalcast.prefs.ReceiverPrefs

internal fun CastViewerActivity.startPeerSession() {
    val generation = ++sessionGeneration
    fun updateSession(action: () -> Unit) = runOnUiThread {
        if (generation == sessionGeneration && !isDestroyed && !isFinishing) action()
    }
    resetWorkspaceQuick()
    chrome.resetSecondaryControls()
    client?.stop()
    client = null
    connected = false
    refreshPerformanceHud()
    displayMode = initialDisplayMode
    remoteBlackout = false
    chrome.overlayTitle.text = peerName
    chrome.overlaySubtitle.text = packString(R.string.viewer_connecting_tls)
    chrome.overlayRetryBtn.visibility = View.GONE
    chrome.overlayCard.visibility = View.VISIBLE

    val usbForward = io.github.lengsukq.opaldesk.net.UsbAdbForwardRoutes.isRoute(targetHost)
    val boundNet = if (!usbForward && usbAdbFingerprint.isEmpty() && ReceiverPrefs.isUsbTetherEnabled(this)) {
        UsbTetherDiscovery.resolveBoundNetworkForHost(targetHost)
    } else {
        null
    }
    val wifiLock = wifiLowLatencyLock ?: WifiLowLatencyLock(this, "OpalCast:ViewerRx").also {
        wifiLowLatencyLock = it
    }
    if (boundNet == null && !usbForward && usbAdbFingerprint.isEmpty()) wifiLock.acquire() else wifiLock.release()

    val peerClient = OpalCastClient(
        host = targetHost,
        port = targetPort,
        savedAuthToken = "",
        usbAdbFingerprint = usbAdbFingerprint,
        usbAdbSecret = usbAdbSecret,
        pinContext = applicationContext,
        clientId = ReceiverPrefs.getOrCreateClientId(this),
        reqWidth = reqWidth,
        reqHeight = reqHeight,
        reqDpi = reqDpi,
        reqFps = reqFps,
        sessionRole = OpalCastClient.SESSION_ROLE_DESKTOP,
        audioEnabled = true,
        initialDisplayMode = initialDisplayMode,
        targetNetwork = boundNet,
        preferredCodec = AndroidApiCompat.resolvePreferredCastCodec(ReceiverPrefs.getVideoCodecPref(this)),
        preferredBitrateKbps = selectedBitrateKbps,
        defaultDisconnectReason = packString(R.string.client_disconnected),
        defaultRejectedMessage = packString(R.string.client_rejected),
        listener = object : OpalCastClient.Listener {
            override fun onWaitingForApproval() {
                updateSession {
                    chrome.overlaySubtitle.text = packString(R.string.viewer_waiting_approval)
                }
            }

            override fun onAuthenticated(peerName: String, authToken: String, permanent: Boolean, certFingerprint: String) {
                val resolvedName = peerName.ifBlank { targetLabel }
                if (usbAdbFingerprint.isEmpty()) ReceiverPrefs.recordRecentPeer(this@startPeerSession, targetHost, targetPort, resolvedName)
                updateSession {
                    this@startPeerSession.peerName = resolvedName
                    connected = true
                    scheduleReceiverGeometry()
                    refreshCastControlsIndicators()
                    refreshPerformanceHud()
                    chrome.overlayTitle.text = resolvedName
                    chrome.overlaySubtitle.text = packString(R.string.viewer_connected_waiting_frame)
                    chrome.statusLabel.text = packString(R.string.viewer_status_connected_fmt, resolvedName)
                    refreshToolbarStates(imeVis = imeBridgeView.isImeVisible)
                    scheduleAutoCollapse(2_400L)
                }
            }

            override fun onAppListReceived(apps: List<OpalCastClient.RemoteAppEntry>) {
                updateSession {
                    remoteApps = apps
                    activeAppPicker?.updateApps(apps)
                }
            }

            override fun onRemoteImeRequest(show: Boolean, inputType: Int) {
                updateSession {
                    if (show) {
                        val elapsed = if (lastTouchDownUptimeMs > 0L) {
                            (SystemClock.uptimeMillis() - lastTouchDownUptimeMs).coerceAtLeast(0L)
                        } else {
                            Long.MAX_VALUE
                        }
                        val allowSoft = ReceiverPolicy.shouldAutoShowReceiverSoftKeyboard(
                            hasPhysicalKeyboard = hasConnectedPhysicalKeyboard(),
                            lastModality = lastInputModality,
                            msSinceLastTouch = elapsed,
                        )
                        if (allowSoft) {
                            imeBridgeView.showIme(inputType)
                        } else {
                            // Bind local IME silently so Bluetooth/USB keyboards compose CJK
                            // locally on the receiver without popping up the soft keyboard.
                            imeBridgeView.focusForHardwareIme(inputType)
                        }
                    } else if (imeBridgeView.isImeVisible || imeBridgeView.isHardwareImeFocused) {
                        imeBridgeView.hideIme()
                    }
                }
            }

            override fun onRemoteMicState(active: Boolean, supported: Boolean, message: String) {
                updateSession {
                    if (!active) {
                        stopLocalMicCaptureOnly()
                        micEnabled = false
                    } else {
                        micEnabled = true
                    }
                    refreshToolbarStates(imeVis = imeBridgeView.isImeVisible)
                    if (message.isNotBlank()) Toast.makeText(this@startPeerSession, message, Toast.LENGTH_SHORT).show()
                }
            }

            override fun onRemoteCameraState(active: Boolean, supported: Boolean, rootRequired: Boolean, message: String, facing: String) {
                updateSession {
                    if (!active) {
                        stopLocalCameraCaptureOnly()
                        cameraEnabled = false
                    } else {
                        cameraEnabled = true
                        if (facing.isNotBlank()) {
                            val nextFacing = CameraGeometry.normalizeFacing(facing)
                            if (nextFacing != cameraFacing) {
                                cameraFacing = nextFacing
                                cameraCapturer?.switchFacing(nextFacing)
                            }
                        }
                    }
                    refreshToolbarStates(imeVis = imeBridgeView.isImeVisible)
                    if (message.isNotBlank()) Toast.makeText(this@startPeerSession, message, Toast.LENGTH_LONG).show()
                }
            }

            override fun onRemoteBlackoutChanged(blackout: Boolean) {
                updateSession {
                    remoteBlackout = blackout
                    refreshToolbarStates(imeVis = imeBridgeView.isImeVisible)
                }
            }

            override fun onRemoteFullscreenChanged(windowTitle: String) {
                updateSession {
                    val entered = remoteFullscreenTitle.isEmpty() && windowTitle.isNotEmpty()
                    remoteFullscreenTitle = windowTitle
                    if (windowTitle.isNotEmpty()) {
                        chrome.fullscreenExitChip.text = packString(R.string.viewer_exit_fullscreen)
                        chrome.fullscreenExitChip.contentDescription = packString(R.string.viewer_exit_fullscreen_fmt, windowTitle)
                        chrome.fullscreenExitChip.visibility = View.VISIBLE
                        if (entered && connected) revealToolbarForRemoteFullscreen()
                    } else {
                        chrome.fullscreenExitChip.visibility = View.GONE
                    }
                    refreshCastControlsIndicators()
                }
            }

            override fun onWorkspaceQuick(available: Boolean, reply: org.json.JSONObject?) = updateSession {
                val enabled = connected && available
                chrome.quickWorkspaceBtn.visibility = if (enabled) View.VISIBLE else View.GONE
                workspaceQuick.receive(enabled, reply)
            }

            override fun onDisplayModeChanged(displayMode: Int) {
                updateSession {
                    this@startPeerSession.displayMode = displayMode
                    scheduleReceiverGeometry()
                    refreshCastControlsIndicators()
                    updateStatusLabel()
                    refreshToolbarStates(imeVis = imeBridgeView.isImeVisible)
                }
            }

            override fun onVideoSizeChanged(width: Int, height: Int, fps: Int) {
                updateSession {
                    videoW = width.coerceAtLeast(2)
                    videoH = height.coerceAtLeast(2)
                    videoFps = fps
                    chrome.overlayCard.visibility = View.GONE
                    updateStatusLabel()
                    updateSurfaceAspectBounds()
                }
            }

            override fun onError(message: String) {
                updateSession {
                    chrome.resetSecondaryControls()
                    chrome.overlayTitle.text = packString(R.string.viewer_error_title)
                    chrome.overlaySubtitle.text = message
                    chrome.overlayRetryBtn.visibility = View.VISIBLE
                    chrome.overlayCard.visibility = View.VISIBLE
                }
            }

            override fun onRemoteDesktopEnded() = updateSession {
                resetWorkspaceQuick()
                connected = false
                Toast.makeText(this@startPeerSession, R.string.cast_desktop_ended, Toast.LENGTH_SHORT).show()
                if (usbAdbFingerprint.isNotEmpty()) {
                    startActivity(android.content.Intent(this@startPeerSession, CastHomeActivity::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
                }
                finish()
            }

            override fun onDisconnected(reason: String) {
                updateSession {
                    resetWorkspaceQuick()
                    if (usbAdbFingerprint.isNotEmpty()) {
                        if (!isFinishing && !isDestroyed) {
                            Toast.makeText(this@startPeerSession, R.string.viewer_disconnected_title, Toast.LENGTH_SHORT).show()
                            finish()
                        }
                        return@updateSession
                    }
                    chrome.resetSecondaryControls()
                    connected = false
                    refreshPerformanceHud()
                    heldForwardedKeyCodes.clear()
                    hideInitializedIme()
                    stopLocalMicCaptureOnly()
                    stopLocalCameraCaptureOnly()
                    micEnabled = false
                    cameraEnabled = false
                    refreshToolbarStates(imeVis = false)
                    if (chrome.overlayCard.visibility != View.VISIBLE) {
                        chrome.overlayTitle.text = packString(R.string.viewer_disconnected_title)
                        chrome.overlaySubtitle.text = reason
                        chrome.overlayRetryBtn.visibility = View.VISIBLE
                        chrome.overlayCard.visibility = View.VISIBLE
                    }
                }
            }
        },
    )
    client = peerClient
    activeSurface?.let { s -> if (s.isValid) peerClient.attachSurface(s) }
    peerClient.start()
}

private fun CastViewerActivity.resetWorkspaceQuick() {
    chrome.quickWorkspaceBtn.visibility = View.GONE
    workspaceQuick.reset()
}

internal fun CastViewerActivity.readReceiverWindowSpec(): io.github.lengsukq.opalcast.policy.ReceiverPolicy.PeerCastRequestSpec {
    val (w, h) = AndroidApiCompat.resolveWindowBoundsPx(this)
    return io.github.lengsukq.opalcast.policy.ReceiverPolicy.computePeerCastRequestSpec(
        w, h, resources.displayMetrics.densityDpi,
        AndroidApiCompat.resolveDisplayRefreshRateHz(AndroidApiCompat.resolveActivityDisplay(this)),
        android.os.Build.VERSION.SDK_INT,
    )
}
