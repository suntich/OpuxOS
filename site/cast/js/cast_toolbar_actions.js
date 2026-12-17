import { readTargetFps, setTargetFps } from './frame_rate.js';
import { clearReceiverToolbarOverride, isReceiverToolbarHidden, syncHiddenFullscreenExits } from './receiver_toolbar_preference.js';
import { DEFAULT_CAST_PORT } from './endpoint.js';
import { DEFAULT_CAMERA_FPS, DEFAULT_CAMERA_HEIGHT, DEFAULT_CAMERA_WIDTH } from './camera_capturer.js';
import { formatShortFingerprint } from './desktop_bridge.js';
import { DEFAULT_MIC_CHANNELS, DEFAULT_MIC_SAMPLE_RATE } from './mic_capturer.js';
import {
  encodeCameraConfig,
  encodeMicConfig,
  encodeSystemAction,
  SESSION_ROLE_STANDALONE_APP,
  SYS_TOGGLE_BLACKOUT,
  TYPE_CAMERA_CONFIG,
  TYPE_MIC_CONFIG,
  TYPE_SYSTEM_ACTION,
  VIDEO_CODEC_HEVC,
  VIDEO_CODEC_AV1,
} from './protocol.js';
import { loadSavedDevices } from './cast_storage.js';
import { t } from './i18n.js';
import { attachDeviceWorkspace, workspaceRouteKey } from './workspace_ui.js';

const $ = (id) => document.getElementById(id);

export function enterStageView(app, peerLabel, showApprovalWait) {
  const isStandalone = app.sessionRole === SESSION_ROLE_STANDALONE_APP;
  $('lobbyView').hidden = true;
  $('stageView').hidden = false;
  clearReceiverToolbarOverride(app);
  $('stagePeerName').textContent = isStandalone && app.standaloneAppLabel ? app.standaloneAppLabel : peerLabel;
  $('approvalOverlay').hidden = !showApprovalWait;
  $('tbHomeBtn').hidden = isStandalone;
  if ($('tbBlackoutBtn')) $('tbBlackoutBtn').hidden = isStandalone;
  $('tbAppsBtn').hidden = isStandalone;
  $('tbAudioBtn').hidden = false;
  if ($('tbDisconnectBtn')) {
    $('tbDisconnectBtn').textContent = isStandalone && app.desktop.enabled ? t('stage.closeWindowBtn') : t('stage.disconnectBtn');
    $('tbDisconnectBtn').title = isStandalone && app.desktop.enabled ? t('stage.closeWindowTitle') : t('stage.disconnectTitle');
  }
  app.standalone.syncPinButtonUi();
  setTargetFps($('liveFpsSelect'), readTargetFps($('castFpsSelect')));
  $('liveBitrateSelect').value = $('castBitrateSelect').value;
  app.syncBitrateInputsUi('live');
  $('connectCastBtn').disabled = false;
  $('connectCastBtn').textContent = app.desktop.enabled ? t('cast.connectDesktopBtn') : t('cast.connectWebBtn');
}

export function updateTelemetry(app) {
  const parts = [`${app.remoteWidth}×${app.remoteHeight}`];
  if (app.remoteFps > 0) parts.push(`${app.remoteFps}fps`);
  if (app.lastRttMs > 0) parts.push(`${app.lastRttMs}ms`);
  parts.push(app.remoteCodecId === VIDEO_CODEC_AV1 ? 'AV1' : app.remoteCodecId === VIDEO_CODEC_HEVC ? 'HEVC' : 'H.264');
  if (app.remoteCodecId === VIDEO_CODEC_AV1 && app.av1DecodeMs != null) {
    parts.push(`decode ${app.av1DecodeMs}ms / q${app.videoDecodeQueueSize || 0}`);
  }
  if (app.bitrateMode === 'auto') {
    parts.push(
      app.autoAdaptiveBitrateKbps > 0
        ? t('stage.telemetryAutoBitrate', { mbps: Math.round(app.autoAdaptiveBitrateKbps / 1000) })
        : t('stage.telemetryAutoBitrateShort')
    );
  }
  if (app.injectStatus === 2) parts.push('UHID');
  else if (app.injectStatus === -1) parts.push(t('stage.telemetryTouchLimited'));
  const telemetry = parts.join(' · ');
  $('stageTelemetry').textContent = telemetry;
  const hud = $('workspaceStatsText');
  if (hud) hud.textContent = telemetry;
}

