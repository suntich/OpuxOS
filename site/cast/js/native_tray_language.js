import { t } from './i18n.js';

const pendingByClient = new WeakMap();

export function trayPresentation() {
  return {
    showMain: t('nativeTray.showMain'),
    showCastToolbar: t('nativeTray.showToolbar'),
    openFiles: t('nativeTray.openFiles'),
    openStorage: t('nativeTray.openStorage'),
  };
}

export function refreshNativeTrayLanguage(desktop) {
  if (!desktop?.enabled) return Promise.resolve();
  const presentation = trayPresentation();
  const fingerprint = JSON.stringify(presentation);
  const state = pendingByClient.get(desktop) ?? { fingerprint: null, task: Promise.resolve() };
  if (state.fingerprint === fingerprint) return state.task;
  state.fingerprint = fingerprint;
  pendingByClient.set(desktop, state);
  state.task = state.task.then(async () => {
    if (state.fingerprint !== fingerprint) return;
    try {
      // Presentation-only: no settings, command, device identity or paths.
      await desktop.invoke('update_client_prefs', { patch: { trayPresentation: presentation } });
    } catch {
      if (state.fingerprint === fingerprint) state.fingerprint = null;
    }
  });
  return state.task;
}

export function invalidateNativeTrayLanguage(desktop) {
  const state = pendingByClient.get(desktop);
  if (state) state.fingerprint = null;
  return refreshNativeTrayLanguage(desktop);
}
