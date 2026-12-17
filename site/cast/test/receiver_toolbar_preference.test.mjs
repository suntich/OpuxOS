import test from 'node:test';
import assert from 'node:assert/strict';
import {
  bindReceiverToolbarPreference, clearReceiverToolbarOverride, isDesktopExitNotice,
  isReceiverToolbarHidden, revealReceiverToolbar, syncHiddenFullscreenExits,
} from '../js/receiver_toolbar_preference.js';
import { toggleFullscreen } from '../js/cast_toolbar_actions.js';
import { handleDownlinkFrame } from '../js/cast_frame_router.js';
import { handleAutoCodecFallback } from '../js/cast_session_transport.js';
import { DISPLAY_MODE_DEX, DISPLAY_MODE_MIRROR, SESSION_ROLE_DESKTOP, TYPE_DEVICE_STATE } from '../js/protocol.js';

test('normal host exit is accepted only on an authenticated DeX desktop connection', () => {
  const app = { authenticated: true, sessionRole: SESSION_ROLE_DESKTOP };
  const state = { displayMode: DISPLAY_MODE_DEX, sessionEndReason: 'dex_user_exit' };
  assert.equal(isDesktopExitNotice(app, state), true);
  assert.equal(isDesktopExitNotice({ ...app, authenticated: false }, state), false);
  assert.equal(isDesktopExitNotice(app, { ...state, displayMode: DISPLAY_MODE_MIRROR }), false);
  assert.equal(isDesktopExitNotice(app, { ...state, sessionEndReason: undefined }), false);
  for (const sessionRole of ['standalone_app', 'companion', 'app_catalog']) {
    assert.equal(isDesktopExitNotice({ ...app, sessionRole }, state), false);
  }
});

test('default is visible, opt-out persists, tab return reveals controls only for the current connection', (t) => {
  const saved = new Map();
  const check = new EventTarget();
  const doc = new EventTarget();
  const win = new EventTarget();
  let hidden = false;
  doc.visibilityState = 'visible';
  doc.getElementById = (id) => {
    if (id === 'castToolbarVisibleCheck') return check;
    if (id === 'stageView') return { classList: { toggle: (_, next) => { hidden = next; } } };
    return null;
  };
  const previous = { document: globalThis.document, window: globalThis.window };
  const storageDescriptor = Object.getOwnPropertyDescriptor(globalThis, 'localStorage');
  Object.assign(globalThis, { document: doc, window: win });
  Object.defineProperty(globalThis, 'localStorage', { configurable: true, value: saved });
  saved.getItem = (key) => saved.get(key);
  saved.setItem = (key, value) => saved.set(key, value);
  const app = { sessionRole: SESSION_ROLE_DESKTOP, authenticated: true, ws: {}, bumpToolbarVisibility() {} };
  t.after(() => {
    clearReceiverToolbarOverride(app);
    Object.assign(globalThis, previous);
    if (storageDescriptor) Object.defineProperty(globalThis, 'localStorage', storageDescriptor);
    else delete globalThis.localStorage;
  });
  bindReceiverToolbarPreference(app);
  assert.equal(check.checked, true);
  check.checked = false;
  check.dispatchEvent(new Event('change'));
  assert.equal(hidden, true);
  doc.dispatchEvent(new Event('visibilitychange'));
  assert.equal(hidden, false);
  app.ws = {};
  assert.equal(isReceiverToolbarHidden(app), true);
  assert.equal([...saved.values()][0], '0');
  app.castPreviewActive = true;
  assert.equal(revealReceiverToolbar(app), false);
  assert.equal(isReceiverToolbarHidden({ ...app, sessionRole: 'standalone_app' }), false);
});

