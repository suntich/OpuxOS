import { parseCastPort } from './endpoint.js';
import { desktopPresence } from './desktop_companion.js';
import { DesktopHeartbeat } from './desktop_heartbeat.js';
import { saveDeviceRecord } from './cast_storage.js';
import {
  TYPE_AUTH_RESULT,
  TYPE_DEVICE_STATE,
  TYPE_CLIPBOARD_PUSH,
  TYPE_INPUT_TEXT,
  TEXT_MODE_SET_CLIPBOARD_ONLY,
  TEXT_MODE_AUTO_CLIPBOARD_ONLY,
  FLAG_CLIPBOARD_IMAGE_PNG,
  TYPE_NOTIFICATION_EVENT,
  TYPE_MEDIA_STATE,
  TYPE_CALL_STATE,
  TYPE_NOTIFICATION_ACTION,
  TYPE_MEDIA_ACTION,
  TYPE_CALL_ACTION,
  TYPE_PING,
  TYPE_PONG,
  decodeAuthResult,
  decodeDeviceState,
  decodeClipboardPush,
  encodeTextEvent,
  encodeImageClipboardEvent,
  decodeNotificationEvent,
  decodeMediaState,
  decodeCallState,
  encodeNotificationAction,
  encodeMediaAction,
  encodeCallAction,
  encodePingPong,
} from './protocol.js';
import {
  createNotificationStore,
  sanitizeDialNumber,
  callSessionKey,
  shouldShowCallHud,
  resolveHandoffInfo,
} from './companion_core.js';
import { t } from './i18n.js';
import { refreshDeviceFileAccess } from './device_lobby.js';
import { validClipboardPng, MAX_CLIPBOARD_PNG } from './clipboard_image.js';
import { decodeHostFileInvitation, validatedWebLink } from './host_file_invitation.js';
import { renderBleNearbyCard, renderNotificationsList } from './companion_notifications_view.js';
import {
  renderWebCallHud,
  refreshCallDurationTick,
  renderCompanionCallBanner,
  renderCompanionMediaBox,
} from './companion_media_hud.js';

const $ = (id) => document.getElementById(id);

const NOTIF_BURST_WINDOW_MS = 1500;
const NOTIF_BURST_MAX = 3;
const PING_INTERVAL_MS = 12_000;

export class CompanionEvents {
  startCompanionHeartbeat(entry) {
    clearInterval(entry.pingTimer);
    const { generation, ws } = entry;
    const watch = this.desktop.enabled ? new DesktopHeartbeat(PING_INTERVAL_MS) : null;
    entry.heartbeat = watch;
    const ping = () => this.sendEntryFrame(entry, TYPE_PING, 0, encodePingPong(entry.pingSeq++));
    entry.pingTimer = setInterval(() => {
      if (!this.pool.contains(entry) || generation !== entry.generation || entry.ws !== ws) return;
      if (!watch) { ping(); return; }
      if (!watch.probe(ws, ping)) {
        this.app.diagnostics?.log('W', 'Companion', 'Heartbeat lost');
        this.closeEntry(entry, 'offline', { retry: true });
      }
    }, PING_INTERVAL_MS);
  }

