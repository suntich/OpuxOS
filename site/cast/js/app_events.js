import { observeReceiverPixelRatio } from './cast_receiver_density.js';
import { bindTargetFps } from './frame_rate.js';
import { invalidateNativeTrayLanguage } from './native_tray_language.js';
import { castInputPort } from './endpoint.js';
import { buildTrustPageUrl } from './activation_client.js';
import { getLanguagePref, setLanguagePref, setLanguagePriority, t } from './i18n.js';
import { mountLanguageCenter } from './language_center.js';
import {
  resolveSelectedBitrateConfig,
  saveCodecPref,
  saveUsbTetherBetaPref,
  STORAGE_DEVICES,
  STORAGE_THEME,
  syncBitrateInputsUi,
} from './cast_storage.js';
import {
  applyLiveResizeConfig,
  refreshDesktopUsbPanel,
  refreshDesktopUsbTetherPanel,
  renderDesktopMdnsDevices,
  renderDesktopUsbTetherDevices,
  resolveTofuModal,
  saveCustomAdbPath,
  startCastConnection,
  syncDesktopUsbTetherUi,
} from './cast_session_transport.js';
import { bindStageAndGlobalEvents, renderRecentDevices, syncFullscreenUi } from './cast_toolbar_ui.js';
import { bindActivationEvents, startActivationConnection } from './lan_activation_controller.js';

const $ = (id) => document.getElementById(id);

