import { t } from './i18n.js';
import { MAX_WIRE_FPS, MIN_WIRE_FPS } from './protocol.js';

export const FPS_PRESETS = Object.freeze([60, 90, 100, 120, 144, 165, MAX_WIRE_FPS]);

export function isTargetFps(value) {
  return Number.isInteger(value) && (value === 0 || (value >= MIN_WIRE_FPS && value <= MAX_WIRE_FPS));
}

export function parseCustomFps(draft) {
  if (typeof draft !== 'string' || !/^[0-9]{2,3}$/.test(draft)) return null;
  const value = Number(draft);
  return value > 0 && isTargetFps(value) ? value : null;
}

export function readTargetFps(select, fallback) {
  const value = Number(select?.value ?? fallback?.value);
  return isTargetFps(value) ? value : 0;
}

// Zero is a saved preference, never an explicit RESIZE_CONFIG (zero means unchanged).
// Browser clients do not know the active panel rate; keep their existing 60 fps baseline.
export function requestedFps(target) {
  return isTargetFps(target) && target !== 0 ? target : 60;
}

export function setTargetFps(select, target) {
  if (!select) return;
  const value = isTargetFps(target) ? target : 0;
  if (select.options) {
    select.querySelector('option[data-custom-fps]')?.remove();
    if (value && !FPS_PRESETS.includes(value)) {
      const option = new Option(value + ' FPS', String(value));
      option.dataset.customFps = '';
      select.add(option, select.querySelector('option[value="custom"]'));
    }
    select.dataset.committedFps = String(value);
  }
  select.value = String(value);
}

export function bindTargetFps(select, onCommit) {
  if (!select) return;
  const localizedOption = (key, value) => {
    const option = new Option(t(key), value);
    option.dataset.i18n = key;
    return option;
  };
  select.replaceChildren(
    localizedOption('cast.fpsAuto', '0'),
    ...FPS_PRESETS.map(fps => new Option(fps + ' FPS', String(fps))),
    localizedOption('cast.fpsCustom', 'custom'),
  );
  setTargetFps(select, 0);
  const commit = target => {
    if (target === Number(select.dataset.committedFps)) return;
    setTargetFps(select, target);
    onCommit(target);
  };
  select.addEventListener('change', () => {
    if (select.value !== 'custom') {
      commit(readTargetFps(select));
      return;
    }
    // Keep the previous selection active until confirmed. Window resizes still use it.
    const original = Number(select.dataset.committedFps);
    select.value = String(original);
    const dialog = document.getElementById('fpsDialog');
    const form = dialog.querySelector('form');
    const input = form.querySelector('input');
    const error = form.querySelector('[role="alert"]');
    const clearError = () => { error.hidden = true; input.removeAttribute('aria-invalid'); };
    clearError();
    input.value = original ? String(original) : '';
    input.oninput = clearError;
    form.onsubmit = event => {
      event.preventDefault();
      const next = parseCustomFps(input.value);
      if (next === null) {
        error.hidden = false;
        input.setAttribute('aria-invalid', 'true');
        input.focus();
        return;
      }
      dialog.close();
      commit(next);
    };
    form.querySelector('[type="button"]').onclick = () => dialog.close();
    dialog.showModal();
    input.select();
  });
}