  handleCompanionSocketFrame(frame, entry) {
    if (!this.pool.contains(entry)) return;
    if (frame.type === TYPE_AUTH_RESULT) {
      const auth = decodeAuthResult(frame.payload);
      const expected = String(entry.target.certFingerprint || '').toLowerCase();
      const reported = String(auth.certFingerprint || '').toLowerCase();
      if (!auth.ok || (expected && reported && expected !== reported)) {
        entry.retryAllowed = false;
        this.closeEntry(entry, 'failed');
        this.app.showToast(auth.ok ? t('cast.errInvalidCert') : (auth.message || t('companion.errRejected')));
        return;
      }
      if (entry.authenticated) return;
      const identity = reported || expected;
      if (identity) {
        const resolved = this.pool.resolveAuthenticatedIdentity(entry, identity);
        if (!resolved) {
          entry.retryAllowed = false;
          this.closeEntry(entry, 'failed');
          return;
        }
        if (resolved.redundant.includes(this.selectedEntry)) this.selectDevice(resolved.owner.key);
        for (const redundant of resolved.redundant) this.closeEntry(redundant, 'offline', { remove: true });
        if (resolved.owner !== entry) return;
      }
      clearTimeout(entry.handshakeTimer);
      entry.handshakeTimer = null;
      entry.authenticated = true;
      entry.notifications = createNotificationStore();
      entry.scopedClipboard = null;
      entry.notificationRoute = ++this.notificationRouteSequence;
      entry.hostOffers = new Map();
      entry.scopedStatus = null; entry.scopedMedia = null; entry.scopedCall = null;
      entry.connecting = false;
      entry.state = 'online';
      entry.retryCount = 0;
      if (auth.deviceName) entry.target.deviceName = auth.deviceName;
      if (reported) entry.target.certFingerprint = reported;
      if (entry.target.transport !== 'usb') {
        const { host, port, deviceName, certFingerprint } = entry.target;
        const token = auth.permanent && this.desktop.enabled
          ? (auth.authToken || this.desktop.getTrustedToken(certFingerprint)) : '';
        entry.retryAllowed = Boolean(token);
        saveDeviceRecord({ host, port, deviceName });
        if (auth.permanent && token && this.desktop.enabled && certFingerprint) {
          this.desktop.upsertTrustedDevice({
            host, port, displayName: deviceName || host, model: '',
            certFingerprint, authToken: auth.authToken || '', permanent: true,
            lastConnectedAtMs: Date.now(),
          }).catch(() => {});
        }
      }
      this.sendEntryFrame(entry, TYPE_NOTIFICATION_ACTION, 0, encodeNotificationAction({ op: 'sync' }));
      this.sendEntryFrame(entry, TYPE_NOTIFICATION_ACTION, 0, encodeNotificationAction({ op: 'share_ready' }));
      this.sendEntryFrame(entry, TYPE_NOTIFICATION_ACTION, 0, encodeNotificationAction({ op: 'device_status' }));
      this.startCompanionHeartbeat(entry);
      this.renderCompanionHub();
      this._syncTrayStatus();
      return;
    }
    if (!entry.authenticated) return;
    // A PONG or data frame proves this exact socket is live, even for a
    // background peer that isn't selected or while another device casts.
    entry.heartbeat?.received();
    if (entry.fileClient?.handleFrame(frame)) return;
    if (frame.type === TYPE_NOTIFICATION_EVENT) {
      // Control acknowledgements are never added to the notification timeline.
      if (frame.payload.byteLength <= 4096) {
        try {
          const event = JSON.parse(new TextDecoder().decode(frame.payload));
          if (event?.action === 'clipboard_subscription') {
            if (event.key === entry.clipboardSubscriptionKey) entry.clipboardAutoGranted = event.active === true;
            return;
          }
        } catch {}
      }
      const offer = decodeHostFileInvitation(frame.payload);
      if (offer) { this.receiveHostOffer(entry, offer); return; }
      // Avoid duplicate copies from the currently casting device.
      const duplicate = this.app.authenticated && this.app.authenticatedDeviceFingerprint &&
        this.app.authenticatedDeviceFingerprint === entry.target.certFingerprint;
      this.handleNotificationFrame(frame.payload, entry, !duplicate);
      return;
    }
    if (frame.type === TYPE_CLIPBOARD_PUSH) {
      try {
        const clip = decodeClipboardPush(frame.payload, frame.flags);
        const revision = (entry.clipboardRevision || 0) + 1;
        entry.clipboardRevision = revision;
        // Retain only the latest bounded text value per connection; no
        // background socket can automatically write the system clipboard.
        if (!clip.isImage && typeof clip.text === 'string' && clip.text.length <= 256 * 1024) {
          entry.scopedClipboard = { generation: entry.generation, revision, text: clip.text };
        } else if (clip.isImage && validClipboardPng(clip.pngData)) {
          entry.scopedClipboard = { generation: entry.generation, revision, png: clip.pngData.slice() };
        }
      } catch {}
      return;
    }
    // Management snapshots belong to their own companion connection, not the cast owner.
    if (frame.type === TYPE_DEVICE_STATE) {
      try { entry.scopedStatus = decodeDeviceState(frame.payload); } catch { return; }
      if (entry === this.selectedEntry && !this.app.authenticated) this.handleDeviceState(entry.scopedStatus);
      else this.renderCompanionHub();
      return;
    }
    if (frame.type === TYPE_MEDIA_STATE) {
      try { entry.scopedMedia = decodeMediaState(frame.payload); } catch { return; }
      if (entry === this.selectedEntry && !this.app.authenticated) this.handleMediaStateFrame(frame.payload);
      else this.renderCompanionHub();
      return;
    }
    // Dashboard capabilities stay on their receiving Companion connection.
    if (this.desktop.enabled && frame.type === TYPE_CALL_STATE) {
      try { entry.scopedCall = decodeCallState(frame.payload); } catch { return; }
      if (entry !== this.selectedEntry || this.app.authenticated) this.deviceDashboard?.render();
    }
    // Calls retain one explicitly selected owner.
    if (entry !== this.selectedEntry || this.app.authenticated) return;
    switch (frame.type) {
      case TYPE_DEVICE_STATE: this.handleDeviceState(decodeDeviceState(frame.payload)); break;
      case TYPE_MEDIA_STATE: this.handleMediaStateFrame(frame.payload); break;
      case TYPE_CALL_STATE: this.handleCallStateFrame(frame.payload); break;
      case TYPE_PONG: break;
      default: break;
    }
  }

