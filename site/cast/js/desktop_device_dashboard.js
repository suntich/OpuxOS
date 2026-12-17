import { dashboardDevices, companionDashboardLease, currentDashboardDevice } from './desktop_dashboard_state.js';
import { DesktopDashboardView, setDashboardGlyph } from './desktop_dashboard_view.js';
import { trustedDiscoveryTargets } from './desktop_companion.js';
import { TYPE_CALL_ACTION, TYPE_MEDIA_ACTION, TYPE_NOTIFICATION_ACTION,
  encodeCallAction, encodeMediaAction, encodeNotificationAction } from './protocol.js';
import { dashboardT as t } from './desktop_dashboard_locale.js';

const $ = (id) => document.getElementById(id);

export class DesktopDeviceDashboard {
  constructor(hub) {
    this.hub = hub;
    this.app = hub.app;
    this.seen = new WeakSet();
    this.homeKey = '';
    this.stageKey = '';
    this.device = null;
    this.notifScope = null;
    this.notifsExpanded = false;
    this.home = $('workspaceHome');
    this.view = new DesktopDashboardView();
    this.home.prepend(this.view.root);
    this.installStyles();
    this.installStageEntry();
    this.foldLegacyDetails();
    this.bindActions();
  }

  installStyles() {
    const style = document.createElement('link');
    style.rel = 'stylesheet';
    style.href = new URL('../desktop-device-dashboard.css', import.meta.url).href;
    document.head.append(style);
  }

  installStageEntry() {
    this.dialog = document.createElement('dialog');
    this.dialog.id = 'deviceDashboardDialog';
    this.dialog.setAttribute('aria-labelledby', 'deviceDashboardHeading');
    $('stageView').append(this.dialog);
    const button = document.createElement('button');
    button.id = 'tbDeviceDashboard';
    button.type = 'button';
    button.className = 'tb-btn tb-icon-btn';
    button.setAttribute('aria-haspopup', 'dialog');
    button.hidden = true;
    setDashboardGlyph(button, 'phone');
    $('tbMoreControlsBtn').before(button);
    button.onclick = () => {
      if (!this.hub.isCastOnline || this.dialog.open) return;
      this.stageKey = '';
      this.resetNotifications();
      this.app.input.releaseAllInputs();
      this.dialog.append(this.view.root);
      this.dialog.showModal();
      this.render();
      this.view.ref.close.focus({ preventScroll: true });
    };
    this.dialog.addEventListener('close', () => {
      if (this.dialog.open) return;
      this.home.prepend(this.view.root);
      this.resetNotifications();
      this.render();
    });
    this.stageButton = button;
  }

  foldLegacyDetails() {
    const body = $('companionBody');
    const details = document.createElement('details');
    const summary = document.createElement('summary');
    details.className = 'desktop-other-devices';
    summary.textContent = t('deviceDash.allTools');
    details.append(summary);
    body.before(details);
    details.append(body);
    this.legacyDetails = details;
    this.legacyLabel = summary;
  }

  resetNotifications() {
    this.notifScope = null;
    this.notifsExpanded = false;
    this.view.notifications(null, false, {});
  }

  bindActions() {
    const ref = this.view.ref;
    ref.close.onclick = () => this.dialog.close();
    ref.select.onchange = () => {
      if (this.dialog.open) this.stageKey = ref.select.value;
      else this.homeKey = ref.select.value;
      this.render();
    };
    ref.cast.onclick = () => this.cast();
    ref.apps.onclick = () => {
      const lease = this.lease();
      if (!lease || !this.device?.target) return;
      const target = { ...this.device.target };
      this.closeStagePanel();
      if (lease.isOnline()) void this.app.standalone.openLobbyAppPicker(target);
    };
    ref.connect.onclick = () => this.reconnect();
    for (const tab of ['files', 'storage', 'apk']) {
      ref[tab].onclick = () => {
        const lease = this.lease();
        if (!lease?.client) return;
        this.closeStagePanel();
        void this.hub.openFileRoute(tab, lease);
      };
    }
    ref.clipboard.onclick = () => {
      const lease = this.lease();
      if (!lease) return;
      this.closeStagePanel();
      this.hub.openScopedClipboard(lease.entry);
    };
    ref.refresh.onclick = () => this.send(TYPE_NOTIFICATION_ACTION, encodeNotificationAction({ op: 'device_status' }));
    ref.media.onclick = () => {
      const state = this.lease()?.entry.scopedMedia;
      if (state?.active) this.send(TYPE_MEDIA_ACTION, encodeMediaAction({ op: state.playing ? 'pause' : 'play' }));
    };
    ref.dialer.onclick = () => this.openDialer();
    ref.notifications.onclick = () => {
      if (!this.lease()) return;
      this.notifsExpanded = !this.notifsExpanded;
      if (this.notifsExpanded) this.send(TYPE_NOTIFICATION_ACTION, encodeNotificationAction({ op: 'sync' }));
      this.render();
    };
  }

