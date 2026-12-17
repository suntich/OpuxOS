/**
 * Stage toolbar, popovers, remote mic/camera/blackout/audio/fullscreen controls,
 * keyboard shortcuts, and recent devices bar for OpalDesk Web Cast.
 */

import { bindCastFullscreenEscape } from './cast_fullscreen_escape.js';
import { bindCastNativeTitlebar } from './cast_native_titlebar.js';
import { bindCompactCastToolbar } from './cast_compact_toolbar.js';
import { bindWorkspaceQuick } from './workspace_quick.js';
import { captureCanvasScreenshot } from './media_capture.js';
import {
  encodeSystemAction,
  SESSION_ROLE_STANDALONE_APP,
  SYS_BACK,
  SYS_HOME,
  SYS_HOME_EXIT_FULLSCREEN_ONLY,
  SYS_SET_AUDIO_ENABLED,
  TYPE_LIST_APPS,
  TYPE_SYSTEM_ACTION,
} from './protocol.js';
import { REVEAL_HANDLE_HOVER_DELAY_MS } from './cast_storage.js';
import { t } from './i18n.js';
import { moveToolbar, toolbarOffset, toolbarPopover } from './toolbar_position.js';
import { bindReceiverToolbarPreference } from './receiver_toolbar_preference.js';
import { bindDesktopToolbar } from './desktop_toolbar.js';
import { bindDesktopPreview } from './desktop_preview.js';
import {
  toggleBlackout,
  toggleRemoteMic,
  toggleRemoteCamera,
  syncKeyboardUi,
  syncFullscreenUi,
  syncRemoteFullscreenUi,
  bumpToolbarVisibility,
  toggleFullscreen,
} from './cast_toolbar_actions.js';

const $ = (id) => document.getElementById(id);

function bindMovableToolbar(app) {
  const bar = $('stageToolbar');
  const grip = $('tbDragGrip');
  const handle = $('stageRevealHandle');
  if (!bar || !grip || !handle) return;
  let x = .5, y = 0, active = null, moved = false;
  const apply = () => {
    if (!moved || !bar.offsetWidth || !bar.offsetHeight) return;
    const vw = window.innerWidth, vh = window.innerHeight;
    for (const element of [bar, handle]) {
      element.classList.add('toolbar-moved');
      element.style.left = toolbarOffset(x, vw, element.offsetWidth) + 'px';
      element.style.top = toolbarOffset(y, vh, element.offsetHeight) + 'px';
    }
    const rect = bar.getBoundingClientRect();
    for (const id of ['qualityPopover', 'appsPopover']) {
      const pop = $(id);
      if (!pop || pop.hidden) continue;
      const pos = toolbarPopover(rect, pop.offsetWidth, pop.offsetHeight, vw, vh);
      pop.classList.add('toolbar-moved');
      pop.style.left = pos.x + 'px';
      pop.style.top = pos.y + 'px';
    }
  };
  app.repositionToolbar = apply;
  grip.addEventListener('pointerdown', e => {
    if (active || e.button !== 0) return;
    e.preventDefault(); e.stopPropagation();
    active = { id: e.pointerId, x: e.clientX, y: e.clientY };
    app.toolbarDragging = true;
    try { grip.setPointerCapture(e.pointerId); } catch {}
    bumpToolbarVisibility(app);
  });
  grip.addEventListener('pointermove', e => {
    if (active?.id !== e.pointerId) return;
    e.preventDefault(); e.stopPropagation();
    x = moveToolbar(x, e.clientX - active.x, window.innerWidth, bar.offsetWidth);
    y = moveToolbar(y, e.clientY - active.y, window.innerHeight, bar.offsetHeight);
    active.x = e.clientX; active.y = e.clientY;
    moved = true;
    apply();
  });
  const finish = e => {
    if (active?.id !== e.pointerId) return;
    active = null;
    app.toolbarDragging = false;
    bumpToolbarVisibility(app);
  };
  for (const type of ['pointerup', 'pointercancel', 'lostpointercapture']) grip.addEventListener(type, finish);
  window.addEventListener('resize', apply);
  if (typeof ResizeObserver !== 'undefined') {
    const observer = new ResizeObserver(apply);
    observer.observe(bar);
  }
}

