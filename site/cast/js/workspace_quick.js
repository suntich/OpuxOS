import { t } from './i18n.js';
import { DISPLAY_MODE_DEX, SESSION_ROLE_DESKTOP, TYPE_WINDOW_ACTION, encodeWindowAction } from './protocol.js';

const REQUEST_TIMEOUT_MS = 15_000;
const DEFAULT_APP_COUNT = 6;
const MODES = new Set(['dex', 'stage', 'multitask']);
const STATUSES = new Set(['ok', 'partial', 'stale', 'busy', 'unsupported', 'failed']);
const SECTIONS = [
  ['apps', 'launch'], ['windows', 'focus'], ['groups', 'switch_group'], ['layouts', 'restore_layout'],
];
const controllers = new WeakMap();

export function workspaceQuickAvailable(app, state) {
  return app.authenticated && app.sessionRole === SESSION_ROLE_DESKTOP
    && state.displayMode === DISPLAY_MODE_DEX && state.workspaceQuickVersion === 1;
}

function validToken(value) {
  return typeof value === 'string' && /^[a-zA-Z0-9_-]{1,128}$/.test(value);
}

export function readWorkspaceQuickDiagram(value) {
  if (!Array.isArray(value)) return [];
  return value.slice(0, 10).filter(box => Array.isArray(box) && box.length === 4 &&
    box.every(n => Number.isFinite(n) && n >= 0 && n <= 1) && box[2] > box[0] && box[3] > box[1]);
}

export function readWorkspaceQuickSnapshot(value) {
  if (!validToken(value?.scope) || !MODES.has(value?.mode)) return null;
  const snapshot = { scope: value.scope, mode: value.mode, slotLabel: cleanLabel(value.slotLabel) };
  for (const [section] of SECTIONS) {
    const rows = Array.isArray(value[section]) ? value[section] : [];
    snapshot[section] = rows.slice(0, 100).flatMap(row => {
      if (!validToken(row?.id) || !cleanLabel(row?.label)) return [];
      return [{ id: row.id, label: cleanLabel(row.label), detail: cleanLabel(row.detail), active: row.active === true, ...(Array.isArray(row.diagram) ? { diagram: readWorkspaceQuickDiagram(row.diagram) } : {}) }];
    });
  }
  return snapshot;
}

function cleanLabel(value) {
  return typeof value === 'string' ? value.trim().slice(0, 160) : '';
}

function element(tag, label, className) {
  const node = document.createElement(tag);
  if (label) node.textContent = label;
  if (className) node.className = className;
  return node;
}

class WorkspaceQuickPanel {
  constructor(app, trigger, dialog) {
    this.app = app;
    this.trigger = trigger;
    this.dialog = dialog;
    this.content = dialog.querySelector('#workspaceQuickContent');
    this.status = dialog.querySelector('#workspaceQuickStatus');
    this.target = dialog.querySelector('#workspaceQuickTarget');
    this.done = dialog.querySelector('#workspaceQuickClose');
    this.socket = null;
    this.snapshot = null;
    this.pending = null;
    this.confirmation = null;
    this.intent = '';
    this.serial = 0;
    trigger.addEventListener('click', () => this.open());
    this.done.addEventListener('click', () => this.close(true));
    dialog.addEventListener('cancel', event => {
      event.preventDefault();
      if (this.confirmation) this.cancelConfirmation();
      else this.close(true);
    });
    for (const type of ['keydown', 'keyup', 'contextmenu']) {
      dialog.addEventListener(type, event => event.stopPropagation());
    }
  }

  sync(state) {
    if (!workspaceQuickAvailable(this.app, state)) {
      this.reset();
      return;
    }
    if (this.socket && this.socket !== this.app.ws) this.reset();
    this.socket = this.app.ws;
    this.trigger.hidden = false;
    const response = state.workspaceQuick;
    if (!this.dialog.open || !this.pending || response?.requestId !== this.pending.requestId) return;
    this.accept(response);
  }

  open() {
    if (this.trigger.hidden || !this.app.authenticated || !this.socket || this.socket !== this.app.ws || this.dialog.open) return;
    this.app.input?.releaseAllInputs();
    this.snapshot = null;
    this.dialog.showModal();
    this.request('snapshot');
  }