  scopedClipboardRoute(entry = this.selectedEntry) {
    if (!entry || !this.isOnline(entry)) return null;
    const generation = entry.generation;
    const valid = () => this.pool.contains(entry) && this.isOnline(entry) && entry.generation === generation;
    let subscriptionKey = null;
    return {
      name: entry.target.deviceName || entry.target.host,
      valid,
      revision: () => valid() ? entry.clipboardRevision || 0 : -1,
      subscribe: () => {
        if (!valid()) return false;
        entry.scopedClipboard = null;
        subscriptionKey = crypto.randomUUID(); entry.clipboardSubscriptionKey = subscriptionKey; entry.clipboardAutoGranted = null;
        return this.sendEntryFrame(entry, TYPE_NOTIFICATION_ACTION, 0, encodeNotificationAction({ op: 'clipboard_subscribe', key: subscriptionKey }));
      },
      granted: () => valid() && entry.clipboardSubscriptionKey === subscriptionKey ? entry.clipboardAutoGranted : false,
      unsubscribe: () => {
        if (!valid() || !subscriptionKey || entry.clipboardSubscriptionKey !== subscriptionKey) return false;
        const key = subscriptionKey; subscriptionKey = null; entry.clipboardSubscriptionKey = null; entry.clipboardAutoGranted = false;
        return this.sendEntryFrame(entry, TYPE_NOTIFICATION_ACTION, 0, encodeNotificationAction({ op: 'clipboard_unsubscribe', key }));
      },
      refresh: () => {
        if (!valid()) return false;
        entry.scopedClipboard = null;
        return this.sendEntryFrame(entry, TYPE_NOTIFICATION_ACTION, 0, encodeNotificationAction({ op: 'clipboard_sync' }));
      },
      openLink: raw => {
        const url = validatedWebLink(raw);
        return !!url && valid() && this.sendEntryFrame(entry, TYPE_NOTIFICATION_ACTION, 0, encodeNotificationAction({ op: 'share_open_link', replyText: url }));
      },
      read: () => valid() && entry.scopedClipboard?.generation === generation ? entry.scopedClipboard.text ?? null : null,
      readImage: () => valid() && entry.scopedClipboard?.generation === generation ? entry.scopedClipboard.png ?? null : null,
      sendImage: png => valid() && validClipboardPng(png) &&
        this.sendEntryFrame(entry, TYPE_INPUT_TEXT, FLAG_CLIPBOARD_IMAGE_PNG,
          encodeImageClipboardEvent(TEXT_MODE_SET_CLIPBOARD_ONLY, this.clipboardSequence++, png)),
      send: (text, automatic = false) => valid() && (!automatic || entry.clipboardSubscriptionKey === subscriptionKey && entry.clipboardAutoGranted === true) && typeof text === 'string' && !!text &&
        new TextEncoder().encode(text).length <= 256 * 1024 &&
        this.sendEntryFrame(entry, TYPE_INPUT_TEXT, 0,
          encodeTextEvent(automatic ? TEXT_MODE_AUTO_CLIPBOARD_ONLY : TEXT_MODE_SET_CLIPBOARD_ONLY, this.clipboardSequence++, text)),
    };
  }

