/**
 * OpalDesk Background Companion Hub, Call Control HUD Coordinator, T9 Dialer & BLE Nearby Controller.
 *
 * Transport arbitration:
 *  - When an active Desktop Cast session is authenticated, all Companion events/actions flow over
 *    the active Cast socket (zero duplicate connections).
 *  - When Desktop Cast is idle, CompanionController maintains a lightweight `SESSION_ROLE_COMPANION`
 *    control-only WebSocket (no video/audio) to keep notifications, media remote, Handoff,
 *    call HUD, file manager, and APK installer live in the background / system tray!
 */

import { DEFAULT_CAST_PORT, formatEndpointAuthority, castInputPort, parseCastPort } from './endpoint.js';
import { OpalFileBrowserClient } from './file_browser_client.js';
import { CompanionDevicePool } from './companion_device_pool.js';
import {
  TYPE_HELLO,
  TYPE_NOTIFICATION_ACTION,
  TYPE_MEDIA_ACTION,
  SESSION_ROLE_COMPANION,
  encodeFrame,
  decodeFrame,
  encodeHello,
  encodeNotificationAction,
  encodeMediaAction,
} from './protocol.js';
import { createNotificationStore, sanitizeDialNumber } from './companion_core.js';
import { t } from './i18n.js';
import { configureDeviceFiles, verifiedLobbyFileRoutes } from './device_lobby.js';
import { formatBytes } from './file_browser_client.js';
import { renderT9Keypad } from './companion_media_hud.js';
import { CompanionEvents } from './companion_events.js';
import { trustedDiscoveryTargets } from './desktop_companion.js';

const $ = (id) => document.getElementById(id);

export class OpalCompanionController extends CompanionEvents {
  constructor(app) {
    super();
    this.app = app;
    this.desktop = app.desktop;

    this.castNotifications = createNotificationStore();
    this.notificationRouteSequence = 0;
    this.castNotificationRoute = ++this.notificationRouteSequence;
    this.mediaState = null;
    this.callState = null;
    this.handoff = null;
    this.peerDeviceState = null;
    this.dismissedCallKey = '';
    this.callTimer = null;

    this.pool = new CompanionDevicePool();
    // Device details must use an authenticated route for that exact device,
    // independently of the background hub's current selection.
    configureDeviceFiles(() => verifiedLobbyFileRoutes(this.pool.list(), this.fileRoutes()), async route => {
      if (await this.app.fileBrowser.openNativeDeviceWindow(route)) return;
      if (route.isOnline()) this.app.fileBrowser.openDeviceWindow('files', route);
      else this.app.showToast(t('fm.needConnectToast'));
    });
    this.clipboardSequence = 1;
    this.autoConnectReady = false;
    this.suspendedAutoPins = new Set();
    this.recentNativeNotifTimes = [];

    // BLE Nearby devices
    this.bleSupported = false;
    this.bleDevices = [];
    this.bleNote = '';
    this.bleBusyAddress = '';
  }