export function bindStageAndGlobalEvents(app) {
  bindReceiverToolbarPreference(app);
  if (app.desktop?.enabled && $('tbDragGrip')) {
    bindDesktopToolbar(app, () => bumpToolbarVisibility(app));
    bindDesktopPreview(app);
  } else {
    bindMovableToolbar(app);
    bindWebRevealHandle(app);
  }
  $('cancelConnectBtn').addEventListener('click', () => {
    if (app.sessionRole === SESSION_ROLE_STANDALONE_APP && app.desktop.enabled) {
      app.disconnectCast('');
      app.desktop.closeCurrentWindow().catch(() => {});
      return;
    }
    app.disconnectCast(t('cast.cancelledToast'));
  });
  $('tbDisconnectBtn').addEventListener('click', () => {
    if (app.sessionRole === SESSION_ROLE_STANDALONE_APP && app.desktop.enabled) {
      app.disconnectCast('');
      app.desktop.closeCurrentWindow().catch(() => {});
      return;
    }
    app.disconnectCast(t('cast.disconnectedToast'));
  });
  $('tbBackBtn').addEventListener('click', () => {
    app.sendOpalFrame(TYPE_SYSTEM_ACTION, 0, encodeSystemAction(SYS_BACK));
    app.input.focusIme();
  });
  $('tbHomeBtn').addEventListener('click', () => {
    app.sendOpalFrame(TYPE_SYSTEM_ACTION, 0, encodeSystemAction(SYS_HOME));
    if (app.input.virtualKeyboardDevice) {
      app.input.dismissSoftKeyboard();
    } else {
      app.input.focusIme();
    }
  });
  const exitRemoteFullscreen = () => {
    app.remoteFullscreenTitle = '';
    syncRemoteFullscreenUi(app);
    app.sendOpalFrame(TYPE_SYSTEM_ACTION, 0, encodeSystemAction(SYS_HOME, SYS_HOME_EXIT_FULLSCREEN_ONLY));
    bumpToolbarVisibility(app);
    app.input.focusIme();
  };
  $('tbExitAppFsBtn')?.addEventListener('click', exitRemoteFullscreen);
  const remoteExit = $('hiddenExitRemoteFsBtn');
  const localExit = $('hiddenExitLocalFsBtn');
  for (const button of [remoteExit, localExit]) {
    button?.addEventListener('mousedown', (event) => event.preventDefault());
  }
  remoteExit?.addEventListener('click', () => {
    if (!remoteExit.hidden) exitRemoteFullscreen();
  });
  localExit?.addEventListener('click', async () => {
    if (localExit.hidden || app.exitingLocalFullscreenViaChip) return;
    app.exitingLocalFullscreenViaChip = true;
    try {
      await toggleFullscreen(app, { exitOnly: true });
    } finally {
      // fullscreenchange may land immediately after exitFullscreen resolves.
      setTimeout(() => { app.exitingLocalFullscreenViaChip = false; }, 250);
    }
  });
  $('tbBlackoutBtn')?.addEventListener('click', () => {
    toggleBlackout(app);
    bumpToolbarVisibility(app);
    app.input.focusIme();
  });
  $('tbFilesBtn')?.addEventListener('click', () => {
    $('qualityPopover').hidden = true;
    $('appsPopover').hidden = true;
    app.fileBrowser.open('files');
  });
  $('tbDialerBtn')?.addEventListener('click', () => {
    $('qualityPopover').hidden = true;
    $('appsPopover').hidden = true;
    app.companion.openDialerModal();
  });
  $('tbScreenshotBtn')?.addEventListener('click', async () => {
    try {
      const label = app.sessionRole === SESSION_ROLE_STANDALONE_APP && app.standaloneAppLabel
        ? app.standaloneAppLabel
        : 'OpalDesk';
      const res = await captureCanvasScreenshot($('castCanvas'), { desktop: app.desktop, label });
      const clipSuffix = res.copiedToClipboard ? t('cast.screenshotClipboardSuffix') : '';
      if (res.savedPath && app.desktop.enabled) {
        app.showToast(t('cast.screenshotSavedDesktop', { suffix: clipSuffix }), {
          actionText: t('cast.openLocationAction'),
          actionFn: () => void app.desktop.revealInExplorer(res.savedPath),
        });
      } else {
        app.showToast(t('cast.screenshotSavedFile', { name: res.fileName, suffix: clipSuffix }));
      }
    } catch (err) {
      app.showToast(err?.message || t('cast.screenshotFailed'));
    }
    bumpToolbarVisibility(app);
    app.input.focusIme();
  });
  $('tbRecordBtn')?.addEventListener('click', () => {
    app.recorder.toggle();
    bumpToolbarVisibility(app);
    app.input.focusIme();
  });
  $('tbInputModeBtn').addEventListener('click', () => {
    const nextTouch = !app.input.primaryLeftAsTouch;
    app.input.setPrimaryLeftAsTouch(nextTouch);
    const btn = $('tbInputModeBtn');
    btn.textContent = nextTouch ? t('stage.touchBtn') : t('stage.mouseBtn');
    btn.classList.toggle('active', nextTouch);
    app.showToast(nextTouch ? t('cast.touchModeToast') : t('cast.mouseModeToast'));
    app.input.focusIme();
  });
  $('tbKeyboardBtn').addEventListener('click', () => {
    const open = app.input.toggleSoftKeyboard();
    syncKeyboardUi(open);
    bumpToolbarVisibility(app);
  });
  $('tbMicBtn').addEventListener('click', async () => {
    await toggleRemoteMic(app);
    bumpToolbarVisibility(app);
    app.input.focusIme();
  });
  $('tbCameraBtn').addEventListener('click', async () => {
    await toggleRemoteCamera(app);
    bumpToolbarVisibility(app);
    app.input.focusIme();
  });
  $('tbAudioBtn').addEventListener('click', async () => {
    const wasSuspended = Boolean(app.audio.audioCtx && app.audio.audioCtx.state === 'suspended');
    await app.audio.resumeFromGesture();
    if (wasSuspended && !app.audio.muted) {
      app.input.focusIme();
      return;
    }
    const nextMuted = !app.audio.muted;
    app.audio.setMuted(nextMuted);
    app.sendOpalFrame(TYPE_SYSTEM_ACTION, 0, encodeSystemAction(SYS_SET_AUDIO_ENABLED, nextMuted ? 0 : 1));
    app.input.focusIme();
  });
  $('tbFullscreenBtn').addEventListener('click', () => {
    void toggleFullscreen(app);
  });
  document.addEventListener('fullscreenchange', () => {
    syncFullscreenUi(app);
    bumpToolbarVisibility(app);
    if (app.authenticated && app.sessionRole !== SESSION_ROLE_STANDALONE_APP) {
      clearTimeout(app.resizeDebounceTimer);
      app.resizeDebounceTimer = setTimeout(() => app.applyLiveResizeConfig({ silent: true }), 260);
    }
  });

  // Quality popover
  $('tbQualityBtn').addEventListener('click', () => {
    $('appsPopover').hidden = true;
    $('qualityPopover').hidden = !$('qualityPopover').hidden;
    bumpToolbarVisibility(app);
    if ($('qualityPopover').hidden) app.input.focusIme();
  });
  $('closeQualityPopBtn').addEventListener('click', () => {
    $('qualityPopover').hidden = true;
    bumpToolbarVisibility(app);
    app.input.focusIme();
  });
  $('qualityPopover').querySelectorAll('[data-preset]').forEach((btn) => {
    btn.addEventListener('click', () => {
      app.resizeMode = btn.dataset.preset;
      app.syncResizePresetUi();
      app.persistCastPrefs({ resizeMode: app.resizeMode });
    });
  });
  $('applyQualityBtn').addEventListener('click', () => {
    app.applyLiveResizeConfig();
    $('qualityPopover').hidden = true;
    bumpToolbarVisibility(app);
    app.input.focusIme();
  });
  $('hideLocalCursorCheck')?.addEventListener('change', (e) => {
    app.hideLocalCursor = Boolean(e.target.checked);
    app.syncLocalCursorUi();
    app.persistCastPrefs({ hideLocalCursor: app.hideLocalCursor });
    app.showToast(app.hideLocalCursor ? t('cast.hideCursorOnToast') : t('cast.hideCursorOffToast'));
  });

  // App launcher popover
  $('tbAppsBtn').addEventListener('click', () => {
    $('qualityPopover').hidden = true;
    const opening = $('appsPopover').hidden;
    $('appsPopover').hidden = !opening;
    bumpToolbarVisibility(app);
    if (opening) {
      app.sendOpalFrame(TYPE_LIST_APPS);
      if (!app.input.virtualKeyboardDevice) {
        $('appSearchInput').focus();
      }
    } else {
      app.input.focusIme();
    }
  });
  $('closeAppsPopBtn').addEventListener('click', () => {
    $('appsPopover').hidden = true;
    bumpToolbarVisibility(app);
    app.input.focusIme();
  });
  $('appSearchInput').addEventListener('input', () => app.renderAppList());

  // Dismiss open stage popovers cleanly on canvas tap/click without forwarding the tap to Android
  let dismissingTouchSequence = false;
  const dismissOpenStagePopovers = (e) => {
    const qPop = $('qualityPopover');
    const aPop = $('appsPopover');
    const qOpen = Boolean(qPop && !qPop.hidden);
    const aOpen = Boolean(aPop && !aPop.hidden);
    if (e.type.startsWith('touch')) {
      if (qOpen || aOpen) {
        if (qPop) qPop.hidden = true;
        if (aPop) aPop.hidden = true;
        dismissingTouchSequence = true;
        e.preventDefault();
        e.stopPropagation();
        bumpToolbarVisibility(app);
        app.input.focusIme();
        return;
      }
      if (dismissingTouchSequence) {
        e.preventDefault();
        e.stopPropagation();
        if ((e.type === 'touchend' || e.type === 'touchcancel') && (!e.touches || e.touches.length === 0)) {
          dismissingTouchSequence = false;
        }
      }
      return;
    }
    if (!qOpen && !aOpen) return;
    if (qPop) qPop.hidden = true;
    if (aPop) aPop.hidden = true;
    if (e.pointerType === 'touch') {
      dismissingTouchSequence = true;
    }
    e.preventDefault();
    e.stopPropagation();
    bumpToolbarVisibility(app);
    app.input.focusIme();
  };
  $('canvasWrap').addEventListener('pointerdown', dismissOpenStagePopovers, { capture: true });
  $('canvasWrap').addEventListener('touchstart', dismissOpenStagePopovers, { capture: true, passive: false });
  $('canvasWrap').addEventListener('touchmove', dismissOpenStagePopovers, { capture: true, passive: false });
  $('canvasWrap').addEventListener('touchend', dismissOpenStagePopovers, { capture: true, passive: false });
  $('canvasWrap').addEventListener('touchcancel', dismissOpenStagePopovers, { capture: true, passive: false });

  // Toast action button
  $('toastActionBtn').addEventListener('click', () => {
    if (app.toastActionFn) app.toastActionFn();
    $('toastIsland').hidden = true;
  });

  bindToolbarInteractions(app);
}

