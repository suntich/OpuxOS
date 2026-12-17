import { isNativePopout } from './cast_native_titlebar.js';
import { LANG_ZH_CN, getActiveLocale, t } from './i18n.js';
import { toolbarPopover } from './toolbar_position.js';

const $ = id => document.getElementById(id);
const GROUPS = [
  { en: 'Device', zh: '设备', ids: ['tbHomeBtn', 'tbAppsBtn', 'tbFilesBtn', 'tbDialerBtn', 'tbDeviceDashboard', 'tbPinBtn', 'tbStandalonePrefsGroup'] },
  { en: 'Input & sound', zh: '输入与声音', ids: ['tbKeyboardBtn', 'tbInputModeBtn', 'tbAudioBtn', 'tbMicBtn', 'tbCameraBtn'] },
  { en: 'Display & capture', zh: '画面与录制', ids: ['tbExitAppFsBtn', 'tbBlackoutBtn', 'tbQualityBtn', 'tbStatsBtn', 'tbScreenshotBtn', 'tbRecordBtn'] },
];
const ELLIPSIS = '<svg viewBox="0 0 16 16" aria-hidden="true"><path d="M3.5 8h.1M8 8h.1M12.5 8h.1" stroke-width="2.5"/></svg>';

function labelledButton(control, destination) {
  if (control.parentElement === destination) return;
  if (control.matches('.tb-icon-btn')) {
    const label = document.createElement('span');
    label.className = 'cast-more-control-label';
    control.append(label);
    const sync = () => { label.textContent = control.getAttribute('aria-label') || control.title; };
    new MutationObserver(sync).observe(control, { attributes: true, attributeFilter: ['aria-label', 'title'] });
    sync();
  }
  destination.append(control);
}

// Keep the original controls and their event handlers / keyboard shortcuts.
// Only the standalone desktop window has four caption actions: back, pin,
// mute and more. Fullscreen moves into the existing Display & capture group.
function groupControls(ids, popout) {
  if (!popout) return ids;
  const overflow = ids.filter(id => id !== 'tbPinBtn' && id !== 'tbAudioBtn');
  if (ids.includes('tbScreenshotBtn')) overflow.unshift('tbFullscreenBtn');
  return overflow;
}

function mountGroups(dialog, popout) {
  return GROUPS.map(group => {
    const section = document.createElement('section');
    const heading = document.createElement('h3');
    const grid = document.createElement('div');
    grid.className = 'cast-more-grid';
    section.append(heading, grid);
    dialog.append(section);
    return { ...group, ids: groupControls(group.ids, popout), heading, grid };
  });
}

function moveControls(groups, footer) {
  for (const group of groups) {
    for (const id of group.ids) {
      const control = $(id);
      if (control) labelledButton(control, group.grid);
    }
  }
  const disconnect = $('tbDisconnectBtn');
  if (disconnect && disconnect.parentElement !== footer) footer.append(disconnect);
}

function configureTrigger(trigger) {
  trigger.type = 'button';
  trigger.classList.add('tb-icon-btn');
  trigger.setAttribute('aria-haspopup', 'dialog');
  trigger.setAttribute('aria-controls', 'castMoreDialog');
  delete trigger.dataset.i18n;
  trigger.dataset.i18nAria = 'workspace.moreControls';
  trigger.dataset.i18nTitle = 'workspace.moreControls';
  trigger.setAttribute('aria-label', t('workspace.moreControls'));
  trigger.title = t('workspace.moreControls');
  trigger.innerHTML = ELLIPSIS;
}

export function bindCompactCastToolbar(app) {
  const stage = $('stageView');
  const toolbar = $('stageToolbar');
  const trigger = $('tbMoreControlsBtn');
  if (!stage || !toolbar || !trigger) return;
  const { dialog, heading, dismiss, footer, groups } = mountCastMore(stage, isNativePopout(app));
  configureTrigger(trigger);
  toolbar.classList.add('cast-toolbar-compact');
  const arrange = () => moveControls(groups, footer);
  arrange();
  new MutationObserver(arrange).observe(toolbar.querySelector('.tb-actions'), { childList: true });
  bindCastMoreEvents({ app, stage, toolbar, trigger, dialog, heading, dismiss, groups });
}

function mountCastMore(stage, popout) {
  const dialog = document.createElement('dialog');
  dialog.id = 'castMoreDialog';
  dialog.className = 'cast-more';
  dialog.setAttribute('aria-labelledby', 'castMoreTitle');
  const header = document.createElement('header');
  const heading = document.createElement('h2');
  heading.id = 'castMoreTitle';
  const dismiss = document.createElement('button');
  dismiss.type = 'button';
  dismiss.className = 'tb-btn';
  header.append(heading, dismiss);
  dialog.append(header);
  const groups = mountGroups(dialog, popout);
  const footer = document.createElement('footer');
  dialog.append(footer);
  stage.append(dialog);
  return { dialog, heading, dismiss, groups, footer };
}

function bindCastMoreEvents({ app, stage, toolbar, trigger, dialog, heading, dismiss, groups }) {
  const close = restoreFocus => {
    if (!dialog.open) return;
    dialog.close();
    trigger.setAttribute('aria-expanded', 'false');
    app.bumpToolbarVisibility?.();
    if (restoreFocus) trigger.focus({ preventScroll: true });
  };
  trigger.addEventListener('click', () => {
    if (dialog.open || stage.hidden || (stage.classList.contains('receiver-toolbar-hidden') && !app.hasNativeCastTitlebar)) return;
    app.input?.releaseAllInputs?.();
    for (const id of ['qualityPopover', 'appsPopover']) if ($(id)) $(id).hidden = true;
    heading.textContent = [$('stagePeerName')?.textContent, $('stageTelemetry')?.textContent].filter(Boolean).join(' · ');
    dismiss.textContent = t('common.close');
    for (const group of groups) group.heading.textContent = getActiveLocale() === LANG_ZH_CN ? group.zh : group.en;
    dialog.showModal();
    app.bumpToolbarVisibility?.();
    const point = toolbarPopover(toolbar.getBoundingClientRect(), dialog.offsetWidth, dialog.offsetHeight, window.innerWidth, window.innerHeight);
    Object.assign(dialog.style, { left: point.x + 'px', top: point.y + 'px' });
    trigger.setAttribute('aria-expanded', 'true');
    dismiss.focus();
  });
  dismiss.addEventListener('click', () => close(true));
  dialog.addEventListener('cancel', event => { event.preventDefault(); close(true); });
  dialog.addEventListener('keydown', event => event.stopPropagation());
  dialog.addEventListener('keyup', event => event.stopPropagation());
  dialog.addEventListener('contextmenu', event => event.stopPropagation());
  dialog.addEventListener('click', event => {
    if (event.target === dialog) {
      const rect = dialog.getBoundingClientRect();
      if (event.clientX < rect.left || event.clientX > rect.right || event.clientY < rect.top || event.clientY > rect.bottom) close(true);
      return;
    }
    const control = event.target.closest('button');
    if (control && control !== dismiss && !control.closest('#tbStandalonePrefsGroup')) close(true);
  }, true);
  new MutationObserver(() => {
    if (stage.hidden || (stage.classList.contains('receiver-toolbar-hidden') && !app.hasNativeCastTitlebar) || app.castPreviewActive) close(false);
  }).observe(stage, { attributes: true, attributeFilter: ['hidden', 'class'] });
  window.addEventListener('resize', () => close(true));
}