  renderScopedDeviceTools() {
    const body = $('companionBody');
    if (!body) return;
    let list = $('companionScopedDeviceTools');
    if (!list) { list = document.createElement('div'); list.id = 'companionScopedDeviceTools'; body.prepend(list); }
    const rows = [];
    for (const entry of this.pool.list()) {
      if (!this.isOnline(entry)) continue;
      const generation = entry.generation;
      const live = () => this.pool.contains(entry) && this.isOnline(entry) && entry.generation === generation;
      const row = document.createElement('div'); row.className = 'companion-notif-item';
      const title = document.createElement('div'); title.textContent = entry.target.deviceName || entry.target.host; row.append(title);
      const status = entry.scopedStatus;
      if (status && Number.isInteger(status.chargingState)) {
        const text = document.createElement('div');
        const parts = [Number.isInteger(status.batteryPct) && status.batteryPct >= 0 && status.batteryPct <= 100 ? `${status.batteryPct}%` : '—'];
        if (status.chargingState === 1) parts.push(t('companion.deviceCharging'));
        if (['wifi','ethernet','cellular','vpn','other'].includes(status.networkType)) parts.push(status.networkType);
        if (Number.isSafeInteger(status.storageFreeBytes) && Number.isSafeInteger(status.storageTotalBytes) && status.storageFreeBytes >= 0 && status.storageTotalBytes >= status.storageFreeBytes)
          parts.push(`${formatBytes(status.storageFreeBytes)} / ${formatBytes(status.storageTotalBytes)}`);
        text.textContent = parts.join(' · '); row.append(text);
      }
      const button = (label, action) => {
        const b = document.createElement('button'); b.type = 'button'; b.className = 'btn'; b.textContent = label;
        b.onclick = () => { if (live()) action(); }; row.append(b);
      };
      button(t('companion.refreshDeviceStatus'), () => {
        this.sendEntryFrame(entry, TYPE_NOTIFICATION_ACTION, 0, encodeNotificationAction({op:'device_status'}));
        this.sendEntryFrame(entry, TYPE_NOTIFICATION_ACTION, 0, encodeNotificationAction({op:'sync'}));
      });
      const media = entry.scopedMedia;
      if (media?.active) {
        const name = document.createElement('div'); name.textContent = media.title || media.appLabel; row.append(name);
        for (const [op,label] of [['previous','⏮'], [media.playing?'pause':'play',media.playing?'⏸':'▶'], ['next','⏭']]) {
          button(label, () => { if (entry.scopedMedia?.active) this.sendEntryFrame(entry, TYPE_MEDIA_ACTION, 0, encodeMediaAction({op})); });
        }
      }
      rows.push(row);
    }
    list.replaceChildren(...rows); list.hidden = !rows.length;
  }

  receiveHostOffer(entry, invitation) {
    if (!this.pool.contains(entry) || !this.isOnline(entry) || !entry.hostOffers ||
        entry.hostOffers.size >= 8 || entry.hostOffers.has(invitation.id)) return;
    const generation = entry.generation;
    const offer = { invitation, busy: false, timer: null, deadline: invitation.expiresAt, accepted: false };
    offer.expire = () => {
      if (entry.generation !== generation || entry.hostOffers?.get(invitation.id) !== offer) return;
      if (Date.now() < offer.deadline) { offer.timer = setTimeout(offer.expire, offer.deadline - Date.now()); return; }
      entry.hostOffers.delete(invitation.id); this.renderCompanionHub();
    };
    offer.timer = setTimeout(offer.expire, Math.max(0, offer.deadline - Date.now()));
    entry.hostOffers.set(invitation.id, offer);
    this.app.showToast(t('companion.shareIncoming', { name: invitation.name }));
    if (this.desktop.enabled && this._consumeNativeNotifBudget()) void this.desktop.sendNativeNotification({
      title: t('companion.shareIncoming', { name: invitation.name }), body: entry.target.deviceName || entry.target.host,
      tag: JSON.stringify([entry.notificationRoute, invitation.id]), appLabel: 'OpalCast' });
    this.renderCompanionHub();
  }

  findHostInvitation(row) {
    if (!row?.path?.startsWith('/__opal_offer__/')) return null;
    const id = row.path.slice('/__opal_offer__/'.length);
    for (const entry of this.pool.list()) {
      if (!this.isOnline(entry) || entry.target.certFingerprint?.toLowerCase() !== row.fingerprint) continue;
      const offer = entry.hostOffers?.get(id);
      if (offer && !offer.busy && !offer.invitation.url && offer.invitation.size === row.total && Date.now() < offer.deadline)
        return { entry, offer };
    }
    return null;
  }

