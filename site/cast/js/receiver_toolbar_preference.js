import { getActiveLocale, LANG_ZH_CN, onLocaleChange } from './i18n.js';
import { defaultFloatingToolbar, isNativePopout } from './cast_native_titlebar.js';
import { DISPLAY_MODE_DEX, SESSION_ROLE_DESKTOP } from './protocol.js';

const STORAGE_KEY = 'opalcast.receiver.toolbarVisible.v1';
const REVEAL_MS = 8000;
const TEXT_INPUT_TAGS = new Set(['INPUT', 'TEXTAREA', 'SELECT']);
const byId = (id) => document.getElementById(id);

export function isDesktopExitNotice(app, state) {
  return app.authenticated && app.sessionRole === SESSION_ROLE_DESKTOP
    && state.displayMode === DISPLAY_MODE_DEX && state.sessionEndReason === 'dex_user_exit';
}

export function isReceiverToolbarHidden(app) {
  return app.sessionRole === SESSION_ROLE_DESKTOP && app.receiverToolbarVisible === false
    && (!app.ws || app.receiverToolbarOverride !== app.ws);
}

export function syncHiddenFullscreenExits(app) {
  const main = app?.authenticated && app.sessionRole === SESSION_ROLE_DESKTOP;
  const remote = byId('hiddenExitRemoteFsBtn');
  const local = byId('hiddenExitLocalFsBtn');
  if (remote) remote.hidden = !(main && app.remoteDisplayMode === DISPLAY_MODE_DEX && app.remoteFullscreenTitle);
  const allowLocalExit = main || (app?.authenticated && isNativePopout(app));
  if (local) local.hidden = !(allowLocalExit && (app.isNativeFullscreen || document.fullscreenElement));
  app?.syncNativeFullscreenEscape?.();
}

export function syncReceiverToolbar(app) {
  syncHiddenFullscreenExits(app);
  const hidden = isReceiverToolbarHidden(app);
  byId('stageView')?.classList.toggle('receiver-toolbar-hidden', hidden);
  if (hidden) {
    app.cancelToolbarDrag?.();
    for (const id of ['qualityPopover', 'appsPopover']) {
      const panel = byId(id);
      if (panel) panel.hidden = true;
    }
    if (byId('stageToolbar')?.contains(document.activeElement)
        || document.activeElement === byId('stageRevealHandle')) {
      app.input?.focusIme?.();
    }
  }
}

export function clearReceiverToolbarOverride(app) {
  clearTimeout(app.receiverToolbarRevealTimer);
  app.receiverToolbarOverride = undefined;
  syncReceiverToolbar(app);
}

export function revealReceiverToolbar(app) {
  if (!app.authenticated || !app.ws || app.sessionRole !== SESSION_ROLE_DESKTOP
      || app.castPreviewActive || app.hasNativeCastTitlebar) return false;
  app.receiverToolbarOverride = app.ws;
  syncReceiverToolbar(app);
  app.bumpToolbarVisibility();
  clearTimeout(app.receiverToolbarRevealTimer);
  const socket = app.ws;
  app.receiverToolbarRevealTimer = setTimeout(() => {
    if (app.ws !== socket) return;
    const controls = byId('stageToolbar');
    if (controls?.matches(':hover, :focus-within')
        || byId('qualityPopover')?.hidden === false || byId('appsPopover')?.hidden === false) {
      revealReceiverToolbar(app);
      return;
    }
    clearReceiverToolbarOverride(app);
  }, REVEAL_MS);
  return true;
}

function labelWindowsToolbarPreference(check) {
  const row = check?.closest('label');
  const label = row?.querySelector('[data-i18n="cast.toolbarVisibleLabel"]');
  const hint = row?.querySelector('[data-i18n="cast.toolbarVisibleHint"]');
  if (!label || !hint) return;
  delete label.dataset.i18n;
  delete hint.dataset.i18n;

  const update = () => {
    const zh = getActiveLocale() === LANG_ZH_CN;
    label.textContent = zh ? '使用浮动投屏工具栏' : 'Use floating cast toolbar';
    hint.textContent = zh
      ? '开启后使用原来的浮动工具栏。默认使用窗口标题栏；如果系统不支持标题栏控件，默认会保留浮动入口。全屏时仍可从顶边退出。'
      : 'Turn on to use the original floating strip. The default uses the window title bar, with the floating strip as a fallback when Windows cannot provide title-bar controls. You can still exit fullscreen from the top edge.';
  };
  update();
  onLocaleChange(update);
}

export function bindReceiverToolbarPreference(app) {
  try { app.savedReceiverToolbar = localStorage.getItem(STORAGE_KEY); }
  catch { app.savedReceiverToolbar = null; }
  const check = byId('castToolbarVisibleCheck');
  if (app.desktop?.enabled) labelWindowsToolbarPreference(check);
  const refresh = () => {
    app.receiverToolbarVisible = defaultFloatingToolbar(
      app.savedReceiverToolbar, app.hasNativeCastTitlebar, app.desktop?.enabled && app.isNativeFullscreen);
    if (check) check.checked = app.desktop?.enabled
      ? app.savedReceiverToolbar === '1' : app.receiverToolbarVisible;
    clearReceiverToolbarOverride(app);
  };
  app.refreshReceiverToolbarPreference = refresh;
  refresh();
  if (check) {
    check.addEventListener('change', () => {
      app.savedReceiverToolbar = check.checked ? '1' : '0';
      try { localStorage.setItem(STORAGE_KEY, app.savedReceiverToolbar); } catch {}
      refresh();
      app.syncNativeCastTitlebar?.();
    });
  }
  syncReceiverToolbar(app);
  app.revealReceiverToolbar = () => revealReceiverToolbar(app);
  const recover = () => {
    if (app.receiverToolbarVisible === false) revealReceiverToolbar(app);
  };
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible') recover();
  });
  document.addEventListener('fullscreenchange', () => {
    if (!document.fullscreenElement && !app.exitingLocalFullscreenViaChip) recover();
  });
  if (app.desktop?.enabled) window.addEventListener('focus', recover);
  let consumeRelease = false;
  window.addEventListener('keydown', (event) => {
    const typing = TEXT_INPUT_TAGS.has(event.target?.tagName) && event.target?.id !== 'imeBridge';
    if (typing || event.isComposing || event.code !== 'KeyY' || !event.shiftKey || event.altKey
        || !(event.ctrlKey || event.metaKey)) return;
    if (consumeRelease || revealReceiverToolbar(app)) {
      consumeRelease = true;
      event.preventDefault();
      event.stopImmediatePropagation();
    }
  }, true);
  window.addEventListener('keyup', (event) => {
    if (!consumeRelease || event.code !== 'KeyY') return;
    consumeRelease = false;
    event.preventDefault();
    event.stopImmediatePropagation();
  }, true);
  window.addEventListener('blur', () => { consumeRelease = false; });
}