  openScopedClipboard(entry = this.selectedEntry) {
    const route = this.scopedClipboardRoute(entry);
    if (!route) { this.app.showToast(t('fm.notConnectedBanner')); return; }
    const dialog = $('companionClipboardDialog');
    if (!dialog) return;
    this.stopScopedClipboardAuto?.();
    $('companionClipboardName').textContent = route.name;
    const text = $('companionClipboardText');
    let auto = $('companionClipboardAuto');
    if (!auto) {
      auto = document.createElement('button'); auto.id = 'companionClipboardAuto'; auto.type = 'button'; auto.className = 'btn';
      $('companionClipboardSend').after(auto);
    }
    let timer = null, active = false, starting = false, polling = false, localSeen = null, remoteRevision = -1, epoch = 0;
    const canSync = () => active && dialog.open && route.valid() && !this.app.authenticated && document.hasFocus();
    const stop = () => {
      epoch++; starting = false;
      if (active) route.unsubscribe();
      active = false; clearInterval(timer); timer = null; auto.textContent = t('companion.autoClipboard');
      window.removeEventListener('blur', stop);
    };
    this.stopScopedClipboardAuto = stop;
    const readLocal = async () => {
      if (this.desktop?.enabled) return await this.desktop.invoke('read_clipboard_text');
      // Do not repeatedly show browser clipboard permission prompts.
      if (!navigator.clipboard?.readText || !navigator.permissions?.query) throw new Error('Clipboard permission unavailable');
      const permission = await navigator.permissions.query({name:'clipboard-read'});
      if (permission.state !== 'granted') throw new Error('Clipboard read permission required');
      return await navigator.clipboard.readText();
    };
    const poll = async () => {
      if (!canSync()) { stop(); return; }
      if (route.granted() === false) { stop(); return; }
      if (route.granted() !== true) return;
      if (polling) return; polling = true;
      const generation = epoch;
      try {
        const local = await readLocal();
        if (!canSync() || generation !== epoch || route.granted() !== true) return;
        const remote = route.read();
        const revision = route.revision();
        if (local && local !== localSeen) {
          if (route.send(local, true)) { localSeen = local; remoteRevision = revision; }
          return;
        }
        localSeen = local;
        if (revision !== remoteRevision) {
          remoteRevision = revision;
          if (!remote) return;
          if (remote !== local) {
            const written = this.desktop?.enabled ? await this.desktop.writeClipboardText(remote) : (await navigator.clipboard.writeText(remote), true);
            if (written && canSync() && generation === epoch) localSeen = remote;
          }
        }
      } catch { if (generation === epoch) { stop(); this.app.showToast(t('companion.autoClipboardUnavailable')); } }
      finally { polling = false; }
    };
    stop();
    auto.onclick = async () => {
      if (active || starting) { stop(); return; }
      if (this.app.authenticated || !route.valid() || !document.hasFocus()) return;
      starting = true;
      const generation = ++epoch;
      let initial;
      try { initial = await readLocal(); } catch {
        if (generation === epoch) { stop(); this.app.showToast(t('companion.autoClipboardUnavailable')); }
        return;
      }
      if (generation !== epoch) return;
      starting = false;
      if (!dialog.open || !route.valid() || this.app.authenticated || !document.hasFocus()) return;
      localSeen = initial; remoteRevision = route.revision();
      if (!route.subscribe()) return;
      active = true; auto.textContent = t('companion.stopAutoClipboard');
      window.addEventListener('blur', stop);
      timer = setInterval(() => void poll(), 1000);
    };
    let openLink = $('companionClipboardOpenLink');
    if (!openLink) {
      openLink = document.createElement('button'); openLink.id = 'companionClipboardOpenLink'; openLink.type = 'button'; openLink.className = 'btn';
      $('companionClipboardSend').after(openLink);
    }
    openLink.textContent = t('companion.openLinkOnHost');
    openLink.onclick = () => {
      const url = validatedWebLink(text.value.trim());
      if (!url || !route.valid()) { this.app.showToast(t('companion.invalidLink')); return; }
      if (window.confirm(`${route.name}\n${url}`) && route.openLink(url)) this.app.showToast(t('companion.clipboardSent'));
    };
    route.refresh();
    text.value = route.read() ?? '';
    $('companionClipboardReceive').onclick = () => {
      const value = route.read();
      if (value === null) { this.app.showToast(t('companion.clipboardEmpty')); return; }
      text.value = value;
      this.app.copyText(value, t('cast.clipboardCopiedToast'));
    };
    $('companionClipboardSend').onclick = () => {
      if (!route.send(text.value)) { this.app.showToast(t('companion.clipboardEmpty')); return; }
      this.app.showToast(t('companion.clipboardSent'));
    };
    $('companionClipboardReceiveImage').onclick = async () => {
      const png = route.readImage();
      if (!png) { this.app.showToast(t('companion.clipboardEmpty')); return; }
      try {
        if (this.desktop?.enabled && this.desktop.writeClipboardImagePng &&
            await this.desktop.writeClipboardImagePng(png)) return;
        if (!route.valid() || typeof ClipboardItem === 'undefined' || !navigator.clipboard?.write) throw new Error();
        await navigator.clipboard.write([new ClipboardItem({'image/png':new Blob([png],{type:'image/png'})})]);
      } catch { this.app.showToast(t('cast.clipboardImgUnsupportedToast')); }
    };
    const imageInput = $('companionClipboardImageInput');
    $('companionClipboardSendImage').onclick = () => { if (route.valid()) imageInput.click(); };
    imageInput.onchange = async () => {
      const file = imageInput.files?.[0];
      imageInput.value = '';
      try {
        if (!file || file.size > MAX_CLIPBOARD_PNG || !dialog.open || !route.valid()) throw new Error();
        const png = new Uint8Array(await file.arrayBuffer());
        if (!dialog.open || !route.sendImage(png)) throw new Error();
        this.app.showToast(t('companion.clipboardSent'));
      } catch { this.app.showToast(t('companion.clipboardImageInvalid')); }
    };
    $('companionClipboardClose').onclick = () => dialog.close();
    dialog.onclose = () => {
      stop(); auto.onclick = null;
      if (this.stopScopedClipboardAuto === stop) this.stopScopedClipboardAuto = null;
      text.value = '';
      $('companionClipboardReceive').onclick = null;
      $('companionClipboardSend').onclick = null;
      openLink.onclick = null;
      $('companionClipboardReceiveImage').onclick = null;
      $('companionClipboardSendImage').onclick = null;
      imageInput.onchange = null;
      imageInput.value = '';
    };
    this.app.input?.releaseAllInputs?.();
    if (!dialog.open) dialog.showModal();
  }

