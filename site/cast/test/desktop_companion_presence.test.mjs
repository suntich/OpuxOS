import test from 'node:test';
import assert from 'node:assert/strict';
import { OpalCompanionController } from '../js/companion_controller.js';
import { OpalDesktopBridge } from '../js/desktop_bridge.js';
import { setLanguagePref, t } from '../js/i18n.js';
import { openCastWebSocket, startHeartbeat } from '../js/cast_session_transport.js';
import { handleDownlinkFrame } from '../js/cast_frame_router.js';
import {
  TYPE_AUTH_RESULT, TYPE_DEVICE_STATE, TYPE_HELLO, TYPE_PING, TYPE_PONG, TYPE_VIDEO_FRAME, TYPE_SYSTEM_ACTION,
  decodeFrame, encodeFrame, encodePingPong,
} from '../js/protocol.js';

const target = (name, host = name + '.local') => ({
  host, port: 19878, deviceName: name, certFingerprint: name.repeat(64), transport: 'wifi',
});
const A = target('a'), B = target('b');
const discover = peer => ({ ...peer, displayName: peer.deviceName, fingerprintPrefix: peer.certFingerprint.slice(0, 16) });
const encode = value => new TextEncoder().encode(JSON.stringify(value));

function fixture(ctx, { native = true } = {}) {
  const globals = { document: globalThis.document, WebSocket: globalThis.WebSocket, window: globalThis.window,
    setTimeout, setInterval, clearInterval, clearTimeout };
  ctx.after(() => Object.assign(globalThis, globals));
  setLanguagePref('zh-CN', { persist: false, notify: false });
  const elements = {
    companionHubCard: {}, companionDeviceSelect: { replaceChildren(...rows) { this.rows = rows; } },
    companionStatusPill: {}, companionFilesBtn: {}, companionClipboardBtn: {},
    stagePeerName: { textContent: 'screen' },
  };
  globalThis.document = { createElement: () => ({}), getElementById: id => elements[id] ?? null };
  globalThis.window = { innerWidth:1280, innerHeight:720, devicePixelRatio:1 };
  let now = Date.now();
  const advance = ms => { now += ms; };
  ctx.mock.method(Date, 'now', () => now);
  const timers = new Set();
  globalThis.setTimeout = globalThis.setInterval = (run, delay) => {
    const timer = { run: () => { advance(delay); return run(); }, delay };
    timers.add(timer);
    return timer;
  };
  globalThis.clearTimeout = globalThis.clearInterval = timer => timers.delete(timer);
  const sockets = [];
  globalThis.WebSocket = class {
    static OPEN = 1;
    constructor(url) { this.url = url; this.readyState = 0; this.sent = []; sockets.push(this); }
    send(frame) { this.sent.push(decodeFrame(frame)); }
    addEventListener(type, handler) { if (type === 'close') this.onClosed = handler; }
    close() { this.readyState = 3; this.onClosed?.(); }
    receive(type, payload) { this.onmessage({ data: encodeFrame(type, 0, 0n, payload).buffer }); }
    authenticate(peer, ok = true) {
      this.readyState = 1;
      this.onopen();
      assert.equal(this.sent[0].type, TYPE_HELLO);
      this.receive(TYPE_AUTH_RESULT, Uint8Array.of(Number(ok), ...encode({ ...peer, ok, permanent: true })));
    }
  };
  const tray = [], routes = [];
  const desktop = new OpalDesktopBridge(native ? { __TAURI_INTERNALS__: { invoke: async (cmd, payload) => {
    if (cmd === 'update_tray_status') tray.push(payload);
    if (cmd === 'list_trusted_devices') return desktop.trustedDevices;
    return true;
  } } } : {});
  desktop.trustedDevices = [A, B].map(peer => ({...peer, permanent:true, authToken:'test-only'}));
  const app = { desktop, authenticated: false, sessionRole: 'desktop', clientId: 'test',
    showToast() {}, ensureDesktopTlsTunnel: async (host, port, path, pin) => {
      routes.push({host, pin});
      return {localWsUrl:'ws://127.0.0.1:10000/ws', verifiedFingerprint:pin};
    } };
  const hub = new OpalCompanionController(app);
  const connect = async peer => {
    await hub.connectTarget(peer, {select:false});
    const entry = hub.pool.ensure(peer);
    entry.ws.authenticate(peer);
    return entry;
  };
  return { app, desktop, hub, timers, elements, tray, sockets, routes, connect, advance };
}

