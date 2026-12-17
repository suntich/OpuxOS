import assert from 'node:assert/strict';
import test from 'node:test';
import { OpalStandaloneController } from '../js/standalone_controller.js';
import { decodeFrame, encodeFrame, TYPE_HELLO, TYPE_AUTH_RESULT, TYPE_LIST_APPS, TYPE_APP_LIST, TYPE_PING } from '../js/protocol.js';
import { t } from '../js/i18n.js';

function picker(ctx, desktop = { enabled: false }) {
  const sockets = [];
  const previous = { document: globalThis.document, WebSocket: globalThis.WebSocket };
  const elements = { lobbyAppsModalOverlay: {}, lobbyAppsStatusText: {} };
  globalThis.document = { getElementById: id => elements[id] };
  globalThis.WebSocket = class {
    static OPEN = 1;
    readyState = 1;
    sent = [];
    constructor(url) { this.url = url; sockets.push(this); }
    send(data) { this.sent.push(decodeFrame(data).type); }
    close() { this.readyState = 3; }
    receive(type, value) {
      const json = new TextEncoder().encode(JSON.stringify(value));
      const payload = type === TYPE_AUTH_RESULT ? Uint8Array.of(1, ...json) : json;
      return this.onmessage({ data: encodeFrame(type, 0, 0n, payload).buffer });
    }
  };
  const ctrl = new OpalStandaloneController({ desktop, clientId: 'test' });
  ctrl.refreshActiveWindows = async () => {};
  ctrl.renderLobbyPickerHistoryStrip = () => {};
  ctrl.renderLobbyAppPickerList = () => {};
  ctx.after(() => {
    ctrl.closeLobbyAppPicker();
    Object.assign(globalThis, previous);
  });
  return { ctrl, sockets, elements };
}

test('closing while USB is forwarding never starts a hidden catalog session', async ctx => {
  let finish;
  const { ctrl, sockets, elements } = picker(ctx, {
    enabled: true,
    bootstrapAndForwardUsb: () => new Promise(resolve => { finish = resolve; }),
  });
  const open = ctrl.openLobbyAppPicker({ transport: 'usb', adbSerial: 'slow' });
  await Promise.resolve();
  ctrl.closeLobbyAppPicker();
  finish({ serial: 'slow', localWsUrl: 'ws://slow' });
  await open;
  assert.equal(sockets.length, 0);
  assert.equal(elements.lobbyAppsModalOverlay.hidden, true);
});

test('a late Windows TLS tunnel cannot replace the new picker or its identity', async ctx => {
  let finish;
  const { ctrl, sockets } = picker(ctx, { enabled: true, getTrustedToken: () => '' });
  ctrl.app.ensureDesktopTlsTunnel = () => new Promise(resolve => { finish = resolve; });
  const old = ctrl.openLobbyAppPicker({ host: 'old' });
  await Promise.resolve();
  ctrl.app.ensureDesktopTlsTunnel = async () => ({ verifiedFingerprint: 'new', localWsUrl: 'ws://new' });
  await ctrl.openLobbyAppPicker({ host: 'new' });
  finish({ verifiedFingerprint: 'old', localWsUrl: 'ws://old' });
  await old;
  assert.deepEqual(sockets.map(ws => ws.url), ['ws://new']);
  assert.equal(ctrl.lobbyCatalogTarget.certFingerprint, 'new');
});

test('Wi-Fi stays subscribed past the idle timeout; EOF and close invalidate only their own session', async ctx => {
  const { ctrl, sockets, elements } = picker(ctx);
  const timers = new Map();
  ctx.mock.method(globalThis, 'setInterval', (fn, ms) => { timers.set(fn, ms); return fn; });
  ctx.mock.method(globalThis, 'clearInterval', fn => timers.delete(fn));
  await ctrl.openLobbyAppPicker({ host: 'phone' });
  const ws = sockets[0];
  ws.onopen();
  assert.equal(timers.size, 0);
  await ws.receive(TYPE_AUTH_RESULT, { ok: true });
  await ws.receive(TYPE_APP_LIST, { apps: [{ pkg: 'first' }] });
  assert.deepEqual(ws.sent, [TYPE_HELLO, TYPE_LIST_APPS]);
  assert.equal(timers.size, 1);
  const [[tick, ms]] = timers;
  assert.ok(ms > 0 && ms < 60_000);
  for (let elapsed = 0; elapsed < 65_000; elapsed += ms) tick();
  assert.ok(ws.sent.slice(2).every(type => type === TYPE_PING));
  assert.ok(ws.sent.length > 3);
  await ws.receive(TYPE_APP_LIST, { apps: [{ pkg: 'updated' }] });
  assert.equal(ctrl.lobbyCatalogApps[0].pkg, 'updated');
  const lateClose = ws.onclose;
  lateClose();
  assert.equal(timers.size, 0);
  assert.deepEqual(ctrl.lobbyCatalogApps, []);
  assert.equal(elements.lobbyAppsStatusText.textContent, t('standalone.modalStatusDisconnected'));
  await ctrl.openLobbyAppPicker({ host: 'phone' });
  await sockets[1].receive(TYPE_AUTH_RESULT, { ok: true });
  lateClose();
  assert.equal(ctrl.lobbyCatalogWs, sockets[1]);
  assert.equal(timers.size, 1);
  ctrl.closeLobbyAppPicker();
  assert.equal(timers.size, 0);
});