// Keep the browser receiver's hover and pull-down gestures unchanged.
function bindWebRevealHandle(app) {
  let revealTouchSession = null;
  $('stageRevealHandle').addEventListener('pointerenter', (e) => {
    if (e.pointerType === 'touch' || e.pointerType === 'pen') return;
    clearTimeout(app.revealHoverTimer);
    app.revealHoverTimer = setTimeout(() => bumpToolbarVisibility(app), REVEAL_HANDLE_HOVER_DELAY_MS);
  });
  $('stageRevealHandle').addEventListener('pointerleave', () => {
    clearTimeout(app.revealHoverTimer);
    app.revealHoverTimer = null;
  });
  $('stageRevealHandle').addEventListener('pointerdown', (e) => {
    if (e.pointerType !== 'touch' && e.pointerType !== 'pen') return;
    clearTimeout(app.revealHoverTimer);
    app.revealHoverTimer = null;
    revealTouchSession = { id: e.pointerId, startY: e.clientY || 0, revealed: false };
    try { $('stageRevealHandle').setPointerCapture?.(e.pointerId); } catch {}
  });
  $('stageRevealHandle').addEventListener('pointermove', (e) => {
    if (!revealTouchSession || revealTouchSession.id !== e.pointerId || revealTouchSession.revealed) return;
    if ((e.clientY || 0) - revealTouchSession.startY >= 10) {
      revealTouchSession.revealed = true;
      app.toolbarTouchGuardUntil = Date.now() + 260;
      bumpToolbarVisibility(app);
    }
  });
  const finishRevealTouch = (e) => {
    if (!revealTouchSession || revealTouchSession.id !== e.pointerId) return;
    const wasRevealed = revealTouchSession.revealed;
    revealTouchSession = null;
    if (!wasRevealed && e.type === 'pointerup') {
      app.toolbarTouchGuardUntil = Date.now() + 260;
      bumpToolbarVisibility(app);
    }
  };
  $('stageRevealHandle').addEventListener('pointerup', finishRevealTouch);
  $('stageRevealHandle').addEventListener('pointercancel', finishRevealTouch);
  $('stageRevealHandle').addEventListener('click', () => {
    clearTimeout(app.revealHoverTimer);
    app.revealHoverTimer = null;
    if (Date.now() < (app.toolbarTouchGuardUntil || 0)) return;
    bumpToolbarVisibility(app);
  });
}