  _consumeNativeNotifBudget() {
    const now = Date.now();
    this.recentNativeNotifTimes = this.recentNativeNotifTimes.filter((ts) => (now - ts) < NOTIF_BURST_WINDOW_MS);
    if (this.recentNativeNotifTimes.length >= NOTIF_BURST_MAX) {
      return false;
    }
    this.recentNativeNotifTimes.push(now);
    return true;
  }

  // ==================== SHARED DOWNLINK HANDLERS (DESKTOP CAST + COMPANION) ====================

  handleDeviceState(state) {
    this.peerDeviceState = state;
    this.handoff = resolveHandoffInfo(state);
    this.renderCompanionHub();
  }

  handleNotificationFrame(payload, entry = null, deliverNative = true) {
    let evt;
    try {
      evt = decodeNotificationEvent(payload);
    } catch {
      return;
    }
    const store = entry ? entry.notifications : this.castNotifications;
    if (!store) return;
    const sourceName = entry ? (entry.target.deviceName || entry.target.host) : this.activePeerName;
    const sourceId = entry ? entry.notificationRoute : this.castNotificationRoute;
    const { added } = store.applyEvent(evt);
    if (deliverNative && evt.action === 'posted' && added.length > 0 && this.desktop.enabled && this.app.sessionRole !== 'standalone_app') {
      for (const item of added.slice(0, NOTIF_BURST_MAX)) {
        if (!this._consumeNativeNotifBudget()) break;
        void this.desktop.sendNativeNotification({
          title: item.title || item.appLabel || t('companion.nativeNotifTitle'),
          body: item.otpCode ? t('companion.nativeNotifOtpBody', { code: item.otpCode, text: item.text }) : item.text,
          appLabel: sourceName + ' · ' + (item.appLabel || item.pkg || 'OpalDesk'),
          tag: JSON.stringify([sourceId, item.key]),
        });
      }
    }
    this.renderCompanionHub();
    this._syncTrayStatus();
  }

  handleMediaStateFrame(payload) {
    try {
      this.mediaState = decodeMediaState(payload);
    } catch {
      return;
    }
    this.renderCompanionHub();
  }

