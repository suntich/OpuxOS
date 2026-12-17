import { isNativePopout } from './cast_native_titlebar.js';
import { getActiveLocale, LANG_ZH_CN, onLocaleChange } from './i18n.js';
import { SESSION_ROLE_DESKTOP } from './protocol.js';

const REVEAL_MS = 3200;
const $ = id => document.getElementById(id);

export function shouldMountFullscreenEscape({ main, hasExit, nativeFullscreen, nativeCaption, toolbarHidden, toolbarDimmed }) {
  return Boolean(main && hasExit && (nativeFullscreen || nativeCaption || toolbarHidden || toolbarDimmed));
}

export function bindCastFullscreenEscape(app) {
  if (!app.desktop?.enabled) return;
  const stage = $('stageView');
  const toolbar = $('stageToolbar');
  const remote = $('hiddenExitRemoteFsBtn');
  const local = $('hiddenExitLocalFsBtn');
  const panel = remote?.parentElement;
  if (!stage || !toolbar || !local || !panel) return;
  const { handle, buttons } = wrapControls(panel, remote, local);
  let timer;
  let lastKey = '';
  let pointerInside = false;

  const show = expanded => {
    buttons.hidden = !expanded;
    handle.setAttribute('aria-expanded', String(expanded));
  };
  const hold = () => {
    clearTimeout(timer);
    if (pointerInside || panel.matches(':focus-within') || panel.hidden) return;
    timer = setTimeout(() => show(false), REVEAL_MS);
  };
  const reveal = () => { if (!panel.hidden) { show(true); hold(); } };

  const refresh = () => {
    const eligible = shouldMountFullscreenEscape({
      main: app.authenticated && (app.sessionRole === SESSION_ROLE_DESKTOP || isNativePopout(app))
        && !stage.hidden && !app.castPreviewActive,
      hasExit: !remote.hidden || !local.hidden,
      nativeFullscreen: app.isNativeFullscreen || Boolean(document.fullscreenElement),
      nativeCaption: app.hasNativeCastTitlebar,
      toolbarHidden: stage.classList.contains('receiver-toolbar-hidden'),
      toolbarDimmed: toolbar.classList.contains('dimmed'),
    });
    const stateKey = eligible ? [local.hidden, remote.hidden, app.remoteFullscreenTitle].join(':') : '';
    panel.hidden = !eligible;
    if (!eligible) {
      clearTimeout(timer);
      pointerInside = false;
      show(false);
    } else if (lastKey !== stateKey) reveal();
    lastKey = stateKey;
  };

  panel.addEventListener('pointerenter', event => {
    if (event.pointerType === 'touch') return;
    pointerInside = true;
    reveal();
  });
  panel.addEventListener('pointerleave', () => { pointerInside = false; hold(); });
  panel.addEventListener('focusin', reveal);
  panel.addEventListener('focusout', () => queueMicrotask(hold));
  panel.addEventListener('keydown', event => event.stopPropagation());
  panel.addEventListener('keyup', event => event.stopPropagation());
  handle.addEventListener('click', () => {
    reveal();
    const exit = remote.hidden ? local : remote;
    if (!exit.hidden) exit.focus({ preventScroll: true });
  });

  const observer = new MutationObserver(refresh);
  for (const target of [stage, toolbar, remote, local]) {
    observer.observe(target, { attributes: true, attributeFilter: ['hidden', 'class'] });
  }
  app.syncNativeFullscreenEscape = refresh;
  refresh();
}

function wrapControls(panel, remote, local) {
  panel.classList.add('native-fullscreen-escape');
  const handle = document.createElement('button');
  handle.type = 'button';
  handle.className = 'native-fullscreen-escape-handle';
  handle.setAttribute('aria-controls', 'nativeFullscreenEscapeActions');
  const label = () => {
    const text = getActiveLocale() === LANG_ZH_CN ? '显示全屏退出选项' : 'Show fullscreen exit options';
    handle.title = text;
    handle.setAttribute('aria-label', text);
  };
  label();
  onLocaleChange(label);
  const buttons = document.createElement('div');
  buttons.id = 'nativeFullscreenEscapeActions';
  buttons.append(remote, local);
  panel.append(handle, buttons);
  return { handle, buttons };
}
