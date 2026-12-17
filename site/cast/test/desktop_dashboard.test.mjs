import test from 'node:test';
import assert from 'node:assert/strict';
import { CompanionDevicePool } from '../js/companion_device_pool.js';
import { dashboardDevices, currentDashboardDevice, companionDashboardLease, dashboardLaunchTarget,
  deviceDashboardFacts } from '../js/desktop_dashboard_state.js';
import { setLanguagePref } from '../js/i18n.js';

const A = 'a'.repeat(64), B = 'b'.repeat(64);
const fixture = () => {
  globalThis.WebSocket ||= { OPEN: 1 };
  const app = { ws: null, authenticated: false, transportMode: 'wifi' };
  const pool = new CompanionDevicePool();
  const hub = {
    app, pool, activePeerName: 'Example phone',
    isOnline: entry => !!(entry?.authenticated && entry.ws?.readyState === 1),
    get isCastOnline() { return app.authenticated && app.ws?.readyState === 1; },
    get selectedEntry() { return pool.selected; },
  };
  const add = (certFingerprint, options = {}) => pool.ensure({
    host: '192.0.2.10', port: 19878, transport: 'wifi', deviceName: 'Example phone',
    certFingerprint, ...options,
  });
  const open = (entry) => {
    entry.authenticated = true; entry.ws = { readyState: 1 }; entry.generation++;
    entry.fileClient = {}; entry.lobbyVerifiedFingerprint = entry.target.certFingerprint;
  };
  const startCast = (reported, verified = reported, transportMode = 'wifi') => {
    Object.assign(app, { ws: { readyState: 1 }, authenticated: true, transportMode,
      authenticatedDeviceFingerprint: reported, activeVerifiedFingerprint: verified });
  };
  return { hub, add, open, startCast, seen: new WeakSet() };
};

test('unauthenticated discovery does not surface online device data', () => {
  const { hub, add, seen } = fixture();
  const pending = add(A);
  pending.connecting = true;
  pending.scopedStatus = { batteryPct: 77 };
  pending.scopedCall = { canDial: true };
  assert.deepEqual(dashboardDevices(hub, seen), { devices: [], casting: false });
});

test('cast only renders its own online link without Companion state or actions', () => {
  const { hub, add, seen, startCast } = fixture();
  const pending = add(A);
  pending.connecting = true;
  startCast(A);
  const [cast] = dashboardDevices(hub, seen, 'Linked device').devices;
  assert.equal(cast.name, 'Linked device');
  assert.equal(cast.castTransport, 'wifi');
  assert.equal(cast.companion, false);
  assert.equal(cast.entry, null);
  assert.equal(cast.target, null);
  assert.equal(cast.canDial, false);
  assert.equal(cast.snapshot, null);
});

test('same name and endpoint do not coalesce two devices; require full current pins', () => {
  const { hub, add, open, seen, startCast } = fixture();
  const a = add(A), b = add(B);
  open(a); open(b);
  a.scopedStatus = { batteryPct: 77 };
  b.scopedStatus = { batteryPct: 25 };
  startCast(A);
  let { devices } = dashboardDevices(hub, seen);
  assert.equal(devices.length, 2);
  assert.equal(devices.find(d => d.casting).entry, a);
  assert.equal(devices.find(d => d.entry === b).snapshot.batteryPct, 25);
  startCast(A, B);
  devices = dashboardDevices(hub, seen).devices;
  assert.equal(devices.length, 3);
  assert.equal(devices.find(d => d.casting).entry, null);
  startCast(A);
  a.lobbyVerifiedFingerprint = A.slice(0, 16);
  assert.equal(dashboardDevices(hub, seen).devices.find(d => d.casting).entry, null);
});

test('stale device remains visibly offline but cannot reach the other live devices', () => {
  const { hub, add, open, seen } = fixture();
  const a = add(A), b = add(B);
  open(a); open(b);
  a.scopedStatus = { batteryPct: 77 };
  a.scopedCall = { canDial: true };
  const before = dashboardDevices(hub, seen).devices;
  assert.equal(currentDashboardDevice(before, a.key, b).canDial, true);
  a.ws.readyState = 3;
  const current = dashboardDevices(hub, seen).devices;
  const show = currentDashboardDevice(current, a.key, b);
  assert.equal(show.state, 'offline');
  assert.equal(show.snapshot, null);
  assert.equal(show.canDial, false);
  assert.equal(show.target, null);
  assert.equal(companionDashboardLease(hub, a), null);
  assert.equal(currentDashboardDevice(current, '', b).entry, b);
});

test('device changes, a replacement client and a reconnect cannot reuse the old socket lease', () => {
  const { hub, add, open } = fixture();
  const a = add(A), b = add(B);
  open(a); open(b);
  const lease = companionDashboardLease(hub, a);
  hub.pool.select(b.key);
  assert.equal(lease.isOnline(), true);
  assert.equal(lease.fingerprint, A);
  a.fileClient = b.fileClient;
  assert.equal(lease.isOnline(), false);
  const next = companionDashboardLease(hub, a);
  open(a);
  assert.equal(next.isOnline(), false);
  assert.equal(companionDashboardLease(hub, a).isOnline(), true);
  hub.pool.remove(a);
  assert.equal(companionDashboardLease(hub, a), null);
});

test('application and cast actions require an exact Wi-Fi pin or explicit ADB serial', () => {
  const { add, open } = fixture();
  const wifi = add(A);
  open(wifi);
  assert.equal(dashboardLaunchTarget(wifi).certFingerprint, A);
  wifi.lobbyVerifiedFingerprint = B;
  assert.equal(dashboardLaunchTarget(wifi), null);
  const usb = add(B, { transport: 'usb', adbSerial: 'emulator-fixture' });
  assert.equal(dashboardLaunchTarget(usb).deviceKey, 'usb:emulator-fixture');
  usb.target.adbSerial = '';
  assert.equal(dashboardLaunchTarget(usb), null);
});

test('no guessed battery, network or storage; use a valid zero battery or free space', () => {
  setLanguagePref('en', { persist: false });
  assert.deepEqual(deviceDashboardFacts({ batteryPct: -1, chargingState: 1, networkType: 'unknown',
    storageFreeBytes: 100, storageTotalBytes: 90 }), []);
  const status = deviceDashboardFacts({ batteryPct: 0, chargingState: 1, networkType: 'wifi',
    storageFreeBytes: 0, storageTotalBytes: 1024 ** 3 });
  assert.equal(status[0].value, '0%');
  assert.equal(status[0].note, 'Charging');
  assert.equal(status[1].value, 'Wi-Fi');
  assert.match(status[2].value, /^0 B free$/);
  assert.match(status[2].note, /GB total/);
});

test('dashboard defaults to the casting peer when opened from stage controls', () => {
  const { hub, add, open, seen, startCast } = fixture();
  const a = add(A), b = add(B);
  open(a); open(b); startCast(A);
  const { devices } = dashboardDevices(hub, seen);
  assert.equal(currentDashboardDevice(devices, '', b, true).entry, a);
  assert.equal(currentDashboardDevice(devices, b.key, b, true).entry, b);
});