export function toggleBlackout(app) {
  if (!app.authenticated || app.sessionRole === SESSION_ROLE_STANDALONE_APP) return;
  app.blackoutActive = !app.blackoutActive;
  syncBlackoutUi(app);
  app.sendOpalFrame(TYPE_SYSTEM_ACTION, 0, encodeSystemAction(SYS_TOGGLE_BLACKOUT, app.blackoutActive ? 1 : 0));
  app.showToast(app.blackoutActive ? t('cast.blackoutOnToast') : t('cast.blackoutOffToast'));
}

export function syncBlackoutUi(app) {
  const btn = $('tbBlackoutBtn');
  if (!btn) return;
  btn.classList.toggle('active', Boolean(app.blackoutActive));
  btn.textContent = app.blackoutActive ? t('stage.blackoutOnBtn') : t('stage.blackoutBtn');
}

export async function toggleRemoteMic(app) {
  if (!app.authenticated) {
    app.showToast(t('cast.micNeedConnectToast'));
    return;
  }
  if (app.micEnabled) {
    disableRemoteMic(app, true);
    return;
  }
  const ok = await app.mic.start();
  if (!ok) return;
  app.micEnabled = true;
  syncMicUi(app);
  app.sendOpalFrame(TYPE_MIC_CONFIG, 0, encodeMicConfig({
    enabled: true,
    codec: 'pcm16',
    sampleRate: DEFAULT_MIC_SAMPLE_RATE,
    channels: DEFAULT_MIC_CHANNELS,
  }));
}

export function disableRemoteMic(app, notifyServer = true) {
  app.mic.stop();
  app.micEnabled = false;
  syncMicUi(app);
  if (notifyServer && app.authenticated) {
    app.sendOpalFrame(TYPE_MIC_CONFIG, 0, encodeMicConfig({
      enabled: false,
      codec: 'pcm16',
      sampleRate: DEFAULT_MIC_SAMPLE_RATE,
      channels: DEFAULT_MIC_CHANNELS,
    }));
  }
}

export function syncMicUi(app) {
  const status = $('castMicStatus');
  if (status) status.hidden = !app.micEnabled;
  const btn = $('tbMicBtn');
  if (!btn) return;
  const on = Boolean(app.micEnabled);
  btn.classList.toggle('active-emerald', on);
  btn.classList.remove('active');
  btn.title = on ? t('stage.micOnTitle') : t('stage.micTitle');
  btn.setAttribute('aria-label', on ? t('stage.micOffAria') : t('stage.micAria'));
}

export async function toggleRemoteCamera(app) {
  if (!app.authenticated) {
    app.showToast(t('cast.camNeedConnectToast'));
    return;
  }
  if (app.cameraEnabled) {
    disableRemoteCamera(app, true);
    return;
  }
  const ok = await app.camera.start();
  if (!ok) return;
  app.cameraEnabled = true;
  syncCameraUi(app);
  app.sendOpalFrame(TYPE_CAMERA_CONFIG, 0, encodeCameraConfig({
    enabled: true,
    codec: 'mjpeg',
    width: DEFAULT_CAMERA_WIDTH,
    height: DEFAULT_CAMERA_HEIGHT,
    fps: DEFAULT_CAMERA_FPS,
    facing: 'front',
  }));
}

