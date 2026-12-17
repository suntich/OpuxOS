import { SESSION_ROLE_STANDALONE_APP } from './protocol.js';
import { clearStandaloneHistory, loadStandaloneHistory } from './standalone_history.js';
import { STORAGE_STANDALONE_PREFS, MIN_WIN_WIDTH, MIN_WIN_HEIGHT } from './standalone_prefs.js';
import { syncStandaloneToolbarPrefsUi } from './standalone_pip_window.js';
import { t } from './i18n.js';

const $ = (id) => document.getElementById(id);

// Tauri creates a window with inner_size before DWM extends its title bar.
// Saving the outer frame here would add the caption again on every reopen.
// The client fallback is *inside* a normal inner_size, so retain that band.
export function standalonePreferenceSize(viewport, extendedHeight) {
  return {
    width: Math.round(viewport.innerWidth),
    height: Math.round(viewport.innerHeight - extendedHeight),
  };
}

export class StandaloneEvents {
  bindEvents() {
    $('closeAllStandaloneBtn')?.addEventListener('click', () => this.closeAllWindows());
    $('clearStandaloneHistoryBtn')?.addEventListener('click', () => {
      this.historyEntries = clearStandaloneHistory();
      this.renderLobbyHistoryBar();
      this.renderInCastHistoryStrip();
      this.app.showToast(t('standalone.historyClearedToast'));
    });

    $('appsSortToggleBtn')?.addEventListener('click', () => {
      this.inCastSortMode = this.inCastSortMode === 'recent' ? 'name' : 'recent';
      if ($('appsSortToggleBtn')) {
        $('appsSortToggleBtn').textContent = this.inCastSortMode === 'recent' ? t('standalone.sortRecent') : t('standalone.sortName');
      }
      this.renderInCastAppList();
    });

    // Lobby remote app picker modal
    $('closeLobbyAppsModalBtn')?.addEventListener('click', () => this.closeLobbyAppPicker());
    $('lobbyAppsSortBtn')?.addEventListener('click', () => {
      this.lobbySortMode = this.lobbySortMode === 'recent' ? 'name' : 'recent';
      if ($('lobbyAppsSortBtn')) {
        $('lobbyAppsSortBtn').textContent = this.lobbySortMode === 'recent' ? t('standalone.sortRecent') : t('standalone.sortName');
      }
      this.renderLobbyAppPickerList();
    });
    $('lobbyAppSearchInput')?.addEventListener('input', () => this.renderLobbyAppPickerList());
    $('lobbyAppsModalOverlay')?.addEventListener('click', (e) => {
      if (e.target === $('lobbyAppsModalOverlay')) this.closeLobbyAppPicker();
    });

    // Secondary reload confirmation modal
    $('reloadConfirmBtn')?.addEventListener('click', () => this.resolveReloadModal('reload'));
    $('reloadFocusBtn')?.addEventListener('click', () => this.resolveReloadModal('focus'));
    $('reloadCancelBtn')?.addEventListener('click', () => this.resolveReloadModal('cancel'));
    $('reloadStandaloneModalOverlay')?.addEventListener('click', (e) => {
      if (e.target === $('reloadStandaloneModalOverlay')) this.resolveReloadModal('cancel');
    });

    // Current window always-on-top toggle button
    $('tbPinBtn')?.addEventListener('click', () => {
      this.toggleCurrentWindowAlwaysOnTop();
      this.app.bumpToolbarVisibility();
      this.app.input.focusIme();
    });

    // Standalone popout preference controls (favorite, preset, compat mode, DPI)
    $('tbPopoutFavoriteBtn')?.addEventListener('click', () => {
      this.toggleCurrentStandaloneFavorite();
      this.app.bumpToolbarVisibility();
      this.app.input.focusIme();
    });
    $('tbPopoutPresetSelect')?.addEventListener('change', (e) => {
      void this.applyCurrentStandalonePreset(e.target.value);
      this.app.bumpToolbarVisibility();
      this.app.input.focusIme();
    });
    $('tbPopoutCompatBtn')?.addEventListener('click', () => {
      void this.toggleCurrentStandaloneCompat();
      this.app.bumpToolbarVisibility();
      this.app.input.focusIme();
    });
    $('tbPopoutDpiSelect')?.addEventListener('change', (e) => {
      void this.applyCurrentStandaloneDpi(Number(e.target.value) || 0);
      this.app.bumpToolbarVisibility();
      this.app.input.focusIme();
    });

    let lastSize = standalonePreferenceSize(window, 0);
    const transient = () => this.app.castPreviewActive || (this.desktop.enabled && (
      !this.app.authenticated || this.app.isNativeFullscreen || document.fullscreenElement));
    // Remember user-resized standalone window geometry automatically
    window.addEventListener('resize', () => {
      if (this.app.sessionRole !== SESSION_ROLE_STANDALONE_APP || !this.app.standaloneAppPkg) return;
      clearTimeout(this.windowSizeSaveTimer);
      if (transient()) return;
      this.windowSizeSaveTimer = setTimeout(() => {
        if (transient()) return;
        const size = this.desktop.enabled ? standalonePreferenceSize(window, this.app.popoutExtendedHeight || 0) : {
          width: Math.round(window.outerWidth || window.innerWidth || 0),
          height: Math.round(window.outerHeight || window.innerHeight || 0),
        };
        const { width: w, height: h } = size;
        if (this.desktop.enabled && w === lastSize.width && h === lastSize.height) return;
        if (w >= MIN_WIN_WIDTH && h >= MIN_WIN_HEIGHT) {
          lastSize = size;
          this.prefsStore.updatePref(this.app.standaloneDeviceKey, this.getCurrentStandaloneAppKey(), {
            customWidth: w,
            customHeight: h,
          });
        }
      }, 650);
    });

    // Cross-window localStorage sync (when standalone window updates pin/favorite/prefs or history)
    window.addEventListener('storage', (ev) => {
      if (ev.key === 'opaldesk-standalone-history-v1' || ev.key === STORAGE_STANDALONE_PREFS) {
        this.historyEntries = loadStandaloneHistory();
        this.renderLobbyHistoryBar();
        this.renderInCastHistoryStrip();
        if (!$('appsPopover')?.hidden) this.renderInCastAppList();
        if (!$('lobbyAppsModalOverlay')?.hidden) this.renderLobbyAppPickerList();
        this.syncStandaloneToolbarPrefsUi();
      }
    });
  }
}