test('Windows tray reports live peer B without redirecting the selected offline peer A', async ctx => {
  const {hub, elements, connect, tray} = fixture(ctx);
  const a = hub.pool.ensure(A);
  const b = await connect(B);
  assert.equal(hub.selectedEntry, a);
  assert.equal(hub.getFileRoute(true), null);
  assert.equal(elements.companionFilesBtn.disabled, true);
  assert.equal(elements.companionClipboardBtn.disabled, true);
  assert.equal(tray.at(-1).connected, true);
  assert.equal(tray.at(-1).deviceName, 'b');
  assert.match(elements.companionStatusPill.textContent, /另有 1 台在线/);
  assert.deepEqual(elements.companionDeviceSelect.rows.map(r => r.textContent), ['a · 离线', 'b · 在线']);
  hub.selectDevice(b.key);
  assert.equal(hub.getFileRoute(true).client, b.fileClient);
  b.ws.readyState = 2; // CLOSING, before the close event reaches the webview.
  hub.renderCompanionHub();
  hub._syncTrayStatus();
  assert.equal(elements.companionDeviceSelect.rows[1].textContent, 'b · 离线');
  assert.equal(tray.at(-1).connected, false);
  assert.equal(elements.companionFilesBtn.disabled, true);
});

test('Windows marks a matching live cast separately, never grants background tools to an offline peer', ctx => {
  const {app, hub, elements, tray} = fixture(ctx);
  hub.pool.ensure(A);
  hub.pool.ensure(B);
  Object.assign(app, {authenticated:true, ws:{readyState:1}, transportMode:'wifi',
    activeVerifiedFingerprint:A.certFingerprint, authenticatedDeviceFingerprint:A.certFingerprint});
  hub.onCastOwnerChanged();
  assert.equal(elements.companionDeviceSelect.rows[0].textContent, 'a · 仅投屏');
  assert.equal(elements.companionDeviceSelect.rows[1].textContent, 'b · 离线');
  assert.match(elements.companionStatusPill.textContent, /投屏联动中/);
  assert.equal(tray.at(-1).deviceName, 'screen');
  assert.equal(elements.companionFilesBtn.disabled, true);
  assert.equal(elements.companionClipboardBtn.disabled, true);
  assert.equal(hub.getFileRoute(true), null);
  app.ws.readyState = 3;
  hub.onCastOwnerChanged();
  assert.equal(elements.companionStatusPill.textContent, t('companion.statusIdle'));
  assert.equal(elements.companionDeviceSelect.rows[0].textContent, 'a · 离线');
  assert.equal(tray.at(-1).connected, false);
});

test('Windows half-open companion expires only after unanswered probes, ignores stale generation and retries on the new verified route', async ctx => {
  const {hub, desktop, tray, routes, connect} = fixture(ctx);
  const a = await connect(A), b = await connect(B);
  const socket = a.ws, tick = a.pingTimer.run;
  const staleFrame = socket.onmessage;
  const oldRoute = hub.getFileRoute(true);
  for (let i = 0; i < 3; i++) tick();
  assert.equal(socket.sent.filter(f => f.type === TYPE_PING).length, 3);
  assert.equal(hub.isOnline(a), true);
  socket.receive(TYPE_PONG, encodePingPong(3n));
  for (let i = 0; i < 3; i++) tick();
  socket.receive(TYPE_DEVICE_STATE, encode({batteryPct:65}));
  for (let i = 0; i < 3; i++) tick();
  assert.equal(hub.isOnline(a), true);
  tick();
  assert.equal(hub.isOnline(a), false);
  assert.equal(oldRoute.isOnline(), false);
  assert.equal(hub.isOnline(b), true);
  assert.equal(tray.at(-1).deviceName, 'b');
  const retry = a.retryTimer.run;
  desktop.mdnsDevices = [discover(target('a', 'new.local')), discover(B)];
  await retry();
  await Promise.resolve();
  assert.deepEqual(routes.at(-1), {host:'new.local', pin:A.certFingerprint});
  a.ws.authenticate(A);
  assert.equal(hub.isOnline(a), true);
  const current = a.ws;
  tick();
  await retry();
  assert.equal(a.ws, current);
  assert.equal(oldRoute.isOnline(), false);
  for (let i = 0; i < 3; i++) a.pingTimer.run();
  staleFrame({data:encodeFrame(TYPE_PONG, 0, 0n, encodePingPong(1n)).buffer});
  a.pingTimer.run();
  assert.equal(hub.isOnline(a), false);
});

