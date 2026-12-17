import { desktopPresence } from './desktop_companion.js';
import { parseCastPort } from './endpoint.js';
import { formatBytes } from './file_browser_client.js';
import { dashboardT as t } from './desktop_dashboard_locale.js';

const NET_TYPES = new Set(['wifi', 'ethernet', 'cellular', 'vpn', 'other']);
const pin = (value) => typeof value === 'string' && /^[0-9a-f]{64}$/i.test(value) ? value.toLowerCase() : '';

// A dashboard action belongs to one actual authenticated socket and generation.
// It has no dependency on the tray's aggregate state or the current cast owner.
export function companionDashboardLease(hub, entry) {
  if (!hub.pool.contains(entry) || !hub.isOnline(entry)) return null;
  const { ws, generation, fileClient: client, notifications, notificationRoute } = entry;
  const isOnline = () => hub.pool.contains(entry) && hub.isOnline(entry) && entry.ws === ws &&
    entry.generation === generation && entry.fileClient === client;
  return {
    entry, client, notifications, notificationRoute, isOnline,
    name: entry.target.deviceName || entry.target.host,
    fingerprint: pin(entry.target.certFingerprint),
  };
}

export function dashboardLaunchTarget(entry) {
  if (!entry) return null;
  const { host, transport, adbSerial, deviceName } = entry.target;
  const port = parseCastPort(entry.target.port);
  if (!port) return null;
  if (transport === 'usb') {
    if (!adbSerial) return null; // Never let ADB choose a different attached phone.
    return { transport, host, port, adbSerial, deviceName, deviceKey: 'usb:' + adbSerial };
  }
  const certFingerprint = pin(entry.lobbyVerifiedFingerprint);
  if (!host || !certFingerprint || certFingerprint !== pin(entry.target.certFingerprint)) return null;
  return { transport: 'wifi', host, port, deviceName, certFingerprint, deviceKey: host + ':' + port };
}

export function dashboardDevices(hub, seen, castLabel) {
  const presence = desktopPresence(hub);
  const devices = [];
  for (const entry of hub.pool.list()) {
    const companion = presence.live.includes(entry);
    if (companion) seen.add(entry);
    if (!seen.has(entry)) continue;
    const activePeerPin = entry.target.transport === 'usb'
      ? pin(entry.target.certFingerprint)
      : pin(entry.lobbyVerifiedFingerprint);
    const casting = Boolean(companion && presence.casting && presence.castPin && activePeerPin === presence.castPin);
    const state = companion ? 'online' : entry.connecting ? 'connecting' : 'offline';
    devices.push({
      key: entry.key, entry, companion, casting, state,
      name: entry.target.deviceName || entry.target.host,
      companionTransport: companion ? entry.target.transport : '',
      castTransport: casting ? hub.app.transportMode : '',
      snapshot: companion ? entry.scopedStatus : null,
      canDial: companion && entry.scopedCall?.canDial === true,
      canReconnect: entry.target.transport === 'usb' ? !!entry.target.adbSerial : !!pin(entry.target.certFingerprint),
      target: companion ? dashboardLaunchTarget(entry) : null,
    });
  }
  if (presence.casting && !devices.some(device => device.casting)) {
    devices.unshift({
      key: 'active-cast', entry: null, companion: false, casting: true, state: 'online',
      name: castLabel || presence.name || 'Android',
      companionTransport: '', castTransport: hub.app.transportMode,
      snapshot: null, canDial: false, target: null,
    });
  }
  return { devices, casting: presence.casting };
}

export function deviceDashboardFacts(snapshot) {
  if (!snapshot) return [];
  const { batteryPct, chargingState, networkType, storageFreeBytes: free, storageTotalBytes: total } = snapshot;
  const rows = [];
  if (Number.isInteger(batteryPct) && batteryPct >= 0 && batteryPct <= 100) {
    rows.push({ id: 'battery', label: t('deviceDash.battery'), value: batteryPct + '%',
      note: chargingState === 1 ? t('companion.deviceCharging') : '' });
  }
  if (NET_TYPES.has(networkType)) {
    rows.push({ id: 'network', label: t('deviceDash.network'), value: t('deviceDash.net.' + networkType) });
  }
  if (Number.isSafeInteger(free) && Number.isSafeInteger(total) && free >= 0 && total > 0 && free <= total) {
    rows.push({ id: 'storage', label: t('deviceDash.storage'), value: t('deviceDash.free', { size: formatBytes(free) }),
      note: t('deviceDash.total', { size: formatBytes(total) }) });
  }
  return rows;
}

export function currentDashboardDevice(devices, preferredKey, selectedEntry, showingCast) {
  const preferred = devices.find(device => device.key === preferredKey);
  if (preferred) return preferred;
  if (showingCast) {
    const cast = devices.find(device => device.casting);
    if (cast) return cast;
  }
  return devices.find(device => device.companion && device.entry === selectedEntry) ||
    devices.find(device => device.companion || device.casting) || devices[0] || null;
}