  close(returnFocus) {
    this.clearPending();
    this.snapshot = null;
    this.confirmation = null;
    this.intent = '';
    this.content.replaceChildren();
    if (this.dialog.open) this.dialog.close();
    if (returnFocus && !this.trigger.hidden) this.trigger.focus();
  }

  reset() {
    this.trigger.hidden = true;
    this.close(false);
    this.socket = null;
  }

  clearPending() {
    clearTimeout(this.pending?.timeout);
    this.pending = null;
  }

  request(op, row) {
    if (this.pending || !this.dialog.open || !this.app.authenticated || this.socket !== this.app.ws) return;
    const requestId = 'web-' + (++this.serial).toString(36);
    const payload = { action: 'workspace_quick', requestId, op };
    if (row) Object.assign(payload, { scope: this.snapshot?.scope, id: row.id });
    if (op === 'restore_layout') payload.confirmed = true;
    this.confirmation = null;
    this.intent = row ? 'waiting' : 'loading';
    const timeout = setTimeout(() => this.finish('timeout', null), REQUEST_TIMEOUT_MS);
    this.pending = { requestId, timeout, op };
    this.render();
    try {
      if (this.app.sendOpalFrame(TYPE_WINDOW_ACTION, 0, encodeWindowAction(payload)) === false) {
        this.finish('failed', null);
      }
    } catch {
      this.finish('failed', null);
    }
  }

  accept(response) {
    const snapshot = readWorkspaceQuickSnapshot(response.snapshot);
    let status = STATUSES.has(response.status) ? response.status : 'failed';
    if (status === 'ok' && this.pending.op === 'snapshot' && !snapshot) status = 'failed';
    this.finish(status, snapshot);
  }

  finish(status, snapshot) {
    const op = this.pending?.op;
    this.clearPending();
    this.snapshot = snapshot;
    this.intent = status === 'ok' && op === 'snapshot' ? '' : status;
    this.render();
  }

  render() {
    const focusedAction = this.dialog.contains(document.activeElement) && this.content.contains(document.activeElement);
    this.content.replaceChildren();
    const peerName = document.getElementById('stagePeerName')?.textContent || 'Android';
    const mode = this.snapshot?.mode;
    this.target.textContent = [peerName, mode && t('quick.' + mode), this.snapshot?.slotLabel].filter(Boolean).join(' · ');
    this.status.textContent = this.intent ? t('quick.' + this.intent) : '';
    this.content.setAttribute('aria-busy', String(Boolean(this.pending)));
    if (this.confirmation) this.renderConfirmation();
    else if (!this.pending) this.renderActions();
    if (focusedAction && !this.confirmation) (this.content.querySelector('button') ?? this.done).focus();
  }

  renderActions() {
    let sections = 0;
    for (const [section, op] of SECTIONS) {
      if (section === 'groups' && this.snapshot?.mode !== 'stage') continue;
      const rows = this.snapshot?.[section];
      if (!rows?.length) continue;
      this.renderSection(section, op, rows);
      sections++;
    }
    if (sections === 0 && this.snapshot) this.content.append(element('p', t('quick.empty'), 'workspace-quick-empty'));
    this.content.append(this.button(t('quick.refresh'), () => this.request('snapshot'), 'workspace-quick-refresh'));
  }

  renderSection(section, op, rows) {
    const group = element('section');
    group.append(element('h3', t('quick.' + section)));
    const grid = element('div', '', 'workspace-quick-grid');
    if (section === 'apps' && rows.length > DEFAULT_APP_COUNT) {
      this.renderRows(grid, op, rows.slice(0, DEFAULT_APP_COUNT));
      group.append(grid, this.renderAppSearch(op, rows));
    } else {
      this.renderRows(grid, op, rows);
      group.append(grid);
    }
    this.content.append(group);
  }