  closeStagePanel() {
    if (this.dialog.open) this.dialog.close();
  }

  lease() {
    return companionDashboardLease(this.hub, this.device?.entry);
  }

  send(type, payload) {
    const lease = this.lease();
    return Boolean(lease?.isOnline() && this.hub.sendEntryFrame(lease.entry, type, 0, payload));
  }

  cast() {
    if (this.device?.casting && this.hub.isCastOnline) {
      this.closeStagePanel();
      return;
    }
    if (this.hub.isCastOnline || this.app.castConnectInFlight || $('connectCastBtn')?.disabled ||
        !this.lease()?.isOnline() || !this.device?.target) return;
    const { transport, host, port, certFingerprint, adbSerial } = this.device.target;
    this.app.selectTransportMode(transport);
    this.app.explicitCertPin = certFingerprint || '';
    if (transport === 'usb') this.app.selectedAdbSerial = adbSerial;
    else $('castHostInput').value = host;
    $('castPortInput').value = String(port);
    void this.app.startCastConnection();
  }

  reconnect() {
    const entry = this.device?.entry;
    if (!entry || !this.seen.has(entry) || !this.hub.pool.contains(entry) ||
        this.hub.isOnline(entry) || entry.connecting) return;
    const target = entry.target.transport === 'usb' ? entry.target :
      trustedDiscoveryTargets(this.hub.desktop).get(entry.target.certFingerprint?.toLowerCase()) || entry.target;
    if (target.transport === 'usb' ? !target.adbSerial : !target.certFingerprint) return;
    this.homeKey = entry.key;
    void this.hub.connectTarget({ ...target }, { select: false });
  }

  openDialer() {
    const lease = this.lease();
    if (!lease || lease.entry.scopedCall?.canDial !== true) return;
    this.closeStagePanel();
    const isOnline = () => lease.isOnline() && lease.entry.scopedCall?.canDial === true;
    this.hub.openDialerModal({
      label: t('deviceDash.dialerScope', { name: lease.name }), isOnline,
      send: number => isOnline() && this.hub.sendEntryFrame(lease.entry, TYPE_CALL_ACTION, 0, encodeCallAction({ op: 'dial', number })),
    });
  }

  notifyCallbacks(lease) {
    const valid = () => this.notifsExpanded && lease?.isOnline() && this.device?.entry === lease.entry;
    const act = (key, op, extra = {}) => valid() && lease.notifications?.getItems().some(item => item.key === key) &&
      this.hub.sendEntryFrame(lease.entry, TYPE_NOTIFICATION_ACTION, 0, encodeNotificationAction({ op, key, ...extra }));
    return {
      dismiss: key => {
        if (!act(key, 'dismiss')) return;
        lease.notifications.dismissLocal(key);
        this.hub.renderCompanionHub();
        this.hub._syncTrayStatus();
      },
      copy: code => {
        if (valid()) this.app.copyText(code, t('companion.otpCopiedToast', { code }));
      },
      invoke: (key, actionIndex) => {
        if (act(key, 'invoke_action', { actionIndex })) this.app.showToast(t('companion.notifActionTriggered'));
      },
      reply: (key, replyText) => {
        if (act(key, 'reply', { replyText })) this.app.showToast(t('companion.notifReplySent'));
      },
    };
  }

  render() {
    const { devices, casting } = dashboardDevices(this.hub, this.seen, $('stagePeerName')?.textContent);
    const label = t('deviceDash.title');
    this.stageButton.hidden = !casting;
    this.stageButton.title = label;
    this.stageButton.setAttribute('aria-label', label);
    if (!casting && this.dialog.open) this.dialog.close();
    const modal = this.dialog.open;
    this.device = currentDashboardDevice(devices, modal ? this.stageKey : this.homeKey, this.hub.selectedEntry, modal);
    // Keep the card's controls and timeline on their own device. An offline
    // selection never silently hands a click or a pending reply to another phone.
    const lease = this.lease();
    const scope = lease?.notificationRoute ?? null;
    if (this.notifScope !== scope) this.notifsExpanded = false;
    this.notifScope = scope;
    this.view.render(this.device, devices, casting, modal);
    this.view.notifications(lease, this.notifsExpanded, this.notifyCallbacks(lease));
    this.legacyDetails.hidden = !devices.some(item => item.companion || item.casting);
    this.legacyLabel.textContent = t('deviceDash.allTools');
  }
}