export class CastAppEvents {
  bindUiEvents() {
    const langSel = $('langSelect');
    if (langSel) {
      langSel.value = getLanguagePref();
      mountLanguageCenter(langSel, (language) => {
        if (this.desktop.enabled) void this.desktop.updateClientPrefs({ language })
          .then(() => { if (!this.isStandaloneSession) void invalidateNativeTrayLanguage(this.desktop); });
      });
      langSel.addEventListener('change', (e) => {
        setLanguagePref(e.target.value, { persist: true });
        try { setLanguagePriority(e.target.value === 'system' ? [] : [e.target.value]); }
        catch { /* Keep the legacy selector usable if browser storage is restricted. */ }
        if (this.desktop.enabled) void this.desktop.updateClientPrefs({ language: getLanguagePref() })
          .then(() => { if (!this.isStandaloneSession) void invalidateNativeTrayLanguage(this.desktop); });
      });
    }
    $('themeToggleBtn').addEventListener('click', () => {
      const next = document.documentElement.getAttribute('data-theme') === 'prism-pulse' ? 'pure-frost' : 'prism-pulse';
      document.documentElement.setAttribute('data-theme', next);
      try { localStorage.setItem(STORAGE_THEME, next); } catch {}
    });
    $('tabCastBtn').addEventListener('click', () => this.selectLobbyTab('cast'));
    $('tabActivateBtn').addEventListener('click', () => this.selectLobbyTab('activate'));
    $('tabLogsBtn')?.addEventListener('click', () => this.selectLobbyTab('logs'));
    $('tabSettingsBtn')?.addEventListener('click', () => this.selectLobbyTab('settings'));
    this.diagnostics.bindEvents();
    this.standalone.bindEvents();
    this.fileBrowser.bindEvents();
    this.companion.bindEvents();
    $('hideToTrayCheck')?.addEventListener('change', (e) => this.persistCastPrefs({ hideToTrayOnClose: Boolean(e.target.checked) }));
    $('modeWifiBtn').addEventListener('click', () => this.selectTransportMode('wifi'));
    $('modeUsbBtn').addEventListener('click', () => this.selectTransportMode('usb'));
    $('copyAdbForwardBtn').addEventListener('click', () => {
      const port = castInputPort($('castPortInput'));
      if (port === null) return this.showToast(t('cast.errInvalidPort'));
      this.copyText(`adb forward tcp:${port} localabstract:opaldesk_stream`, t('cast.copyForwardToast'));
    });
    $('castPortInput').addEventListener('input', () => this.updateUsbForwardHint());
    const connectOnEnter = (e) => {
      if (e.key === 'Enter' && !$('connectCastBtn')?.disabled) { e.preventDefault(); this.startCastConnection(); }
    };
    $('castHostInput')?.addEventListener('keydown', connectOnEnter);
    $('castPortInput')?.addEventListener('keydown', connectOnEnter);
    $('castCodecSelect')?.addEventListener('change', (e) => { saveCodecPref(e.target.value); this.persistCastPrefs({ preferredCodec: e.target.value }); });
    bindTargetFps($('castFpsSelect'), targetFps => this.persistCastPrefs({ targetFps }));
    bindTargetFps($('liveFpsSelect'), () => this.applyLiveResizeConfig({ fpsOnly: true }));
    $('castBitrateSelect')?.addEventListener('change', () => {
      this.syncBitrateInputsUi('cast');
      const cfg = this.resolveSelectedBitrateConfig('castBitrateSelect', 'castCustomBitrateInput', { notifyOnClamp: true });
      this.bitrateMode = cfg.mode;
      this.persistCastPrefs({ bitrateMode: cfg.mode, bitrateKbps: cfg.bitrateKbps });
    });
    $('castCustomBitrateInput')?.addEventListener('change', () => {
      const cfg = this.resolveSelectedBitrateConfig('castBitrateSelect', 'castCustomBitrateInput', { notifyOnClamp: true });
      this.bitrateMode = cfg.mode;
      this.syncBitrateInputsUi('both');
      this.persistCastPrefs({ bitrateMode: cfg.mode, bitrateKbps: cfg.bitrateKbps });
    });
    $('liveBitrateSelect')?.addEventListener('change', () => {
      this.syncBitrateInputsUi('live');
      if (this.authenticated) this.applyLiveResizeConfig({ bitrateOnly: true });
    });
    $('liveCustomBitrateInput')?.addEventListener('change', () => {
      this.resolveSelectedBitrateConfig('liveBitrateSelect', 'liveCustomBitrateInput', { notifyOnClamp: true });
      this.syncBitrateInputsUi('both');
      if (this.authenticated) this.applyLiveResizeConfig({ bitrateOnly: true });
    });
    $('castAudioCheck')?.addEventListener('change', (e) => this.persistCastPrefs({ audioEnabled: Boolean(e.target.checked) }));
    $('connectCastBtn').addEventListener('click', () => this.startCastConnection());
    $('openCastTrustBtn').addEventListener('click', () => {
      const port = castInputPort($('castPortInput'));
      if (port === null) return this.showToast(t('cast.errInvalidPort'));
      this.openTrustPopup($('castHostInput').value.trim(), port);
    });
    $('clearRecentBtn').addEventListener('click', async () => {
      try { localStorage.removeItem(STORAGE_DEVICES); } catch {}
      if (this.desktop.enabled) {
        for (const dev of [...this.desktop.trustedDevices]) {
          try { await this.desktop.revokeTrustedDevice(dev.id); } catch {}
        }
      }
      this.renderRecentDevices();
    });
    $('refreshMdnsBtn')?.addEventListener('click', async () => {
      if (!this.desktop.enabled) return;
      renderDesktopMdnsDevices(this, await this.desktop.pollMdnsDevices(true));
      this.showToast(t('cast.mdnsRefreshedToast'));
    });
    $('scanAdbDevicesBtn')?.addEventListener('click', () => refreshDesktopUsbPanel(this));
    $('usbTetherBetaCheck')?.addEventListener('change', (e) => {
      if (!this.desktop.enabled) return;
      this.usbTetherBetaEnabled = Boolean(e.target.checked);
      saveUsbTetherBetaPref(this.usbTetherBetaEnabled);
      syncDesktopUsbTetherUi(this);
      if (this.usbTetherBetaEnabled) refreshDesktopUsbTetherPanel(this);
      else { this.desktop.usbTetherDevices = []; renderDesktopUsbTetherDevices(this, []); }
    });
    $('scanUsbTetherBtn')?.addEventListener('click', () => refreshDesktopUsbTetherPanel(this, true));
    $('customAdbPathInput')?.addEventListener('input', () => { this.customAdbPathDirty = true; });
    $('customAdbPathInput')?.addEventListener('keydown', async (e) => {
      if (e.key !== 'Enter' || !this.desktop.enabled) return;
      e.preventDefault();
      await saveCustomAdbPath(this, { customPath: $('customAdbPathInput').value });
      await refreshDesktopUsbPanel(this);
    });
    $('saveAdbPathBtn')?.addEventListener('click', async () => {
      if (!this.desktop.enabled) return;
      await saveCustomAdbPath(this, { customPath: $('customAdbPathInput').value });
      await refreshDesktopUsbPanel(this);
    });
    $('clearAdbPathBtn')?.addEventListener('click', async () => {
      if (!this.desktop.enabled) return;
      await saveCustomAdbPath(this, { customPath: '' });
      await refreshDesktopUsbPanel(this);
    });
    $('tofuApproveBtn')?.addEventListener('click', () => resolveTofuModal(this, true));
    $('tofuRejectBtn')?.addEventListener('click', () => resolveTofuModal(this, false));

    bindActivationEvents(this);
    bindStageAndGlobalEvents(this);
  }