  async actOnHostOffer(entry, offer, accept) {
    const generation = entry.generation, client = entry.fileClient, invitation = offer.invitation;
    const live = () => this.pool.contains(entry) && this.isOnline(entry) && entry.generation === generation &&
      entry.fileClient === client && entry.hostOffers?.get(invitation.id) === offer && Date.now() < offer.deadline;
    if (!live() || offer.busy) return;
    if (accept) {
      if (!invitation.url && !offer.accepted) {
        offer.accepted = true; offer.deadline = Date.now() + 30 * 60_000;
        clearTimeout(offer.timer); offer.timer = setTimeout(offer.expire, 30 * 60_000);
      }
      offer.busy = true; this.renderCompanionHub();
      try {
        if (invitation.url) {
          if (this.desktop.enabled) await this.desktop.invoke('open_shared_web_link', { url: invitation.url });
          else { const link = document.createElement('a'); link.href = invitation.url; link.target = '_blank'; link.rel = 'noopener noreferrer'; link.click(); }
        } else await this.app.fileBrowser.receiveHostInvitation({ client, fingerprint: entry.target.certFingerprint,
          name: entry.target.deviceName || entry.target.host, isOnline: live }, invitation);
      } catch (error) {
        this.app.showToast(error?.message || t('fm.downloadFail', { name: invitation.name }));
        offer.busy = false; this.renderCompanionHub(); return;
      }
    }
    if (live()) {
      this.sendEntryFrame(entry, TYPE_NOTIFICATION_ACTION, 0, encodeNotificationAction({ op: accept ? 'share_done' : 'share_reject', key: invitation.id }));
      clearTimeout(offer.timer); entry.hostOffers.delete(invitation.id);
    }
    this.renderCompanionHub();
  }

  renderHostOffers() {
    const body = $('companionBody');
    if (!body) return;
    let list = $('companionHostOffers');
    if (!list) { list = document.createElement('div'); list.id = 'companionHostOffers'; body.prepend(list); }
    const rows = [];
    for (const entry of this.pool.list()) {
      if (!this.isOnline(entry)) continue;
      for (const offer of entry.hostOffers?.values() || []) {
        if (Date.now() >= offer.deadline) continue;
        const row = document.createElement('div'); row.className = 'companion-notif-item';
        const label = document.createElement('div');
        label.textContent = `${entry.target.deviceName || entry.target.host} · ${offer.invitation.url || (offer.invitation.name + ' · ' + formatBytes(offer.invitation.size))}`;
        row.append(label);
        for (const accept of [true, false]) {
          const button = document.createElement('button'); button.type = 'button'; button.className = 'btn';
          button.textContent = t(accept ? (offer.invitation.url ? 'companion.openLink' : 'companion.shareAccept') : 'companion.shareReject'); button.disabled = offer.busy;
          button.onclick = () => void this.actOnHostOffer(entry, offer, accept); row.append(button);
        }
        rows.push(row);
      }
    }
    list.replaceChildren(...rows); list.hidden = rows.length === 0;
  }

  get selectedEntry() { return this.pool.selected; }
  get notifications() {
    return this.app.authenticated ? this.castNotifications :
      this.selectedEntry?.notifications || this.castNotifications;
  }
  notificationSources() {
    const sources = [];
    const seen = new Set();
    if (this.app.authenticated) {
      const fp = String(this.app.authenticatedDeviceFingerprint || '').toLowerCase();
      if (fp) seen.add(fp);
      sources.push({ id: this.castNotificationRoute, store: this.castNotifications,
        label: this.activePeerName, owner: true,
        send: payload => this.app.authenticated && this.app.sendOpalFrame(TYPE_NOTIFICATION_ACTION, 0, payload) });
    }
    for (const entry of this.pool.list()) {
      if (!this.isOnline(entry) || !entry.notifications) continue;
      const fp = String(entry.target.certFingerprint || '').toLowerCase();
      if (fp && seen.has(fp)) continue;
      if (fp) seen.add(fp);
      sources.push({ id: entry.notificationRoute, store: entry.notifications,
        label: entry.target.deviceName || entry.target.host,
        owner: !this.app.authenticated && entry === this.selectedEntry,
        send: payload => this.sendEntryFrame(entry, TYPE_NOTIFICATION_ACTION, 0, payload) });
    }
    return sources;
  }
  aggregateNotifications() {
    return this.notificationSources().flatMap(source => source.store.getItems().map(item => ({
      ...item, key: JSON.stringify([source.id, item.key]), sourceLabel: source.label, canPopout: source.owner,
    }))).sort((a, b) => b.postTimeMs - a.postTimeMs || a.key.localeCompare(b.key)).slice(0, 120);
  }
  notificationRoute(key) {
    try {
      const [id, originalKey] = JSON.parse(key);
      const source = this.notificationSources().find(s => s.id === id);
      if (!source || !source.store.getItems().some(item => item.key === originalKey)) return null;
      return { source, originalKey };
    } catch { return null; }
  }
  sendNotificationForKey(key, op, extra = {}) {
    const route = this.notificationRoute(key);
    if (!route) return false;
    const sent = route.source.send(encodeNotificationAction({ op, key: route.originalKey, ...extra }));
    if (sent !== false && op === 'dismiss') route.source.store.dismissLocal(route.originalKey);
    this.renderCompanionHub();
    this._syncTrayStatus();
    return sent !== false;
  }
  get ws() { return this.selectedEntry?.ws || null; }
  get target() { return this.selectedEntry?.target || null; }
  get isCompanionOnline() { return this.isOnline(this.selectedEntry); }
  get isCastOnline() { return Boolean(this.app.authenticated && this.app.ws?.readyState === WebSocket.OPEN); }
  isOnline(entry) {
    return Boolean(entry?.authenticated && entry.ws?.readyState === WebSocket.OPEN);
  }

