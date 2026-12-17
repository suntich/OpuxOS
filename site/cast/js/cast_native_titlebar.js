import { SESSION_ROLE_DESKTOP, SESSION_ROLE_STANDALONE_APP } from './protocol.js';
import { getProfileBadgeText } from './standalone_pip_window.js';
import { onLocaleChange } from './i18n.js';

const $ = id => document.getElementById(id);

// If DWM cannot extend this window, keep the controls in a fixed band
// below the real caption. Never cover an independent app's video.
const CLIENT_BAND = Object.freeze({ height: 32, captionInset: 0 });

export function isNativePopout(app) {
  return Boolean(app?.desktop?.enabled && app.sessionRole === SESSION_ROLE_STANDALONE_APP);
}

function bindPopoutTitle(app, toolbar) {
  const region = toolbar.querySelector('.tb-left');
  // Device-state packets can refresh stagePeerName. Keep the app (and profile)
  // visible instead of changing the window title to the phone's device name.
  const title = document.createElement('strong');
  title.className = 'cast-popout-name';
  const localize = () => {
    const name = app.standaloneAppLabel || app.standaloneAppPkg;
    const badge = getProfileBadgeText(app.standaloneAppUserId, app.standaloneAppProfileType);
    title.textContent = badge && !name.includes(badge) ? name + ' (' + badge + ')' : name;
    region.title = title.textContent;
  };
  localize();
  onLocaleChange(localize);
  region.append(title);

  // WebView2 can route pointer events directly to its child HWND. For those
  // events delegate to the same native window drag used by edge previews.
  region.addEventListener('pointerdown', event => {
    if (event.button !== 0 || event.isPrimary === false || !app.hasNativeCastTitlebar) return;
    event.preventDefault();
    app.desktop.dragCastPreview().catch(error => app.diagnostics?.log?.('W', 'Caption drag', String(error)));
  });
}

export function castTitlebarMetrics(value) {
  const { height, captionInset } = value ?? {};
  if (!Number.isInteger(height) || height < 16 || height > 64
      || !Number.isInteger(captionInset) || captionInset < 70 || captionInset > 320) return null;
  return { height, captionInset };
}

export function defaultFloatingToolbar(saved, hasTitlebar, nativeFullscreen) {
  if (saved === '0') return false;
  if (saved === '1') return true;
  return !(hasTitlebar || nativeFullscreen);
}

export function bindCastNativeTitlebar(app) {
  if (!app.desktop?.enabled || typeof app.desktop.invoke !== 'function') return;
  const stage = $('stageView');
  const toolbar = $('stageToolbar');
  const popout = isNativePopout(app);
  if (popout) {
    stage.classList.add('cast-popout-window');
    bindPopoutTitle(app, toolbar);
  }
  let active = false;
  let metrics = null;
  let generation = 0;
  let queued = Promise.resolve();
  let resizeTimer;
  const frameKey = () => [window.outerWidth, window.outerHeight, window.devicePixelRatio].join(':');
  let lastFrame = frameKey();

  function present(next) {
    const changed = Boolean(next) !== Boolean(metrics);
    metrics = next;
    app.hasNativeCastTitlebar = Boolean(next);
    if (popout) app.popoutExtendedHeight = next?.captionInset ? next.height : 0;
    if (next) {
      stage.style.setProperty('--cast-caption-height', next.height + 'px');
      stage.style.setProperty('--cast-caption-inset', next.captionInset + 'px');
      clearTimeout(app.toolbarFadeTimer);
      toolbar.classList.remove('dimmed');
      toolbar.inert = false;
    }
    stage.classList.toggle('cast-native-caption', Boolean(next));
    if (changed) app.refreshReceiverToolbarPreference?.();
    if (!next) app.repositionToolbar?.();
  }

  async function update(version, shouldEnable) {
    if (version !== generation || (!shouldEnable && !active)) return;
    const fallback = shouldEnable && popout ? CLIENT_BAND : null;
    try {
      const result = await app.desktop.invoke('set_cast_titlebar', { enabled: shouldEnable });
      const next = shouldEnable ? castTitlebarMetrics(result) : null;
      active = shouldEnable && result !== null;
      if (version === generation) present(next ?? fallback);
    } catch (error) {
      app.diagnostics?.log?.('W', 'Toolbar', 'Windows caption unavailable: ' + String(error));
      if (version === generation) present(fallback);
    }
  }

  const sync = ({ suspend = false } = {}) => {
    const shouldEnable = !suspend && app.authenticated && !stage.hidden && !app.castPreviewActive
      && !app.isNativeFullscreen && !document.fullscreenElement
      && (popout || (app.sessionRole === SESSION_ROLE_DESKTOP && app.savedReceiverToolbar !== '1'));
    const version = ++generation;
    if (!shouldEnable) present(null);
    else if (popout && !metrics) present(CLIENT_BAND);
    queued = queued.then(() => update(version, shouldEnable));
    return queued;
  };

  app.syncNativeCastTitlebar = sync;
  new MutationObserver(() => sync()).observe(stage, { attributes: true, attributeFilter: ['hidden'] });
  window.addEventListener('resize', () => {
    // Reframing the non-client area may dispatch another WebView resize
    // even on failure. Do not retry DWM endlessly for that same outer frame.
    if (popout && lastFrame === frameKey()) return;
    lastFrame = frameKey();
    clearTimeout(resizeTimer);
    resizeTimer = setTimeout(sync, 120);
  });
  sync();
}