test('late Tauri discovery connects once, respects manual disconnect, rejection, revocation and preferences', async ctx => {
  const {hub, desktop, routes, sockets} = fixture(ctx);
  await hub.tryAutoConnectCompanion();
  assert.equal(sockets.length, 0);
  desktop.mdnsDevices = [discover(A)];
  await hub.tryAutoConnectCompanion();
  await hub.tryAutoConnectCompanion();
  assert.equal(sockets.length, 1);
  sockets[0].authenticate(A);
  hub.disconnect();
  await hub.tryAutoConnectCompanion();
  assert.equal(sockets.length, 1);
  desktop.mdnsDevices.push(discover(B));
  desktop.clientPrefs = {companionAutoConnect:false};
  await hub.tryAutoConnectCompanion();
  assert.equal(sockets.length, 1);
  desktop.clientPrefs.companionAutoConnect = true;
  await hub.tryAutoConnectCompanion();
  sockets[1].authenticate(B, false);
  await hub.tryAutoConnectCompanion();
  assert.equal(sockets.length, 2);
  await hub.connectTarget(B);
  sockets[2].authenticate(B);
  sockets[2].onclose();
  const retry = hub.selectedEntry.retryTimer.run;
  desktop.trustedDevices = [];
  await retry();
  assert.equal(routes.length, 3);
  assert.equal(sockets.length, 3);
});

test('Web has no desktop discovery, tray or forced heartbeat disconnect', async ctx => {
  const {hub, desktop, tray, sockets, connect, elements} = fixture(ctx, {native:false});
  desktop.mdnsDevices = [discover(B)];
  const a = await connect(A);
  for (let i = 0; i < 6; i++) a.pingTimer.run();
  assert.equal(sockets.length, 1);
  assert.equal(sockets[0].sent.filter(f => f.type === TYPE_PING).length, 6);
  assert.equal(hub.isOnline(a), true);
  assert.equal(elements.companionDeviceSelect.rows[0].textContent, 'a · 在线');
  assert.equal(tray.length, 0);
});

test('ambiguous or short discovery identifiers, standalone windows and stale auth do not start a companion', async ctx => {
  const { app, desktop, hub, sockets, routes } = fixture(ctx);
  desktop.mdnsDevices = [discover(A), { ...discover(B), fingerprintPrefix: 'bbbbbbbb' }];
  desktop.trustedDevices.push({ ...desktop.trustedDevices[0], certFingerprint: 'a'.repeat(16) + 'd'.repeat(48) });
  await hub.tryAutoConnectCompanion();
  assert.equal(routes.length, 0);
  desktop.mdnsDevices = [{ ...discover(A), fingerprintPrefix: A.certFingerprint }];
  app.sessionRole = 'standalone_app';
  await hub.tryAutoConnectCompanion();
  assert.equal(routes.length, 0);
  app.sessionRole = 'desktop';
  await hub.tryAutoConnectCompanion();
  assert.equal(sockets.length, 1);
  desktop.trustedDevices = [];
  sockets[0].readyState = 1;
  sockets[0].onopen();
  assert.equal(sockets[0].sent.length, 0);
  assert.equal(hub.selectedEntry.ws, null);
});

test('newer failed attempt is not revived by old retry, and revoked tokens stop a pending tunnel', async ctx => {
  const { app, desktop, hub, connect, sockets } = fixture(ctx);
  const entry = await connect(A);
  entry.ws.onclose();
  const staleRetry = entry.retryTimer.run;
  await hub.connectTarget(A);
  entry.ws.authenticate(A, false);
  await staleRetry();
  assert.equal(sockets.length, 2);
  desktop.mdnsDevices = [discover(B)];
  app.ensureDesktopTlsTunnel = async () => {
    desktop.trustedDevices = [];
    return { localWsUrl:'ws://127.0.0.1:10000/ws', verifiedFingerprint:B.certFingerprint };
  };
  await hub.tryAutoConnectCompanion();
  assert.equal(sockets.length, 2);
});