  sendEntryFrame(entry, type, flags = 0, payload = null) {
    if (!this.pool.contains(entry) || !this.isOnline(entry)) return false;
    try {
      entry.ws.send(encodeFrame(type, flags, undefined, payload || new Uint8Array(0)));
      return true;
    } catch { return false; }
  }

  getFileRoute(preferCompanion = false) {
    const entry = this.selectedEntry;
    if (preferCompanion && entry && !this.isOnline(entry)) return null;
    if ((preferCompanion || !this.app.authenticated) && this.isOnline(entry)) {
      const client = entry.fileClient;
      return { client, name: entry.target.deviceName || entry.target.host,
        fingerprint: entry.target.certFingerprint || '',
        isOnline: () => this.pool.contains(entry) && this.isOnline(entry) && entry.fileClient === client };
    }
    const socket = this.app.ws;
    if (this.app.authenticated && socket?.readyState === WebSocket.OPEN) {
      return { client: this.app.fileBrowserClient, name: $('stagePeerName')?.textContent || this.app.activeHost,
        fingerprint: this.app.authenticatedDeviceFingerprint || '',
        isOnline: () => this.app.ws === socket && this.app.authenticated && socket.readyState === WebSocket.OPEN };
    }
    return null;
  }

  async openCompanionFile(tab) {
    return this.openFileRoute(tab, this.getFileRoute(true));
  }

  async openFileRoute(tab, route) {
    if (!route?.isOnline()) { this.app.showToast(t('fm.needConnectToast')); return; }
    if (tab === 'files' && await this.app.fileBrowser.openNativeDeviceWindow(route)) return;
    this.app.fileBrowser.openDeviceWindow(tab, route);
  }

  fileRoutes() {
    const routes = this.pool.list().filter(entry => this.isOnline(entry)).map(entry => {
      const client = entry.fileClient;
      return { client, name: entry.target.deviceName || entry.target.host,
        fingerprint: entry.target.certFingerprint || '',
        isOnline: () => this.pool.contains(entry) && this.isOnline(entry) && entry.fileClient === client };
    });
    if (this.app.authenticated) {
      const cast = this.getFileRoute(false);
      if (cast) routes.push(cast);
    }
    return routes;
  }

  selectDevice(key) {
    if (!this.pool.select(key)) return;
    if (!this.app.authenticated) {
      this.clearCompanionState();
      this.sendEntryFrame(this.selectedEntry, TYPE_NOTIFICATION_ACTION, 0, encodeNotificationAction({ op: 'sync' }));
    }
    this.renderCompanionHub();
    this._syncTrayStatus();
  }

  onCastOwnerChanged() {
    this.castNotifications.clearAll();
    this.castNotificationRoute = ++this.notificationRouteSequence;
    this.clearCompanionState();
    if (!this.app.authenticated) {
      this.sendEntryFrame(this.selectedEntry, TYPE_NOTIFICATION_ACTION, 0, encodeNotificationAction({ op: 'sync' }));
    }
    this.renderCompanionHub();
    this._syncTrayStatus();
  }

  get activePeerName() {
    if (this.app.authenticated) {
      return $('stagePeerName')?.textContent || this.app.activeHost || 'Android';
    }
    return this.target?.deviceName || this.target?.host || '';
  }