  handleCallStateFrame(payload) {
    let state;
    try {
      state = decodeCallState(payload);
    } catch {
      return;
    }
    this.callState = state;
    if (!state.isActive) {
      this.dismissedCallKey = '';
      clearInterval(this.callTimer);
      this.callTimer = null;
    } else if (state.state === 'offhook' && !this.callTimer) {
      this.callTimer = setInterval(() => refreshCallDurationTick(this.callState), 1000);
    }
    this.syncCallHudDisplay();
    this.renderCompanionHub();
    this._syncTrayStatus();
  }

  clearCompanionState() {
    this.mediaState = null;
    this.callState = null;
    this.handoff = null;
    this.peerDeviceState = null;
    this.dismissedCallKey = '';
    clearInterval(this.callTimer);
    this.callTimer = null;
    this.syncCallHudDisplay();
  }

  // ==================== ACTIONS ====================

  sendMediaAction(op, positionMs = null) {
    this.sendControlFrame(TYPE_MEDIA_ACTION, 0, encodeMediaAction({ op, positionMs }));
  }

  dismissNotification(key) {
    this.sendNotificationForKey(key, 'dismiss');
  }

  clearAllNotifications() {
    // Clear only the explicitly displayed, live sources. No fallback route.
    for (const source of this.notificationSources()) {
      if (source.send(encodeNotificationAction({ op: 'clear_all' })) !== false) source.store.clearLocal();
    }
    this.renderCompanionHub();
    this._syncTrayStatus();
  }

  invokeNotificationAction(key, actionIndex) {
    if (this.sendNotificationForKey(key, 'invoke_action', { actionIndex })) {
      this.app.showToast(t('companion.notifActionTriggered'));
    }
  }

  replyToNotification(key, text) {
    const clean = String(text || '').trim();
    if (!clean) return;
    if (this.sendNotificationForKey(key, 'reply', { replyText: clean })) {
      this.app.showToast(t('companion.notifReplySent'));
    }
  }

  handleCallHudAction(action) {
    const op = String(action?.op || '');
    if (op === 'dismiss_hud') {
      this.dismissedCallKey = callSessionKey(this.callState);
      this.syncCallHudDisplay();
      return;
    }
    if (!op) return;
    this.sendControlFrame(
      TYPE_CALL_ACTION,
      0,
      encodeCallAction({ op, number: action.number || null, smsText: action.smsText || null })
    );
  }

  // ==================== CALL HUD DISPLAY ====================

  syncCallHudDisplay() {
    const show = shouldShowCallHud(this.callState, this.dismissedCallKey);
    if (this.desktop.enabled) {
      if (show) {
        void this.desktop.updateCallHudState(this.callState).catch(() => {});
      } else {
        void this.desktop.hideCallHud().catch(() => {});
      }
      if ($('webCallHud')) $('webCallHud').hidden = true;
      return;
    }
    renderWebCallHud(this.callState, show);
  }

  // ==================== T9 QUICK DIALER ====================

  openDialerModal(scope = null) {
    if (!(scope ? scope.isOnline() : this.hasControlChannel())) {
      this.app.showToast(t('companion.dialerNeedConnect'));
      return;
    }
    if ($('dialerModalOverlay')) {
      if (scope || this.dialerScope) $('dialerNumberInput').value = '';
      this.dialerScope = scope;
      const label = $('dialerDeviceScope');
      if (label) { label.hidden = !scope; label.textContent = scope?.label || ''; }
      $('dialerModalOverlay').hidden = false;
      $('dialerNumberInput')?.focus();
    }
  }

  closeDialerModal() {
    if (this.dialerScope && $('dialerNumberInput')) $('dialerNumberInput').value = '';
    this.dialerScope = null;
    if ($('dialerModalOverlay')) $('dialerModalOverlay').hidden = true;
  }

  submitDialerCall() {
    const num = sanitizeDialNumber($('dialerNumberInput')?.value || '');
    if (!num) {
      this.app.showToast(t('companion.dialerNeedNumber'));
      return;
    }
    if (this.dialerScope) {
      if (!this.dialerScope.send(num)) {
        this.closeDialerModal();
        this.app.showToast(t('companion.dialerNeedConnect'));
        return;
      }
    } else this.sendControlFrame(TYPE_CALL_ACTION, 0, encodeCallAction({ op: 'dial', number: num }));
    this.app.showToast(t('companion.dialerSentToast', { number: num }));
    this.closeDialerModal();
  }

  // ==================== BLE NEARBY & INSTANT HOTSPOT ====================