  renderRows(grid, op, rows) {
    grid.replaceChildren();
    for (const row of rows) {
      const button = this.button('', () => this.select(op, row), 'workspace-quick-action');
      const label = element('span', row.label, 'workspace-quick-row-label');
      if (row.diagram?.length) {
        const ns = 'http://www.w3.org/2000/svg';
        const diagram = document.createElementNS(ns, 'svg');
        diagram.setAttribute('viewBox', '0 0 100 100');
        diagram.setAttribute('width', '34');
        diagram.setAttribute('height', '24');
        diagram.setAttribute('aria-hidden', 'true');
        diagram.setAttribute('focusable', 'false');
        for (const [l, t, r, b] of row.diagram) {
          const pane = document.createElementNS(ns, 'rect');
          for (const [key, value] of Object.entries({ x: l, y: t, width: r - l, height: b - t })) {
            pane.setAttribute(key, String(value * 100));
          }
          pane.setAttribute('fill', 'none');
          pane.setAttribute('stroke', 'currentColor');
          pane.setAttribute('stroke-width', '3');
          diagram.append(pane);
        }
        button.prepend(diagram);
      }
      if (row.active) button.dataset.active = 'true';
      const detail = [row.detail, row.active && t('quick.active')].filter(Boolean).join(' · ');
      if (detail) label.append(element('small', detail));
      button.append(label);
      grid.append(button);
    }
  }

  renderAppSearch(op, rows) {
    const disclosure = element('details', '', 'workspace-quick-search');
    disclosure.append(element('summary', t('quick.allApps')));
    const search = element('input');
    search.type = 'search';
    search.placeholder = t('quick.searchApps');
    search.setAttribute('aria-label', search.placeholder);
    const matches = element('div', '', 'workspace-quick-grid');
    const empty = element('p', t('quick.noMatches'), 'workspace-quick-empty');
    const update = () => {
      const query = search.value.trim().toLocaleLowerCase();
      const filtered = rows.filter(row => row.label.toLocaleLowerCase().includes(query));
      this.renderRows(matches, op, filtered);
      empty.hidden = filtered.length > 0;
    };
    disclosure.append(search, matches, empty);
    disclosure.addEventListener('toggle', () => {
      if (disclosure.open) update();
      else matches.replaceChildren();
    });
    search.addEventListener('input', update);
    return disclosure;
  }

  button(label, run, style) {
    const button = element('button', '', style);
    button.type = 'button';
    button.append(element('span', label));
    button.addEventListener('click', run);
    return button;
  }

  select(op, row) {
    if (op !== 'restore_layout') {
      this.request(op, row);
      return;
    }
    this.confirmation = row;
    this.render();
  }

  cancelConfirmation() {
    const id = this.confirmation?.id;
    this.confirmation = null;
    this.render();
    const entry = this.snapshot?.layouts.findIndex(row => row.id === id);
    if (entry >= 0) this.content.querySelectorAll('section:last-of-type .workspace-quick-action')[entry]?.focus();
  }

  renderConfirmation() {
    this.content.append(element('h3', this.confirmation.label), element('p', t('quick.restoreHint')));
    const controls = element('div', '', 'workspace-quick-confirm');
    const cancel = this.button(t('quick.cancel'), () => this.cancelConfirmation());
    controls.append(cancel, this.button(t('quick.restore'), () => this.request('restore_layout', this.confirmation), 'workspace-quick-primary'));
    this.content.append(controls);
    cancel.focus();
  }
}

function mountDialog(stage) {
  stage.insertAdjacentHTML('beforeend', `
    <dialog id="workspaceQuickDialog" class="workspace-quick" aria-labelledby="workspaceQuickTitle">
      <header>
        <div class="workspace-quick-heading">
          <p id="workspaceQuickTarget"></p>
          <h2 id="workspaceQuickTitle" data-i18n="quick.title">Desktop shortcuts</h2>
        </div>
        <button id="workspaceQuickClose" class="tb-btn" type="button" data-i18n="quick.done" autofocus>Done</button>
      </header>
      <p id="workspaceQuickStatus" role="status" aria-live="polite"></p>
      <div id="workspaceQuickContent"></div>
    </dialog>
  `);
  const dialog = stage.querySelector('#workspaceQuickDialog');
  dialog.querySelector('#workspaceQuickTitle').textContent = t('quick.title');
  dialog.querySelector('#workspaceQuickClose').textContent = t('quick.done');
  return dialog;
}

export function bindWorkspaceQuick(app) {
  const trigger = document.getElementById('tbWorkspaceQuickBtn');
  const stage = document.getElementById('stageView');
  if (trigger && stage) controllers.set(app, new WorkspaceQuickPanel(app, trigger, mountDialog(stage)));
}

export function syncWorkspaceQuickState(app, state) {
  controllers.get(app)?.sync(state);
}

export function resetWorkspaceQuick(app) {
  controllers.get(app)?.reset();
}