  bindEvents() {
    $('companionClipboardBtn')?.addEventListener('click', () => this.openScopedClipboard());
    $('companionConnectBtn')?.addEventListener('click', () => void this.connectFromLobbyInput());
    $('companionDisconnectBtn')?.addEventListener('click', () => this.disconnect(t('companion.disconnectedToast')));
    $('companionDeviceSelect')?.addEventListener('change', (ev) => this.selectDevice(ev.target.value));
    $('companionFilesBtn')?.addEventListener('click', () => this.openCompanionFile('files'));
    $('companionStorageBtn')?.addEventListener('click', () => this.openCompanionFile('storage'));
    $('companionApkBtn')?.addEventListener('click', () => this.openCompanionFile('apk'));
    $('companionDialerBtn')?.addEventListener('click', () => this.openDialerModal());
    $('companionClearNotifsBtn')?.addEventListener('click', () => this.clearAllNotifications());
    $('companionHandoffPopoutBtn')?.addEventListener('click', () => {
      if (this.handoff?.pkg) {
        this.app.launchPopoutByPackage(this.handoff.pkg, this.handoff.label || this.handoff.pkg);
      }
    });

    // Media controls
    $('companionMediaPrevBtn')?.addEventListener('click', () => this.sendMediaAction('previous'));
    $('companionMediaPlayBtn')?.addEventListener('click', () => this.sendMediaAction('toggle'));
    $('companionMediaNextBtn')?.addEventListener('click', () => this.sendMediaAction('next'));

    // OTP copy
    $('companionOtpCopyBtn')?.addEventListener('click', () => {
      const otp = this.notifications.getLatestOtp();
      if (otp?.code) this.app.copyText(otp.code, t('companion.otpCopiedToast', { code: otp.code }));
    });

    // T9 Quick Dialer modal
    $('closeDialerModalBtn')?.addEventListener('click', () => this.closeDialerModal());
    $('dialerModalOverlay')?.addEventListener('click', (e) => {
      if (e.target === $('dialerModalOverlay')) this.closeDialerModal();
    });
    $('dialerNumberInput')?.addEventListener('input', (e) => {
      e.target.value = sanitizeDialNumber(e.target.value);
    });
    $('dialerBackspaceBtn')?.addEventListener('click', () => {
      const inp = $('dialerNumberInput');
      if (!inp) return;
      inp.value = inp.value.slice(0, -1);
      inp.focus();
    });
    $('dialerCallBtn')?.addEventListener('click', () => this.submitDialerCall());
    $('dialerNumberInput')?.addEventListener('keydown', (e) => {
      if (e.key === 'Enter') {
        e.preventDefault();
        this.submitDialerCall();
      }
    });
    renderT9Keypad();

    // Web fallback floating Call HUD actions
    $('webCallHudAnswerBtn')?.addEventListener('click', () => this.handleCallHudAction({ op: 'answer' }));
    $('webCallHudRejectBtn')?.addEventListener('click', () => this.handleCallHudAction({ op: 'reject' }));
    $('webCallHudMuteBtn')?.addEventListener('click', () => this.handleCallHudAction({ op: 'toggle_mute' }));
    $('webCallHudSpeakerBtn')?.addEventListener('click', () => this.handleCallHudAction({ op: 'toggle_speaker' }));
    $('webCallHudHangupBtn')?.addEventListener('click', () => this.handleCallHudAction({ op: 'hangup' }));
    $('webCallHudDismissBtn')?.addEventListener('click', () => this.handleCallHudAction({ op: 'dismiss_hud' }));

    // BLE Nearby refresh
    $('refreshBleBtn')?.addEventListener('click', () => void this.refreshBleNearby(true));

    // Tauri desktop event listeners (main window only: Call HUD actions + deep links + tray commands)
    if (this.desktop.enabled && this.app.sessionRole !== 'standalone_app') {
      this.desktop.listenEvent('opaldesk:call-hud-action', (payload) => {
        if (payload && typeof payload === 'object') {
          this.handleCallHudAction(payload);
        }
      });
      this.desktop.listenEvent('opaldesk:tray-action', (payload) => {
        const action = String(payload?.action || '');
        if (action === 'show_cast_toolbar') this.app.revealReceiverToolbar?.();
        else if (action === 'open_files') this.app.fileBrowser.open('files');
        else if (action === 'open_storage') this.app.fileBrowser.open('storage');
        else if (action === 'open_dialer') this.openDialerModal();
        else if (action === 'connect_companion') void this.tryAutoConnectCompanion(true);
      });
      this.desktop.listenEvent('opaldesk:deep-link', (payload) => {
        if (payload?.url) {
          this.handleDeepLinkUrl(String(payload.url));
        }
      });
    }
  }