  async refreshBleNearby(showToast = false) {
    const card = $('bleNearbyCard');
    if (!this.desktop.enabled || !card) return;
    try {
      const res = await this.desktop.scanBleNearby();
      this.bleSupported = Boolean(res?.supported);
      this.bleDevices = Array.isArray(res?.devices) ? res.devices : [];
      this.bleNote = String(res?.note || '');
      this.renderBleNearbyCard();
      if (showToast) {
        this.app.showToast(
          this.bleDevices.length
            ? t('companion.bleFoundToast', { count: this.bleDevices.length })
            : (this.bleNote || t('companion.bleNotFoundToast'))
        );
      }
    } catch {
      this.renderBleNearbyCard();
    }
  }

  renderBleNearbyCard() {
    renderBleNearbyCard({
      desktopEnabled: this.desktop.enabled,
      bleSupported: this.bleSupported,
      bleDevices: this.bleDevices,
      bleNote: this.bleNote,
      bleBusyAddress: this.bleBusyAddress,
      trustedDevices: this.desktop.trustedDevices,
      onTriggerHotspot: (dev, trustedMatch) => void this.triggerHotspotForBleDevice(dev, trustedMatch),
    });
  }

  async triggerHotspotForBleDevice(bleDev, trustedDev) {
    this.bleBusyAddress = bleDev.address;
    this.renderBleNearbyCard();
    try {
      const res = await this.desktop.triggerBleHotspot({
        address: bleDev.address,
        certFingerprintPrefix: bleDev.certFingerprintPrefix,
        clientId: this.app.clientId,
        authToken: trustedDev.authToken,
      });
      this.app.showToast(res?.message || t('companion.bleWakeSentToast'));
    } catch (err) {
      this.app.showToast(t('companion.bleWakeFailToast', { error: err?.message || err }));
    } finally {
      this.bleBusyAddress = '';
      this.renderBleNearbyCard();
    }
  }

  // ==================== DEEP LINK HANDLER (opaldesk://) ====================

  handleDeepLinkUrl(rawUrl) {
    try {
      const u = new URL(rawUrl);
      if (u.protocol !== 'opaldesk:') return;
      const host = u.searchParams.get('host') || '';
      const port = parseCastPort(u.searchParams.get('port') ?? undefined);
      if (port === null) return this.app.showToast(t('cast.errInvalidPort'));
      const pkg = u.searchParams.get('pkg') || '';
      const cls = u.searchParams.get('cls') || '';
      const label = u.searchParams.get('appLabel') || pkg;
      const userId = Math.max(0, Math.round(Number(u.searchParams.get('userId') || 0)));
      const profileType = u.searchParams.get('profileType') || '';
      const deviceKey = u.searchParams.get('deviceKey') || `${host}:${port}`;
      const deviceName = u.searchParams.get('deviceName') || host;
      const fp = u.searchParams.get('fp') || '';
      const transport = u.searchParams.get('transport') || 'wifi';
      if (pkg && (host || transport === 'usb')) {
        void this.app.standalone.requestLaunchStandaloneApp(
          { pkg, cls, label, userId, profileType },
          { host, port, transport, deviceKey, deviceName, certFingerprint: fp }
        );
      }
    } catch {
      // Ignore malformed deep links
    }
  }

  // ==================== LOBBY COMPANION HUB RENDERER ====================

