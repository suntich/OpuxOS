import { DEFAULT_CAST_PORT, parseCastPort } from './endpoint.js';

// Presence is a display projection. It never grants access to a different peer's
// files, clipboard or notification route and never changes the current selection.
export function desktopPresence(hub) {
  const { app, pool, selectedEntry } = hub;
  const live = pool.list().filter(entry => hub.isOnline(entry));
  const peer = live.includes(selectedEntry) ? selectedEntry : live[0];
  const casting = hub.isCastOnline;
  const reported = String(app.authenticatedDeviceFingerprint || '').toLowerCase();
  const verified = String(app.activeVerifiedFingerprint || '').toLowerCase();
  // A USB connection has no TLS lease; never inherit a prior Wi-Fi pin.
  const castPin = casting && /^[a-f0-9]{64}$/.test(reported) &&
    (app.transportMode === 'usb' || reported === verified) ? reported : '';
  return {
    casting,
    castPin,
    connected: casting || live.length > 0,
    name: casting ? hub.activePeerName : peer?.target.deviceName || peer?.target.host || '',
    live,
  };
}

// A discovery prefix only locates a candidate. The TLS tunnel must still
// verify its full pin and use the current trust store before sending HELLO.
export function trustedDiscoveryTargets(desktop) {
  const targets = new Map();
  const trusted = (desktop.trustedDevices || []).filter(item => item.permanent && item.authToken &&
    /^[0-9a-f]{64}$/i.test(item.certFingerprint));
  for (const dev of desktop.mdnsDevices || []) {
    const prefix = String(dev.fingerprintPrefix || '').toLowerCase();
    const port = parseCastPort(dev.port ?? DEFAULT_CAST_PORT);
    if (!dev.host || !port || !/^[0-9a-f]{16,64}$/.test(prefix)) continue;
    const hits = trusted.filter(item => item.certFingerprint.toLowerCase().startsWith(prefix));
    if (hits.length !== 1) continue;
    const pin = hits[0].certFingerprint.toLowerCase();
    if (!targets.has(pin)) targets.set(pin, {
      host: dev.host, port, transport: 'wifi', certFingerprint: pin,
      deviceName: dev.displayName || hits[0].displayName || dev.host,
    });
  }
  return targets;
}