  async initialize() {
    if (this.app.sessionRole === 'standalone_app') return;
    this.renderCompanionHub();
    if (this.desktop.enabled) {
      try {
        const { DesktopDeviceDashboard } = await import('./desktop_device_dashboard.js');
        this.deviceDashboard = new DesktopDeviceDashboard(this);
        this.deviceDashboard.render();
      } catch (err) {
        this.app.diagnostics?.log('W', 'Companion', 'Device dashboard unavailable: ' + (err?.message || err));
      }
      void this.refreshBleNearby(false);
      // Register zero-admin HKCU opaldesk:// protocol silently on first start
      void this.desktop.registerUrlProtocol().catch(() => {});
      // Auto-connect companion in background if enabled and trusted device is reachable via mDNS
      setTimeout(() => {
        this.autoConnectReady = true;
        this.onDesktopDiscovery();
      }, 1800);
    }
  }

  /**
   * Sends a control frame using the active Desktop Cast socket first, or falls back to
   * the lightweight Background Companion socket. Returns true if dispatched.
   */
  sendControlFrame(type, flags = 0, payload = null) {
    if (this.app.authenticated && this.app.ws && this.app.ws.readyState === WebSocket.OPEN) {
      return this.app.sendOpalFrame(type, flags, payload || new Uint8Array(0));
    }
    if (this.isCompanionOnline) {
      try {
        this.ws.send(encodeFrame(type, flags, undefined, payload || new Uint8Array(0)));
        return true;
      } catch {
        return false;
      }
    }
    return false;
  }

  getControlBufferedAmount() {
    if (this.app.authenticated && this.app.ws && this.app.ws.readyState === WebSocket.OPEN) {
      return Number(this.app.ws.bufferedAmount || 0);
    }
    if (this.isCompanionOnline && this.ws) {
      return Number(this.ws.bufferedAmount || 0);
    }
    return 0;
  }

  hasControlChannel() {
    return this.isCastOnline || this.isCompanionOnline;
  }

  // ==================== COMPANION BACKGROUND SESSION ====================

  onDesktopDiscovery() {
    if (this.autoConnectReady) void this.tryAutoConnectCompanion();
  }

  async tryAutoConnectCompanion(manual = false) {
    if (!this.desktop.enabled || this.app.sessionRole === 'standalone_app') return;
    if (!manual && this.desktop.clientPrefs?.companionAutoConnect === false) return;
    const targets = trustedDiscoveryTargets(this.desktop);
    for (const [pin, target] of targets) {
      // The pool owns existing sessions, including their retry backoff and
      // rejected handshakes. A discovery tick must not reopen them.
      if (!manual && (this.suspendedAutoPins.has(pin) ||
          this.pool.list().some(entry => entry.target.certFingerprint?.toLowerCase() === pin))) continue;
      await this.connectTarget(target, { silent: !manual, select: false });
    }
    const trusted = this.desktop.trustedDevices || [];
    if (manual && !targets.size && trusted[0]) {
      await this.connectTarget({
        host: trusted[0].host, port: trusted[0].port ?? DEFAULT_CAST_PORT, transport: 'wifi',
        deviceName: trusted[0].displayName || trusted[0].host,
        certFingerprint: trusted[0].certFingerprint || '',
      });
    }
  }