test('Windows companion allows wake, stalled writes and responses from the non-selected peer', async ctx => {
  const {hub, connect, advance} = fixture(ctx);
  await connect(A);
  const b = await connect(B);
  const tick = b.pingTimer.run;
  for (let i = 0; i < 3; i++) tick();
  advance(3600_000);
  tick();
  assert.equal(hub.isOnline(b), true);
  b.ws.bufferedAmount = 4_000_000;
  for (let i = 0; i < 5; i++) tick();
  assert.equal(hub.isOnline(b), true);
  b.ws.bufferedAmount = 0;
  for (let i = 0; i < 3; i++) tick();
  b.ws.receive(TYPE_PONG, encodePingPong(b.pingSeq - 1n));
  tick();
  assert.equal(hub.isOnline(b), true);
});

async function openMain(f, role = 'desktop') {
  const {app, hub, elements} = f;
  for (const id of ['connectCastBtn','stageView','lobbyView','approvalOverlay','qualityPopover','appsPopover']) elements[id] = {};
  elements.castFpsSelect = { value: '60' };
  Object.assign(app, {
    sessionRole: role, companion:hub, transportMode:'usb', pingIdSeq:1n, pingSentMap:new Map(),
    input:{setEnabled() {}}, audio:{setMuted() {}, reset() {}}, video:{reset() {}, decodeFrame() {}},
    mic:{stop() {}}, camera:{stop() {}}, syncMicUi() {}, syncCameraUi() {}, syncBlackoutUi() {},
    syncRemoteFullscreenUi() {}, resolveSelectedBitrateConfig: () => ({mode:'fixed', bitrateKbps:12000}),
    standalone:{syncStandaloneToolbarPrefsUi() {}, getCurrentStandalonePref:()=>null},
    setCastError() {}, enterStageView() {}, bumpToolbarVisibility() {},
    sendOpalFrame(type, flags, payload) { this.ws.send(encodeFrame(type, flags, 0n, payload)); return true; },
    startHeartbeat() { startHeartbeat(this); },
    handleDownlinkFrame(frame) { handleDownlinkFrame(this, frame); },
  });
  await openCastWebSocket(app, 'ws://127.0.0.1:10000/ws','127.0.0.1',10000,true,null,'h264');
  app.ws.authenticate(A);
  return app.ws;
}

test('Windows main expires only silent probes for its own socket, without a host disconnect or affecting B', async ctx => {
  const f = fixture(ctx);
  const {app, hub, connect, tray, advance} = f;
  const b = await connect(B);
  const old = await openMain(f);
  const staleTick = app.pingTimer.run, staleDownlink = old.onmessage;
  const current = await openMain(f);
  const tick = app.pingTimer.run;
  for (let i = 0; i < 14; i++) staleTick();
  assert.equal(current.sent.filter(frame => frame.type === TYPE_PING).length, 0);
  for (let i = 0; i < 12; i++) tick();
  advance(3600_000);
  tick();
  assert.equal(app.ws, current);
  current.bufferedAmount = 8_000_000;
  for (let i = 0; i < 15; i++) tick();
  assert.equal(app.ws, current);
  current.bufferedAmount = 0;
  for (let i = 0; i < 12; i++) tick();
  current.receive(TYPE_VIDEO_FRAME, new Uint8Array([1]));
  for (let i = 0; i < 12; i++) tick();
  current.receive(TYPE_PONG, encodePingPong(app.pingIdSeq - 1n));
  for (let i = 0; i < 12; i++) tick();
  assert.equal(app.ws, current);
  staleDownlink({data:encodeFrame(TYPE_PONG, 0, 0n, encodePingPong(1n)).buffer});
  tick();
  assert.equal(app.ws, null);
  assert.equal(app.authenticated, false);
  assert.equal(current.sent.some(frame => frame.type === TYPE_SYSTEM_ACTION), false);
  assert.equal(hub.isOnline(b), true);
  assert.equal(tray.at(-1).deviceName, 'b');
});

for (const [mode, native, role] of [['Web', false, 'desktop'], ['standalone', true, 'standalone_app']]) {
  test(mode + ' keeps the existing main heartbeat behavior', async ctx => {
    const f = fixture(ctx, { native });
    const ws = await openMain(f, role);
    for (let i = 0; i < 16; i++) f.app.pingTimer.run();
    assert.equal(f.app.ws, ws);
    assert.equal(ws.sent.filter(frame => frame.type === TYPE_PING).length, 16);
    assert.equal(f.tray.length, 0);
  });
}