function bindToolbarInteractions(app) {
  $('stageToolbar').addEventListener('click', (e) => {
    if (Date.now() < (app.toolbarTouchGuardUntil || 0)) {
      e.preventDefault();
      e.stopPropagation();
    }
  }, { capture: true });
  $('stageToolbar').addEventListener('pointerdown', () => bumpToolbarVisibility(app));
  $('stageToolbar').addEventListener('pointerleave', () => {
    if (!app.desktop?.enabled || !$('stageToolbar').classList.contains('dimmed')) bumpToolbarVisibility(app);
  });

  // Drag-drop visual cue
  let dragDepth = 0;
  $('canvasWrap').addEventListener('dragenter', (e) => {
    if (!app.authenticated) return;
    e.preventDefault();
    dragDepth++;
    $('dropOverlay').hidden = false;
  });
  $('canvasWrap').addEventListener('dragleave', () => {
    dragDepth = Math.max(0, dragDepth - 1);
    if (dragDepth === 0) $('dropOverlay').hidden = true;
  });
  $('canvasWrap').addEventListener('drop', () => {
    dragDepth = 0;
    $('dropOverlay').hidden = true;
  });

  // Backdrop-click dismiss for secondary modals
  $('lobbyAppsModalOverlay')?.addEventListener('click', (e) => {
    if (e.target === $('lobbyAppsModalOverlay')) $('closeLobbyAppsModalBtn')?.click();
  });
  $('feedbackModalOverlay')?.addEventListener('click', (e) => {
    if (e.target === $('feedbackModalOverlay')) $('fbCancelBtn')?.click();
  });
  $('fileManagerOverlay')?.addEventListener('click', (e) => {
    if (e.target === $('fileManagerOverlay')) $('closeFileManagerBtn')?.click();
  });
  $('fmPreviewOverlay')?.addEventListener('click', (e) => {
    if (e.target === $('fmPreviewOverlay')) $('fmPreviewCloseBtn')?.click();
  });

  bindWorkspaceQuick(app);
  bindCompactCastToolbar(app);
  bindCastNativeTitlebar(app);
  bindCastFullscreenEscape(app);
  bindGlobalShortcuts(app);
}