export function disableRemoteCamera(app, notifyServer = true) {
  app.camera.stop();
  app.cameraEnabled = false;
  syncCameraUi(app);
  if (notifyServer && app.authenticated) {
    app.sendOpalFrame(TYPE_CAMERA_CONFIG, 0, encodeCameraConfig({
      enabled: false,
      codec: 'mjpeg',
      width: DEFAULT_CAMERA_WIDTH,
      height: DEFAULT_CAMERA_HEIGHT,
      fps: DEFAULT_CAMERA_FPS,
      facing: 'front',
    }));
  }
}

export function syncCameraUi(app) {
  const status = $('castCameraStatus');
  if (status) status.hidden = !app.cameraEnabled;
  const btn = $('tbCameraBtn');
  if (!btn) return;
  const on = Boolean(app.cameraEnabled);
  btn.classList.toggle('active-emerald', on);
  btn.classList.remove('active');
  btn.title = on ? t('stage.camOnTitle') : t('stage.camTitle');
  btn.setAttribute('aria-label', on ? t('stage.camOffAria') : t('stage.camAria'));
}

export function syncKeyboardUi(open) {
  const btn = $('tbKeyboardBtn');
  if (!btn) return;
  const on = Boolean(open);
  btn.classList.toggle('active', on);
  btn.title = on ? t('stage.keyboardHideTitle') : t('stage.keyboardTitle');
  btn.setAttribute('aria-label', on ? t('stage.keyboardHideAria') : t('stage.keyboardAria'));
}

export function syncAudioUi(app, st) {
  const btn = $('tbAudioBtn');
  if (!btn) return;
  const onIcon = btn.querySelector('.tb-icon-sound-on');
  const offIcon = btn.querySelector('.tb-icon-sound-off');
  const lbl = btn.querySelector('.tb-inline-label');
  if (st.needsGesture) {
    onIcon?.toggleAttribute('hidden', false);
    offIcon?.toggleAttribute('hidden', true);
    if (lbl) {
      lbl.textContent = t('stage.audioUnlockLabel');
      lbl.hidden = false;
    }
    btn.classList.add('active');
    btn.title = t('stage.audioUnlockTitle');
    btn.setAttribute('aria-label', t('stage.audioUnlockLabel'));
    app.showToast(t('cast.audioGestureToast'), t('cast.audioUnlockAction'), () => app.audio.resumeFromGesture());
  } else if (st.muted) {
    onIcon?.toggleAttribute('hidden', true);
    offIcon?.toggleAttribute('hidden', false);
    if (lbl) lbl.hidden = true;
    btn.classList.remove('active');
    btn.title = t('stage.audioMutedTitle');
    btn.setAttribute('aria-label', t('stage.audioRestoreAria'));
  } else {
    onIcon?.toggleAttribute('hidden', false);
    offIcon?.toggleAttribute('hidden', true);
    if (lbl) lbl.hidden = true;
    btn.classList.remove('active');
    btn.title = t('stage.audioTitle');
    btn.setAttribute('aria-label', t('stage.audioAria'));
  }
}

export function syncFullscreenUi(app = null) {
  if (app?.desktop?.enabled && Boolean(app.isNativeFullscreen) !== Boolean(app.toolbarWasNativeFullscreen)) {
    app.toolbarWasNativeFullscreen = Boolean(app.isNativeFullscreen);
    app.refreshReceiverToolbarPreference?.();
  }
  app?.syncNativeCastTitlebar?.();
  syncHiddenFullscreenExits(app);
  const btn = $('tbFullscreenBtn');
  const docFs = typeof document !== 'undefined' ? Boolean(document.fullscreenElement) : false;
  const isFs = Boolean((app && app.isNativeFullscreen) || docFs);
  $('stageView')?.classList?.toggle?.('stage-fullscreen', isFs);
  if (!btn) return;
  const enterIcon = btn.querySelector('.tb-icon-fs-enter');
  const exitIcon = btn.querySelector('.tb-icon-fs-exit');
  const exitLabel = btn.querySelector('.tb-inline-label');
  enterIcon?.toggleAttribute('hidden', isFs);
  exitIcon?.toggleAttribute('hidden', !isFs);
  if (exitLabel) exitLabel.hidden = !isFs;
  btn.classList.toggle('active', isFs);
  btn.title = isFs ? t('stage.fsExitTitle') : t('stage.fsEnterTitle');
  btn.setAttribute('aria-label', isFs ? t('stage.fsExitTitle') : t('stage.fsEnterTitle'));
}