  updateUsbForwardHint() {
    const port = castInputPort($('castPortInput'));
    if (port === null) {
      if ($('usbForwardCode')) $('usbForwardCode').textContent = '';
      if ($('usbForwardHint')) $('usbForwardHint').textContent = t('cast.errInvalidPort');
      return;
    }
    if ($('usbForwardCode')) $('usbForwardCode').textContent = `adb forward tcp:${port} localabstract:opaldesk_stream`;
    if ($('usbForwardHint')) $('usbForwardHint').textContent = t('cast.usbForwardHint', { port });
  }

  installTrustPopupListener() {
    window.addEventListener('message', (ev) => {
      const d = ev.data;
      if (!d || d.type !== 'opaldesk-tls-trusted') return;
      if (d.role === 'activate') {
        $('actTrustBox').hidden = true;
        this.showToast(t('cast.trustCertReadyAct'));
        startActivationConnection(this);
      } else if (d.role === 'cast') {
        $('castTrustBox').hidden = true;
        this.showToast(t('cast.trustCertReadyCast'));
        this.startCastConnection();
      }
    });
  }

  installResizeObserver() {
    const ro = new ResizeObserver(() => {
      if (!this.authenticated || this.castPreviewActive) return;
      if (this.desktop?.enabled && this.isNativeFullscreen && typeof this.desktop.getCurrentWindowFullscreen === 'function') {
        const currentSocket = this.ws;
        this.desktop.getCurrentWindowFullscreen().then((actual) => {
          if (this.ws === currentSocket && this.isNativeFullscreen && !actual) {
            this.isNativeFullscreen = false;
            this.syncFullscreenUi();
            if (this.receiverToolbarVisible === false && !this.exitingLocalFullscreenViaChip) this.revealReceiverToolbar?.();
            this.scheduleCastReceiverResize();
          }
        }).catch(() => {});
      }
      this.scheduleCastReceiverResize();
    });
    ro.observe($('canvasWrap'));
    observeReceiverPixelRatio(window, () => this.scheduleCastReceiverResize());
  }

  scheduleCastReceiverResize() {
    if (!this.authenticated || this.castPreviewActive) return;
    const socket = this.ws;
    clearTimeout(this.resizeDebounceTimer);
    this.resizeDebounceTimer = setTimeout(() => {
      if (this.ws === socket && this.authenticated && !this.castPreviewActive) {
        this.applyLiveResizeConfig({ silent: true, geometryOnly: true });
      }
    }, 260);
  }

  openTrustPopup(host, port) {
    if (!host) return;
    const trustUrl = buildTrustPageUrl(host, port, window.location.href);
    if (!window.open(trustUrl, 'opaldesk_tls_trust', 'width=520,height=640')) window.location.href = trustUrl;
  }
}