function consumeShortcutEvent(e) {
  e.preventDefault();
  e.stopImmediatePropagation?.();
}

function bindGlobalShortcuts(app) {
  window.addEventListener('keydown', (e) => {
    if (app.castPreviewActive || $('workspaceQuickDialog')?.open || $('castMoreDialog')?.open) return;
    if ($('fmTransferDialog')?.open || $('companionClipboardDialog')?.open || $('deviceDashboardDialog')?.open) return;
    const targetTag = (e.target && e.target.tagName) ? e.target.tagName.toUpperCase() : '';
    const isImeBridge = e.target?.id === 'imeBridge';
    const isTyping = !isImeBridge && (targetTag === 'INPUT' || targetTag === 'TEXTAREA' || targetTag === 'SELECT');

    if (app.authenticated && !isTyping && e.key === 'F11' && !e.ctrlKey && !e.metaKey && !e.altKey && !e.shiftKey) {
      consumeShortcutEvent(e);
      void toggleFullscreen(app);
      return;
    }

    if (e.key === 'Escape') {
      const dismissOrder = [
        ['fmPreviewOverlay', 'fmPreviewCloseBtn'],
        ['fileManagerOverlay', 'closeFileManagerBtn'],
        ['dialerModalOverlay', 'closeDialerModalBtn'],
        ['lobbyAppsModalOverlay', 'closeLobbyAppsModalBtn'],
        ['reloadStandaloneModalOverlay', 'reloadCancelBtn'],
        ['tofuModalOverlay', 'tofuRejectBtn'],
        ['feedbackModalOverlay', 'fbCancelBtn'],
      ];
      for (const [overlayId, closeBtnId] of dismissOrder) {
        if ($(overlayId) && !$(overlayId).hidden) {
          consumeShortcutEvent(e);
          $(closeBtnId)?.click();
          return;
        }
      }
      if ($('qualityPopover') && !$('qualityPopover').hidden) {
        consumeShortcutEvent(e);
        $('qualityPopover').hidden = true;
        app.input.focusIme();
        return;
      }
      if ($('appsPopover') && !$('appsPopover').hidden) {
        consumeShortcutEvent(e);
        $('appsPopover').hidden = true;
        app.input.focusIme();
        return;
      }
      if (!isTyping && app.desktop?.enabled && app.isNativeFullscreen && app.receiverToolbarVisible === false) {
        const remote = $('hiddenExitRemoteFsBtn');
        const local = $('hiddenExitLocalFsBtn');
        const exit = remote && !remote.hidden ? remote : local;
        if (exit && !exit.hidden) {
          consumeShortcutEvent(e);
          exit.click();
          return;
        }
      }
    }

    if (!app.authenticated && !isTyping && (e.ctrlKey || e.metaKey) && !e.altKey && !e.shiftKey) {
      if (e.key === '1') { consumeShortcutEvent(e); app.selectLobbyTab('cast'); return; }
      if (e.key === '2') { consumeShortcutEvent(e); app.selectLobbyTab('activate'); return; }
      if (e.key === '3') { consumeShortcutEvent(e); app.selectLobbyTab('logs'); return; }
      if (e.key === '4') { consumeShortcutEvent(e); app.selectLobbyTab('settings'); return; }
    }

    if (!isTyping && (e.ctrlKey || e.metaKey) && e.shiftKey && !e.altKey && e.code === 'KeyF') {
      if (app.companion?.hasControlChannel?.()) {
        consumeShortcutEvent(e);
        app.fileBrowser.open('files');
        return;
      }
    }

    if (app.authenticated && !isTyping && (e.ctrlKey || e.metaKey) && e.shiftKey && !e.altKey) {
      if (e.code === 'KeyS') { consumeShortcutEvent(e); $('tbScreenshotBtn')?.click(); return; }
      if (e.code === 'KeyV') { consumeShortcutEvent(e); $('tbRecordBtn')?.click(); return; }
    }

    // Use Ctrl+Alt+* (or Cmd+Alt+* on macOS) instead of Alt+Shift+* to avoid colliding with Windows IME switch.
    const isAltGraph = typeof e.getModifierState === 'function' && e.getModifierState('AltGraph');
    if (!app.authenticated || isTyping || isAltGraph || e.shiftKey || !e.altKey || !(e.ctrlKey || e.metaKey)) return;
    if (e.code === 'KeyT' && app.desktop.enabled) {
      consumeShortcutEvent(e);
      app.standalone.toggleCurrentWindowAlwaysOnTop();
    } else if (e.code === 'KeyB' && app.sessionRole !== SESSION_ROLE_STANDALONE_APP) {
      consumeShortcutEvent(e);
      toggleBlackout(app);
    } else if (e.code === 'KeyM') {
      consumeShortcutEvent(e);
      $('tbAudioBtn')?.click();
    } else if (e.code === 'KeyH' && app.sessionRole !== SESSION_ROLE_STANDALONE_APP) {
      consumeShortcutEvent(e);
      app.sendOpalFrame(TYPE_SYSTEM_ACTION, 0, encodeSystemAction(SYS_HOME));
    }
  });
}

export * from './cast_toolbar_actions.js';