export function syncRemoteFullscreenUi(app) {
  syncHiddenFullscreenExits(app);
  const btn = $('tbExitAppFsBtn');
  if (!btn) return;
  const active = Boolean(app.remoteFullscreenTitle) && app.sessionRole !== SESSION_ROLE_STANDALONE_APP;
  btn.hidden = !active;
  if (active) {
    btn.title = t('stage.exitAppFsTitleWithApp', { title: app.remoteFullscreenTitle });
  }
}

export function bumpToolbarVisibility(app) {
  if (app.hasNativeCastTitlebar || app.collapsedDragActive || app.castPreviewActive || isReceiverToolbarHidden(app)) return;
  const tb = $('stageToolbar');
  if (!tb) return;
  tb.classList.remove('dimmed');
  app.repositionToolbar?.();
  clearTimeout(app.toolbarFadeTimer);
  const holdMs = app?.isStageFullscreen?.() ? 3500 : 2600;
  app.toolbarFadeTimer = setTimeout(() => {
    const qualityHidden = $('qualityPopover')?.hidden !== false;
    const appsHidden = $('appsPopover')?.hidden !== false;
    const hovered = typeof tb.matches === 'function' && tb.matches(':hover');
    const moreOpen = $('castMoreDialog')?.open === true;
    if (qualityHidden && appsHidden && !moreOpen && !hovered && !tb.matches(':focus-within') && !app.toolbarDragging) {
      tb.classList.add('dimmed');
      if (app.desktop?.enabled) app.repositionToolbar?.();
    }
  }, holdMs);
}

export async function toggleFullscreen(app = null, { exitOnly = false } = {}) {
  if (app?.desktop?.enabled && !(exitOnly && document.fullscreenElement)) {
    let current = Boolean(app.isNativeFullscreen);
    if (typeof app.desktop.getCurrentWindowFullscreen === 'function') {
      try {
        current = Boolean(await app.desktop.getCurrentWindowFullscreen());
      } catch {
        // Keep cached state if query fails
      }
    }
    if (exitOnly && !current) return;
    const next = exitOnly ? false : !current;
    try {
      if (next) await app.syncNativeCastTitlebar?.({ suspend: true });
      const actual = await app.desktop.setCurrentWindowFullscreen(next);
      app.isNativeFullscreen = Boolean(actual);
      syncFullscreenUi(app);
      bumpToolbarVisibility(app);
      if (app.isNativeFullscreen) {
        app.showToast?.(t('stage.fsEnteredToast'));
      }
      if (app.authenticated && app.sessionRole !== SESSION_ROLE_STANDALONE_APP) {
        clearTimeout(app.resizeDebounceTimer);
        app.resizeDebounceTimer = setTimeout(() => app.applyLiveResizeConfig({ silent: true }), 260);
      }
      if (!app.input?.isInputBlocked?.()) {
        app.input?.focusIme?.();
      }
      return;
    } catch {
      // Fall through to DOM Fullscreen API if window toggle fails.
    }
  }
  if (typeof document === 'undefined') return;
  if (document.fullscreenElement) {
    await document.exitFullscreen().catch(() => {});
    if (!app?.input?.isInputBlocked?.()) {
      app?.input?.focusIme?.();
    }
  } else if (!exitOnly) {
    await $('stageView')?.requestFullscreen?.().then(() => {
      app?.showToast?.(t('stage.fsEnteredToast'));
      if (app) bumpToolbarVisibility(app);
    }).catch(() => {});
    if (app?.desktop?.enabled && !document.fullscreenElement) app.syncNativeCastTitlebar?.();
    if (!app?.input?.isInputBlocked?.()) {
      app?.input?.focusIme?.();
    }
  }
}

