import { getActiveLocale } from './i18n.js';
import { dashboardT as t, localizeDashboard } from './desktop_dashboard_locale.js';
import { makeDashboardMarkup } from './desktop_dashboard_markup.js';
import { deviceDashboardFacts } from './desktop_dashboard_state.js';
import { renderNotificationsList } from './companion_notifications_view.js';

const SVG = 'http://www.w3.org/2000/svg';
const GLYPHS = {
  cast: 'M3 15.5V5.6A1.6 1.6 0 0 1 4.6 4h14.8A1.6 1.6 0 0 1 21 5.6v9a1.5 1.5 0 0 1-1.5 1.5h-6.9m-2.6 3.4H15m-3-3.4v3.4M3 21v-.01M3 17.5A3.5 3.5 0 0 1 6.5 21M3 14a7 7 0 0 1 7 7',
  apps: 'M5 5h10a2 2 0 0 1 2 2v10H7a2 2 0 0 1-2-2zm4 12v2a2 2 0 0 0 2 2h8a2 2 0 0 0 2-2v-8a2 2 0 0 0-2-2h-2M5 9h12',
  files: 'M3 7a2 2 0 0 1 2-2h5l2 2h7a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z',
  clipboard: 'M9 5H6a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7a2 2 0 0 0-2-2h-3M9 4a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2H9zm-1 7h8m-8 4h6',
  storage: 'M4 7h16l1 6v5a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-5zm-1 6h18m-13 3.5h.01m3.5 0h.01',
  install: 'M12 3v11m-4-4 4 4 4-4M5 15v4a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-4',
  phone: 'M5 4h3l2 5-2 2a15 15 0 0 0 5 5l2-2 5 2v3a2 2 0 0 1-2 2C10 21 3 14 3 6a2 2 0 0 1 2-2Z',
  play: 'M9 5v14l10-7z',
  pause: 'M9 5v14m6-14v14',
  bell: 'M18 8a6 6 0 0 0-12 0v5l-2 3h16l-2-3zm-8 11a2.2 2.2 0 0 0 4 0',
  battery: 'M5 7h13a2 2 0 0 1 2 2v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2zm17 3v4M6 10h7v4H6z',
  network: 'M3 8a15 15 0 0 1 18 0M6 12a10 10 0 0 1 12 0m-9 4a5 5 0 0 1 6 0m-3 4h.01',
  refresh: 'M20 5v5h-5M4 19v-5h5m10.2-4.5a7.5 7.5 0 0 0-12.6-4M4.8 14.5a7.5 7.5 0 0 0 12.6 4',
  close: 'm6 6 12 12M18 6 6 18',
};

export function setDashboardGlyph(node, name) {
  if (node.dataset.glyph === name) return;
  node.dataset.glyph = name;
  const svg = document.createElementNS(SVG, 'svg');
  svg.classList.add('dash-icon');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('aria-hidden', 'true');
  svg.setAttribute('focusable', 'false');
  const path = document.createElementNS(SVG, 'path');
  path.setAttribute('d', GLYPHS[name]);
  svg.append(path);
  node.querySelector('svg.dash-icon')?.remove();
  node.prepend(svg);
}

function node(tag, className, text) {
  const child = document.createElement(tag);
  if (className) child.className = className;
  if (text) child.textContent = text;
  return child;
}

function deviceLabel(device) {
  if (device.casting && !device.companion) return t('companion.castOnly');
  return t('companion.device' + { online: 'Online', connecting: 'Connecting', offline: 'Offline' }[device.state]);
}

function transportLabel(transport) {
  return t(transport === 'usb' ? 'deviceDash.usb' : 'deviceDash.lan');
}

export class DesktopDashboardView {
  constructor() {
    this.root = makeDashboardMarkup();
    this.ref = Object.fromEntries([...this.root.querySelectorAll('[data-ref]')].map(node => [node.dataset.ref, node]));
    for (const node of this.root.querySelectorAll('[data-icon]')) setDashboardGlyph(node, node.dataset.icon);
    this.locale = '';
    this.notifSignature = '';
    this.notifRoute = null;
  }