  renderCompanionHub(overrideState = '') {
    refreshDeviceFileAccess();
    this.renderHostOffers();
    this.renderScopedDeviceTools();
    if (this.app.fileBrowser?.syncDeviceWindows) this.app.fileBrowser.syncDeviceWindows(this.fileRoutes());
    const card = $('companionHubCard');
    if (!card) return;
    const presence = this.desktop.enabled ? desktopPresence(this) : null;
    const online = this.hasControlChannel();
    const connecting = overrideState === 'connecting' || Boolean(this.selectedEntry?.connecting);
    const selector = $('companionDeviceSelect');
    if (selector) {
      const entries = this.pool.list();
      selector.hidden = entries.length === 0;
      selector.replaceChildren(...entries.map(entry => {
        const option = document.createElement('option');
        option.value = entry.key;
        const live = presence ? presence.live.includes(entry) : entry.state === 'online';
        const casting = presence?.castPin && presence.castPin === entry.target.certFingerprint?.toLowerCase();
        const label = live ? 'companion.deviceOnline' : entry.connecting ? 'companion.deviceConnecting' :
          casting ? 'companion.castOnly' : 'companion.deviceOffline';
        option.textContent = (entry.target.deviceName || entry.target.host) + ' · ' + t(label);
        return option;
      }));
      selector.value = this.selectedEntry?.key || '';
    }

    const statusPill = $('companionStatusPill');
    if (statusPill) {
      if (presence?.casting ?? this.app.authenticated) {
        statusPill.textContent = t('companion.statusCasting', { name: this.activePeerName });
        statusPill.className = 'status-pill ok';
      } else if (this.isCompanionOnline) {
        const batt = this.peerDeviceState?.batteryPct >= 0 ? ` · ${this.peerDeviceState.batteryPct}%` : '';
        statusPill.textContent = t('companion.statusOnline', { name: presence?.name ?? this.activePeerName, batt });
        statusPill.className = 'status-pill ok';
      } else if (connecting) {
        statusPill.textContent = t('companion.statusConnecting');
        statusPill.className = 'status-pill warn';
      } else if (presence?.live.length) {
        statusPill.textContent = t('companion.otherOnline', { count: presence.live.length });
        statusPill.className = 'status-pill';
      } else {
        statusPill.textContent = t('companion.statusIdle');
        statusPill.className = 'status-pill';
      }
    }

    if ($('companionConnectBtn')) $('companionConnectBtn').hidden = false;
    if ($('companionDisconnectBtn')) $('companionDisconnectBtn').hidden = !this.selectedEntry;
    const anyOnline = presence?.connected ?? (online || this.pool.list().some(entry => this.isOnline(entry)));
    if ($('companionBody')) $('companionBody').hidden = !anyOnline;
    this.deviceDashboard?.render();
    const filesAvailable = presence ? Boolean(this.getFileRoute(true)) : online;
    for (const id of ['companionFilesBtn', 'companionStorageBtn', 'companionApkBtn']) {
      if ($(id)) $(id).disabled = !filesAvailable;
    }
    if ($('companionDialerBtn')) $('companionDialerBtn').disabled = !online;
    if ($('companionClipboardOwner')) $('companionClipboardOwner').textContent = online ?
      (this.app.authenticated ? t('companion.clipboardOwner', { name: this.activePeerName }) : t('companion.clipboardManual')) : '';
    if ($('companionClipboardBtn')) $('companionClipboardBtn').disabled = !this.isOnline(this.selectedEntry);
    if (!anyOnline) return;

    // 1. Handoff card
    const handoffWrap = $('companionHandoffRow');
    if (handoffWrap) {
      handoffWrap.hidden = !this.handoff;
      if (this.handoff && $('companionHandoffApp')) {
        $('companionHandoffApp').textContent = this.handoff.label;
      }
    }

    // 2. OTP quick copy bar
    const otp = this.notifications.getLatestOtp();
    const otpBar = $('companionOtpBar');
    if (otpBar) {
      otpBar.hidden = !otp;
      if (otp) {
        if ($('companionOtpCode')) $('companionOtpCode').textContent = otp.code;
        if ($('companionOtpFrom')) $('companionOtpFrom').textContent = otp.appLabel;
      }
    }

    // 3. Live Call banner
    const callBanner = $('companionCallBanner');
    if (callBanner) {
      const activeCall = this.callState?.isActive;
      callBanner.hidden = !activeCall;
      if (activeCall) {
        renderCompanionCallBanner(callBanner, this.callState, (act) => this.handleCallHudAction(act));
      }
    }

    // 4. Media remote
    renderCompanionMediaBox(this.mediaState);

    // 5. Notifications list
    renderNotificationsList({
      items: this.aggregateNotifications(),
      onDismiss: (key) => this.dismissNotification(key),
      onCopyOtp: (code) => this.app.copyText(code, t('companion.otpCopiedToast', { code })),
      onInvokeAction: (key, idx) => this.invokeNotificationAction(key, idx),
      onPopoutApp: (pkg, label, key) => {
        if (this.notificationRoute(key)?.source.owner) this.app.launchPopoutByPackage(pkg, label);
      },
      onReply: (key, text) => this.replyToNotification(key, text),
    });
  }

  _syncTrayStatus() {
    if (!this.desktop.enabled || this.app.sessionRole === 'standalone_app') return;
    const presence = desktopPresence(this);
    void this.desktop.updateTrayStatus({
      connected: presence.connected,
      deviceName: presence.name,
      unreadCount: this.aggregateNotifications().length,
      callActive: Boolean(this.callState?.isActive),
    });
  }
}