export function renderRecentDevices(app) {
  const wrap = $('recentDevicesWrap');
  const container = $('recentDevicesList');
  if (app.desktop.enabled) {
    const list = app.desktop.trustedDevices;
    if (!list.length) {
      wrap.hidden = true;
      return;
    }
    wrap.hidden = false;
    container.innerHTML = '';
    for (const dev of list) {
      const group = document.createElement('div');
      group.className = 'recent-chip-group';

      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'recent-chip';
      const shortFp = formatShortFingerprint(dev.certFingerprint);
      btn.title = shortFp ? t('cast.recentFpTitle', { fp: shortFp }) : '';
      btn.textContent = `${dev.displayName || dev.host} (${dev.host}:${dev.port})`;
      btn.addEventListener('click', () => {
        app.explicitCertPin = '';
        app.selectTransportMode('wifi');
        $('castHostInput').value = dev.host;
        $('castPortInput').value = String(dev.port ?? DEFAULT_CAST_PORT);
        app.startCastConnection();
      });

      const appBtn = document.createElement('button');
      appBtn.type = 'button';
      appBtn.className = 'recent-revoke-btn';
      appBtn.title = t('cast.recentStandaloneTitle');
      appBtn.textContent = t('cast.recentStandaloneBtn');
      appBtn.addEventListener('click', () => {
        app.standalone.openLobbyAppPicker({
          transport: 'wifi',
          host: dev.host,
          port: dev.port ?? DEFAULT_CAST_PORT,
          deviceKey: `${dev.host}:${dev.port ?? DEFAULT_CAST_PORT}`,
          deviceName: dev.displayName || dev.host,
          certFingerprint: dev.certFingerprint || '',
        });
      });

      const revokeBtn = document.createElement('button');
      revokeBtn.type = 'button';
      revokeBtn.className = 'recent-revoke-btn';
      revokeBtn.title = t('cast.recentRevokeTitle');
      revokeBtn.textContent = '×';
      revokeBtn.addEventListener('click', async () => {
        await app.desktop.revokeTrustedDevice(dev.id);
        renderRecentDevices(app);
        app.showToast(t('cast.recentRemovedToast', { name: dev.displayName || dev.host }));
      });

      group.append(btn, appBtn, revokeBtn);
      attachDeviceWorkspace(group, dev.displayName || dev.host, `${dev.host}:${dev.port}`, {cast: btn, apps: appBtn}, t('workspace.details'), workspaceRouteKey('wifi', dev.host, dev.port ?? DEFAULT_CAST_PORT), container.id, dev.certFingerprint, true);
      container.appendChild(group);
    }
    return;
  }

  const list = loadSavedDevices();
  if (!list.length) {
    wrap.hidden = true;
    return;
  }
  wrap.hidden = false;
  container.innerHTML = '';
  for (const dev of list) {
    const btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'recent-chip';
    btn.textContent = `${dev.deviceName || dev.host} (${dev.host}:${dev.port})`;
    btn.addEventListener('click', () => {
      app.explicitCertPin = '';
      app.selectTransportMode('wifi');
      $('castHostInput').value = dev.host;
      $('castPortInput').value = String(dev.port ?? DEFAULT_CAST_PORT);
      app.startCastConnection();
    });
    const group = document.createElement('div');
    group.className = 'recent-chip-group';
    group.append(btn);
    attachDeviceWorkspace(group, dev.deviceName || dev.host, `${dev.host}:${dev.port}`, {cast: btn}, t('workspace.details'), workspaceRouteKey('wifi', dev.host, dev.port ?? DEFAULT_CAST_PORT), container.id);
    container.appendChild(group);
  }
}