  render(device, devices, isCasting, modal) {
    const ref = this.ref;
    this.root.hidden = !device;
    ref.close.hidden = !modal;
    if (this.locale !== getActiveLocale()) {
      this.locale = getActiveLocale();
      localizeDashboard(this.root);
    }
    if (!device) return;
    this.updateSelector(devices, device);
    ref.deviceName.textContent = device.name || 'Android';
    ref.castLabel.textContent = t(device.casting ? 'deviceDash.returnCast' : 'workspace.castAction');
    ref.cast.hidden = !(device.casting || (device.target && !isCasting));
    ref.apps.hidden = !device.target;
    ref.connect.hidden = !device.canReconnect || device.state !== 'offline';
    ref.heroActions.hidden = ref.cast.hidden && ref.apps.hidden && ref.connect.hidden;
    let note = '';
    if (device.casting && !device.companion) note = t('deviceDash.castOnlyNote');
    else if (!device.companion) note = t('deviceDash.offlineNote');
    ref.linkNote.hidden = !note;
    ref.linkNote.textContent = note;
    this.updateLinks(device);
    this.updateFacts(device.snapshot);
    ref.panels.hidden = !device.companion;
    ref.dialer.hidden = !device.canDial;
    const media = device.companion && device.entry?.scopedMedia;
    ref.media.hidden = !media?.active;
    if (media?.active) {
      ref.mediaLabel.textContent = t(media.playing ? 'deviceDash.mediaPause' : 'deviceDash.mediaPlay');
      ref.media.title = media.title || media.appLabel || ref.mediaLabel.textContent;
      setDashboardGlyph(ref.media, media.playing ? 'pause' : 'play');
    }
    for (const key of ['files', 'storage', 'apk']) ref[key].hidden = !device.entry?.fileClient;
  }

  updateSelector(devices, device) {
    const pairs = devices.map(item => [item.key, item.name + ' · ' + deviceLabel(item)]);
    const signature = JSON.stringify(pairs);
    const { select, switch: field } = this.ref;
    field.hidden = pairs.length < 2;
    if (select.dataset.signature !== signature) {
      select.dataset.signature = signature;
      select.replaceChildren(...pairs.map(([value, text]) => new Option(text, value)));
    }
    if (select.value !== device.key) select.value = device.key;
  }

  updateLinks(device) {
    const badges = [];
    if (device.casting) badges.push([true, t('deviceDash.castLink', { via: transportLabel(device.castTransport) })]);
    if (device.companion) badges.push([true, t('deviceDash.companionLink', { via: transportLabel(device.companionTransport) })]);
    if (!badges.length) badges.push([false, deviceLabel(device)]);
    const { links } = this.ref;
    const signature = JSON.stringify(badges);
    if (links.dataset.signature === signature) return;
    links.dataset.signature = signature;
    links.replaceChildren(...badges.map(([live, text]) => {
      const badge = node('span', 'dash-link', text);
      badge.toggleAttribute('data-live', live);
      return badge;
    }));
  }

  updateFacts(snapshot) {
    const rows = deviceDashboardFacts(snapshot);
    const { facts } = this.ref;
    const signature = JSON.stringify(rows);
    facts.hidden = !rows.length;
    if (facts.dataset.signature === signature) return;
    facts.dataset.signature = signature;
    facts.replaceChildren(...rows.map(row => {
      const card = node('div', 'dash-fact'), icon = node('span'), copy = node('div');
      setDashboardGlyph(icon, row.id);
      const label = row.note ? row.label + ' · ' + row.note : row.label;
      copy.append(node('small', '', label), node('strong', '', row.value));
      card.append(icon, copy);
      return card;
    }));
  }

  notifications(lease, expanded, callbacks) {
    const { count, notifSummary, notifications, notifToggle, list } = this.ref;
    const items = lease?.notifications?.getItems() || [];
    count.hidden = !items.length;
    count.textContent = items.length ? String(items.length) : '';
    notifSummary.textContent = t(items.length ? 'deviceDash.notifReady' : 'deviceDash.notifEmpty');
    notifToggle.textContent = t(expanded ? 'deviceDash.hideNotifications' : 'deviceDash.showNotifications');
    notifications.setAttribute('aria-expanded', String(expanded));
    list.hidden = !expanded;
    if (!expanded || !lease) {
      if (list.firstChild) list.replaceChildren();
      this.notifSignature = '';
      this.notifRoute = null;
      return;
    }
    const signature = JSON.stringify([lease.notificationRoute, this.locale, items]);
    if (signature === this.notifSignature) return;
    const active = document.activeElement;
    const focused = list.contains(active);
    const draft = focused && active.matches('.companion-reply-row input') && this.notifRoute === lease.notificationRoute
      ? { key: active.closest('[data-notification-key]')?.dataset.notificationKey, value: active.value,
          start: active.selectionStart, end: active.selectionEnd } : null;
    this.notifRoute = lease.notificationRoute;
    this.notifSignature = signature;
    renderNotificationsList({
      items: items.map(item => ({ ...item, canPopout: false })),
      elements: { list },
      onDismiss: callbacks.dismiss, onCopyOtp: callbacks.copy,
      onInvokeAction: callbacks.invoke, onReply: callbacks.reply,
      emptyText: t('deviceDash.notifPermission'),
    });
    if (!focused) return;
    const card = draft && [...list.children].find(node => node.dataset.notificationKey === draft.key);
    const input = card?.querySelector('.companion-reply-row input');
    if (input) {
      input.value = draft.value;
      input.focus({ preventScroll: true });
      input.setSelectionRange(draft.start, draft.end);
    } else notifications.focus({ preventScroll: true });
  }
}