  async connectFromLobbyInput() {
    if (this.app.transportMode === 'usb') {
      const serial = this.app.selectedAdbSerial || this.desktop.adbDevices.find((d) => d.state === 'device')?.serial || '';
      if (!serial && this.desktop.enabled) {
        this.app.showToast(t('companion.errNoUsb'));
        return;
      }
      await this.connectTarget({
        host: '127.0.0.1',
        port: castInputPort($('castPortInput')),
        transport: 'usb',
        adbSerial: serial,
        deviceName: serial || 'USB Android',
      });
      return;
    }
    const host = ($('castHostInput')?.value || '').trim();
    const port = castInputPort($('castPortInput'));
    if (!host) {
      this.app.showToast(t('companion.errNeedHost'));
      return;
    }
    await this.connectTarget({ host, port, transport: 'wifi', deviceName: host });
  }

  async connectTarget(target, { silent = false, select = true } = {}) {
    if (parseCastPort(target.port) === null) return this.app.showToast(t('cast.errInvalidPort'));
    if (silent && (!this.desktop.enabled || this.desktop.clientPrefs?.companionAutoConnect === false ||
        !this.desktop.getTrustedToken(target.certFingerprint))) return;
    const entry = this.pool.ensure(target);
    if (!entry) return;
    if (select || !this.selectedEntry) this.selectDevice(entry.key);
    if (entry.connecting || this.isOnline(entry)) return;
    // Only update an offline endpoint. Do not mutate the transport lease of
    // a connection that still owns pending operations.
    if (!this.pool.retargetOffline(entry, target)) return;
    target = { ...entry.target };
    if (target.transport === 'usb') entry.retryAllowed = false;
    clearTimeout(entry.retryTimer);
    entry.retryTimer = null;
    entry.connecting = true;
    entry.state = 'connecting';
    const generation = ++entry.generation;
    entry.lobbyVerifiedFingerprint = ''; // Presentation identity never survives a reconnect.
    const current = () => this.pool.contains(entry) && entry.generation === generation;
    this.renderCompanionHub();
    try {
      let wsUrl = '';
      const isUsb = target.transport === 'usb';
      if (this.desktop.enabled) {
        if (isUsb) {
          const fwd = await this.desktop.bootstrapAndForwardUsb(target.adbSerial || '');
          if (!current()) return;
          entry.target.usbLocalPort = fwd.localPort;
          wsUrl = fwd.localWsUrl;
        } else {
          const tunnel = await this.app.ensureDesktopTlsTunnel(
            target.host, target.port ?? DEFAULT_CAST_PORT, '/ws', entry.target.certFingerprint || ''
          );
          if (!current()) return;
          if (!tunnel) { this.closeEntry(entry, 'failed'); return; }
          entry.target.certFingerprint = tunnel.verifiedFingerprint;
          entry.lobbyVerifiedFingerprint = tunnel.verifiedFingerprint;
          wsUrl = tunnel.localWsUrl;
        }
      } else {
        wsUrl = isUsb ? `ws://127.0.0.1:${target.port ?? DEFAULT_CAST_PORT}/ws`
          : `wss://${formatEndpointAuthority(target.host, target.port ?? DEFAULT_CAST_PORT)}/ws`;
      }
      const authToken = isUsb ? '' :
        (this.desktop.enabled
          ? this.desktop.getTrustedToken(entry.target.certFingerprint)
          : '');
      if (!current()) return;
      // TLS setup refreshes the native trust store; the user may have
      // revoked the token or disabled auto-connect while it was pending.
      const cancelled = () => {
        if (!silent || (authToken && this.desktop.clientPrefs?.companionAutoConnect !== false &&
            this.desktop.getTrustedToken(entry.target.certFingerprint) === authToken)) return false;
        entry.retryAllowed = false;
        this.closeEntry(entry);
        return true;
      };
      if (cancelled()) return;
      const ws = new WebSocket(wsUrl);
      ws.binaryType = 'arraybuffer';
      entry.ws = ws;
      const ownsSocket = () => current() && entry.ws === ws;
      entry.fileClient = new OpalFileBrowserClient({
        sendFrame: (type, flags, payload) => ownsSocket() && this.sendEntryFrame(entry, type, flags, payload),
        getBufferedAmount: () => ownsSocket() ? Number(ws.bufferedAmount || 0) : 0,
      });
      entry.handshakeTimer = setTimeout(() => {
        if (ownsSocket() && !entry.authenticated) this.closeEntry(entry, 'failed');
      }, 75_000);
      ws.onopen = () => {
        if (!ownsSocket() || cancelled()) return;
        const hello = encodeHello({
          clientName: this.desktop.enabled ? 'OpalCast Windows' : 'OpalCast Web',
          clientId: this.app.clientId, width: 720, height: 1280, dpi: 240, fps: 30,
          bitrateKbps: 2500, audioEnabled: false, authToken,
          transportHint: isUsb ? 'usb' : 'wifi_tls',
          clientPlatform: this.desktop.enabled ? 'windows' : 'web',
          sessionRole: SESSION_ROLE_COMPANION, companionEvents: true,
        });
        ws.send(encodeFrame(TYPE_HELLO, 0, undefined, hello));
      };
      ws.onmessage = (ev) => {
        if (!ownsSocket() || !(ev.data instanceof ArrayBuffer)) return;
        let frame;
        try { frame = decodeFrame(ev.data); } catch { return; }
        this.handleCompanionSocketFrame(frame, entry);
      };
      ws.onerror = () => {
        if (!ownsSocket()) return;
        if (!silent) this.app.showToast(t('companion.errConnectFailed'));
        this.closeEntry(entry, 'offline', { retry: true });
      };
      ws.onclose = () => {
        if (ownsSocket()) this.closeEntry(entry, 'offline', { retry: true });
      };
    } catch (err) {
      if (!current()) return;
      this.closeEntry(entry, 'failed', { retry: true });
      if (!silent) this.app.showToast(t('companion.errConnectDetail', { error: err?.message || err }));
    }
  }