test('a host-ended USB or LAN desktop returns home without error or codec fallback reconnect', async (t) => {
  const documentBefore = globalThis.document;
  const nodes = new Map();
  globalThis.document = {
    getElementById(id) {
      if (!nodes.has(id)) nodes.set(id, { hidden: false });
      return nodes.get(id);
    },
  };
  t.after(() => { globalThis.document = documentBefore; });
  const lastFrame = {
    type: TYPE_DEVICE_STATE,
    payload: new TextEncoder().encode(JSON.stringify({
      displayMode: DISPLAY_MODE_DEX, sessionEndReason: 'dex_user_exit',
    })),
  };
  const sessions = ['usb', 'lan'].map((transportMode) => {
    const history = [];
    const app = {
      transportMode, sessionRole: SESSION_ROLE_DESKTOP,
      connected: true, authenticated: true, pingSentMap: new Map(),
      ws: { readyState: 1, close() { history.push('close'); } },
      desktop: { enabled: transportMode === 'usb' },
      input: { setEnabled() {} },
      audio: { reset() {} }, video: { reset() {} },
      mic: { stop() { history.push('mic-stop'); } },
      camera: { stop() { history.push('camera-stop'); } },
      syncMicUi() {}, syncCameraUi() {}, syncBlackoutUi() {}, syncRemoteFullscreenUi() {},
      setCastError() { assert.fail('This is not a connection error'); },
      showToast() {}, sendOpalFrame() { assert.fail('No redundant disconnect command'); },
      startCastConnection() { history.push('unexpected reconnect'); },
    };
    handleAutoCodecFallback(app, 'h264');
    handleDownlinkFrame(app, lastFrame);
    assert.equal(app.ws, null);
    assert.equal(app.authenticated, false);
    assert.equal(nodes.get('stageView').hidden, true);
    assert.equal(nodes.get('lobbyView').hidden, false);
    return history;
  });
  await new Promise(resolve => setTimeout(resolve, 280));
  sessions.forEach(history => assert.deepEqual(history, ['mic-stop', 'camera-stop', 'close']));
});

test('hidden toolbar exposes independent remote and local fullscreen exits only for main casting', (t) => {
  const saved = globalThis.document;
  const remote = {};
  const local = {};
  globalThis.document = { fullscreenElement: {}, getElementById: (id) => id === 'hiddenExitRemoteFsBtn' ? remote : local };
  t.after(() => { globalThis.document = saved; });
  const app = {
    authenticated: true, sessionRole: SESSION_ROLE_DESKTOP,
    remoteDisplayMode: DISPLAY_MODE_DEX, remoteFullscreenTitle: 'Media',
  };
  syncHiddenFullscreenExits(app);
  assert.equal(remote.hidden, false);
  assert.equal(local.hidden, false);
  document.fullscreenElement = null;
  syncHiddenFullscreenExits(app);
  assert.equal(remote.hidden, false);
  assert.equal(local.hidden, true);
  app.isNativeFullscreen = true;
  app.remoteDisplayMode = DISPLAY_MODE_MIRROR;
  syncHiddenFullscreenExits(app);
  assert.equal(remote.hidden, true);
  assert.equal(local.hidden, false);
  app.sessionRole = 'standalone_app';
  syncHiddenFullscreenExits(app);
  assert.equal(remote.hidden, true);
  assert.equal(local.hidden, true);
});

test('local fullscreen exit never enters fullscreen, even if cached state is stale', async (t) => {
  const saved = globalThis.document;
  const events = [];
  globalThis.document = {
    fullscreenElement: {},
    async exitFullscreen() { this.fullscreenElement = null; events.push('exit DOM'); },
    getElementById() { return null; },
  };
  t.after(() => { globalThis.document = saved; });
  const app = {
    desktop: {
      enabled: true,
      async getCurrentWindowFullscreen() { return app.isNativeFullscreen; },
      async setCurrentWindowFullscreen(next) { events.push(next); return next; },
    },
    isNativeFullscreen: false,
  };
  await toggleFullscreen(app, { exitOnly: true });
  await toggleFullscreen(app, { exitOnly: true });
  app.isNativeFullscreen = true;
  await toggleFullscreen(app, { exitOnly: true });
  assert.deepEqual(events, ['exit DOM', false]);
});