  closeEntry(entry, state = 'offline', { remove = false, retry = false } = {}) {
    if (!this.pool.contains(entry)) return;
    ++entry.generation;
    clearInterval(entry.pingTimer);
    clearTimeout(entry.handshakeTimer);
    clearTimeout(entry.retryTimer);
    entry.pingTimer = entry.handshakeTimer = entry.retryTimer = null;
    entry.heartbeat = null;
    const ws = entry.ws;
    entry.ws = null;
    entry.authenticated = entry.connecting = false;
    entry.notifications?.clearAll();
    entry.scopedClipboard = null;
    entry.notificationRoute = null;
    entry.scopedStatus = null; entry.scopedMedia = null; entry.scopedCall = null;
    for (const offer of entry.hostOffers?.values() || []) clearTimeout(offer.timer);
    entry.hostOffers?.clear();
    entry.state = state;
    if (ws) {
      ws.onopen = ws.onmessage = ws.onerror = ws.onclose = null;
      try { ws.close(); } catch {}
    }
    entry.fileClient?.reset(t('companion.resetDisconnected'));
    if (entry.fileClient && this.app.fileBrowser?.client === entry.fileClient) this.app.fileBrowser.clearSessionCaches?.();
    const wasSelected = entry === this.selectedEntry;
    if (remove) this.pool.remove(entry);
    if (wasSelected && !this.app.authenticated) {
      this.clearCompanionState();
      if (remove) this.sendEntryFrame(this.selectedEntry, TYPE_NOTIFICATION_ACTION, 0, encodeNotificationAction({ op: 'sync' }));
    }
    if (!remove && retry && entry.retryAllowed &&
        this.desktop.clientPrefs?.companionAutoConnect !== false) {
      const generation = entry.generation;
      const delay = Math.min(60_000, 5000 * (2 ** Math.min(entry.retryCount++, 4)));
      entry.retryTimer = setTimeout(() => {
        if (!this.pool.contains(entry) || entry.generation !== generation) return;
        entry.retryTimer = null;
        const pin = entry.target.certFingerprint?.toLowerCase();
        const target = trustedDiscoveryTargets(this.desktop).get(pin) || entry.target;
        return this.connectTarget(target, { silent: true, select: false });
      }, delay);
    }
    this.renderCompanionHub();
    this._syncTrayStatus();
  }

  disconnect(toastMsg = '', { quiet = false } = {}) {
    const pin = this.selectedEntry?.target.certFingerprint?.toLowerCase();
    if (this.desktop.enabled && pin) this.suspendedAutoPins.add(pin);
    if (this.selectedEntry) this.closeEntry(this.selectedEntry, 'offline', { remove: true });
    if (toastMsg && !quiet) this.app.showToast(toastMsg);
  }

}
