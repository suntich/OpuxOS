import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { OpalDesktopBridge } from '../js/desktop_bridge.js';
import { bindDesktopToolbar } from '../js/desktop_toolbar.js';
import { bindDesktopPreview, planCastDrop } from '../js/desktop_preview.js';
import { applyLiveResizeConfig } from '../js/cast_session_transport.js';
import {
  handleRect, moveHandle, previewFrame, readAnchor, restoreFrame, snapEdge,
} from '../js/cast_edge_geometry.js';

const area = { x: -1920, y: 40, width: 1920, height: 1040 };
const origin = { frame: { x: -1640, y: 120, width: 800, height: 640 }, scale: 1 };
const bounds = { area, frame: { ...origin.frame, x: -1910 }, chrome: { width: 16, height: 40 }, scale: 1 };
const nextTurn = () => new Promise(resolve => setImmediate(resolve));

test('four edges, DIP thresholds, hysteresis and secondary monitor origin', () => {
  for (const scale of [1, 1.25, 1.5, 2, 3]) {
    const frame = { ...origin.frame, x: area.x + scale * 24 };
    assert.equal(snapEdge(frame, area, '', scale), 'left');
    frame.x++;
    assert.equal(snapEdge(frame, area, '', scale), '');
    assert.equal(snapEdge(frame, area, 'left', scale), 'left');
    frame.x = area.x + scale * 36 + 1;
    assert.equal(snapEdge(frame, area, 'left', scale), '');
  }
  assert.equal(snapEdge({ ...origin.frame, x: -801 }, area), 'right');
  assert.equal(snapEdge({ ...origin.frame, y: 39 }, area), 'top');
  assert.equal(snapEdge({ ...origin.frame, y: 440 }, area), 'bottom');
});

test('saved toolbar anchors recover from broken storage and follow portrait/landscape resizes', () => {
  assert.deepEqual(readAnchor({ x: NaN, y: .5 }), { x: .5, y: 0, edge: 'top' });
  const viewport = { width: 1280, height: 720 };
  const start = readAnchor();
  const free = moveHandle(start, 20, 340, viewport);
  assert.equal(free.snapped.edge, '');
  const right = moveHandle(free.free, 780, 0, viewport).snapped;
  assert.equal(right.edge, 'right');
  for (const [width, height] of [[1280, 720], [390, 800], [18, 30]]) {
    const rect = handleRect(right, { width, height });
    assert.equal(rect.x + rect.width, width);
    assert.ok(rect.y >= 0 && rect.y + rect.height <= height);
  }
  assert.equal(moveHandle(right, -90, 0, viewport).snapped.edge, '');
});

test('preview is on the work area, never in the taskbar, with portrait and landscape streams', () => {
  for (const edge of ['left', 'right', 'top', 'bottom']) {
    for (const scale of [1, 1.25, 2, 3]) {
      for (const aspect of [.44, 1, 1.77, 3.75]) {
        const card = previewFrame({ ...bounds, scale }, edge, aspect);
        assert.ok(card.x >= area.x && card.x + card.width <= area.x + area.width);
        assert.ok(card.y >= area.y && card.y + card.height <= area.y + area.height);
        assert.equal(snapEdge(card, area, '', scale), edge);
      }
    }
  }
});

test('ordinary moves, cancelled drag, OS layouts, maximize, and native frame changes do not shrink', () => {
  assert.equal(planCastDrop(origin, { ...bounds, frame: origin.frame }), null);
  assert.equal(planCastDrop(origin, { ...bounds, frame: { ...origin.frame, x: -1500 } }), null);
  assert.equal(planCastDrop(origin, { ...bounds, blocked: true }), null);
  assert.equal(planCastDrop(origin, { ...bounds, frame: { ...bounds.frame, width: 960 } }), null);
  const card = planCastDrop(origin, bounds, null, '', .6);
  assert.equal(card.edge, 'left');
  assert.deepEqual(restoreFrame(origin, bounds), origin.frame);
  const dropped = { ...bounds, frame: { ...card.frame, x: -1300, y: 420 } };
  const restored = planCastDrop({ frame: card.frame, scale: 1 }, dropped, origin, card.edge, .6);
  assert.equal(restored.edge, '');
  assert.equal(restored.frame.width, origin.frame.width);
  assert.equal(restored.frame.height, origin.frame.height);
  assert.notEqual(restored.frame.x, origin.frame.x);
  const newDpi = restoreFrame(origin, { ...dropped, scale: 1.25 }, true);
  assert.equal(newDpi.width, 1000);
  assert.equal(newDpi.height, 800);
});

class Element extends EventTarget {
  constructor(id) {
    super();
    this.id = id;
    this.style = {};
    this.dataset = {};
    this.hidden = false;
    this.offsetWidth = 420;
    this.offsetHeight = 54;
    const classes = new Set();
    this.classList = {
      add: name => classes.add(name), remove: name => classes.delete(name),
      contains: name => classes.has(name),
      toggle: (name, state) => state ? classes.add(name) : classes.delete(name),
    };
  }
  setAttribute(name, value) { this[name] = value; }
  focus() { this.focused = true; }
  setPointerCapture(id) { this.captured = id; }
  hasPointerCapture(id) { return this.captured === id; }
  releasePointerCapture() { this.captured = null; }
  fire(type, x = 0, y = 0, opts = {}) {
    this.dispatchEvent(Object.assign(new Event(type, { cancelable: true }),
      { pointerId: 4, pointerType: 'mouse', button: 0, clientX: x, clientY: y, ...opts }));
  }
}

function fakeStage(t) {
  const els = Object.fromEntries(['stageView', 'stageRevealHandle', 'tbDragGrip', 'stageToolbar',
    'appsPopover', 'qualityPopover', 'castPreviewRestore'].map(id => [id, new Element(id)]));
  els.stageToolbar.classList.add('dimmed');
  els.appsPopover.hidden = els.qualityPopover.hidden = els.castPreviewRestore.hidden = true;
  const cache = new Map();
  const globals = {
    localStorage: { getItem: key => cache.get(key) ?? null, setItem: (key, value) => cache.set(key, value) },
    window: Object.assign(new Element('window'), { innerWidth: 1280, innerHeight: 720 }),
    document: { getElementById: id => els[id] },
    ResizeObserver: class { observe() {} },
  };
  for (const [key, value] of Object.entries(globals)) {
    const previous = globalThis[key];
    globalThis[key] = value;
    t.after(() => { if (previous === undefined) delete globalThis[key]; else globalThis[key] = previous; });
  }
  return els;
}

test('collapsed drag owns one pointer, suppresses reveal, cancels on capture loss, tap opens once', t => {
  const { stageRevealHandle: handle, stageToolbar: bar } = fakeStage(t);
  const app = {};
  let reveals = 0;
  bindDesktopToolbar(app, () => { reveals++; bar.classList.remove('dimmed'); app.repositionToolbar(); });
  for (const pointerType of ['mouse', 'pen', 'touch']) {
    handle.fire('pointerdown', 650, 8, { pointerType });
    handle.fire('pointermove', 1200, 340, { pointerId: 9 });
    assert.equal(handle.dataset.edge, 'top');
    handle.fire('pointermove', 1000, 350);
    assert.equal(handle.dataset.edge, '');
    handle.fire('lostpointercapture');
    assert.equal(handle.dataset.edge, 'top');
    assert.equal(app.toolbarDragging, false);
  }
  handle.fire('pointerdown', 650, 8);
  handle.fire('pointermove', 5, 240);
  handle.fire('pointerup', 5, 240);
  handle.fire('click', 5, 240, { detail: 1 });
  assert.equal(reveals, 0);
  assert.equal(handle.dataset.edge, 'left');
  assert.equal(handle.style.left, '0px');
  assert.ok(bar.inert);
  handle.fire('pointerdown', 9, 232);
  handle.fire('pointerup', 10, 233);
  handle.fire('click', 10, 233, { detail: 1 });
  assert.equal(reveals, 1);
  assert.ok(handle.hidden && !bar.inert);
});

test('keyboard users can detach from a side edge, return Home, and activate once', t => {
  const { stageRevealHandle: handle, tbDragGrip: grip, stageToolbar: bar } = fakeStage(t);
  const app = {};
  let reveals = 0;
  bindDesktopToolbar(app, () => { reveals++; bar.classList.remove('dimmed'); app.repositionToolbar(); });
  handle.fire('pointerdown', 650, 8);
  handle.fire('pointermove', 5, 240);
  handle.fire('pointerup', 5, 240);
  assert.equal(handle.dataset.edge, 'left');
  handle.fire('keydown', 0, 0, { key: 'ArrowRight' });
  assert.equal(handle.dataset.edge, '');
  handle.fire('keydown', 0, 0, { key: 'Home' });
  assert.equal(handle.dataset.edge, 'top');
  handle.fire('click', 0, 0, { detail: 0 });
  assert.equal(reveals, 1);
  assert.equal(grip.focused, true);
});

async function previewSession(t) {
  const els = fakeStage(t);
  const calls = [], inputs = [], toasts = [];
  let listener;
  const desktop = new OpalDesktopBridge({ __TAURI__: { core: { invoke: async (cmd, args) => {
    calls.push({ cmd, args });
    if (cmd === 'cast_window_bounds') return bounds;
  } } } });
  desktop.listenEvent = async (name, fn) => {
    assert.equal(name, 'opaldesk:cast-window-drag');
    listener = fn;
  };
  const app = {
    desktop, authenticated: true, remoteWidth: 1080, remoteHeight: 2160,
    input: { setEnabled: state => inputs.push(state), isInputBlocked: () => false },
    isStageFullscreen: () => false, bumpToolbarVisibility() {},
    showToast: message => toasts.push(message),
  };
  bindDesktopPreview(app);
  await nextTurn();
  return { app, listener, calls, inputs, toasts, button: els.castPreviewRestore };
}

test('native move does not resize until drop; preview consumes inputs and stops remote geometry writes', async t => {
  const { app, listener, calls, inputs, toasts, button } = await previewSession(t);
  listener({ phase: 'moving', origin });
  await nextTurn();
  assert.deepEqual(calls.map(c => c.cmd), ['watch_cast_window', 'cast_window_bounds']);
  await listener({ phase: 'drop', origin });
  assert.deepEqual(inputs, [false]);
  assert.equal(calls.at(-1).cmd, 'place_cast_window');
  assert.equal(calls.at(-1).args.preview, true);
  assert.equal(app.castPreviewActive, true);
  assert.equal(button.hidden, false);
  applyLiveResizeConfig(app);
  button.fire('pointerdown', 10, 10);
  button.fire('pointerup', 10, 11);
  await nextTurn();
  assert.deepEqual(inputs, [false, true]);
  assert.deepEqual(calls.at(-1).args, { frame: origin.frame, preview: false });
  assert.deepEqual(toasts, []);
});

test('dragging the live thumbnail delegates to Windows; disconnect restores without enabling input', async t => {
  const { app, listener, calls, inputs, button } = await previewSession(t);
  await listener({ phase: 'drop', origin });
  button.fire('pointerdown', 12, 8);
  button.fire('pointermove', 85, 70);
  button.fire('pointerup', 85, 70);
  assert.equal(calls.at(-1).cmd, 'drag_cast_preview');
  app.authenticated = false;
  await app.dismissCastPreview();
  assert.deepEqual(inputs, [false]);
  assert.equal(app.castPreviewActive, false);
  assert.deepEqual(calls.at(-1).args, { frame: origin.frame, preview: false });
});

test('failure restores input and stale async drop cannot resize a new session', async t => {
  const { app, listener, inputs, toasts } = await previewSession(t);
  app.desktop.placeCastWindow = async () => { throw new Error('busy'); };
  await listener({ phase: 'drop', origin });
  assert.equal(app.castPreviewActive, false);
  assert.deepEqual(inputs, [false, true]);
  assert.equal(toasts.length, 1);
  const pending = listener({ phase: 'drop', origin });
  await app.dismissCastPreview();
  await pending;
  assert.deepEqual(inputs, [false, true]);
});

test('Tauri registers scoped commands, real stage controls and current-window drag events without new ACLs', () => {
  const read = path => readFileSync(new URL('../../../' + path, import.meta.url), 'utf8');
  const conf = JSON.parse(read('windows/src-tauri/tauri.conf.json'));
  assert.equal(conf.app.withGlobalTauri, true);
  assert.equal(conf.build.frontendDist, '../dist');
  const acl = JSON.parse(read('windows/src-tauri/capabilities/default.json'));
  assert.deepEqual(acl.permissions, ['core:default']);
  assert.ok(read('windows/src-tauri/src/commands/mod.rs').includes('pub mod cast_edge;'));
  assert.match(read('windows/src-tauri/src/lib.rs'), /STANDALONE_LABEL_PREFIX: &str = "standalone-"/);
  const registration = read('windows/src-tauri/src/lib.rs');
  const commands = read('windows/src-tauri/src/commands/cast_edge.rs');
  const native = read('windows/src-tauri/src/commands/cast_edge/move_events.rs');
  const bridge = read('site/cast/js/desktop_bridge.js');
  for (const name of ['watch_cast_window', 'cast_window_bounds', 'place_cast_window', 'drag_cast_preview']) {
    assert.ok(registration.includes('commands::cast_edge::' + name + ','));
    assert.ok(commands.includes('fn ' + name + '(window: WebviewWindow'));
    assert.ok(bridge.includes("invoke('" + name + "'"));
  }
  assert.equal(commands.match(/check_caller\(window.label\(\)\)\?/g).length, 4);
  assert.match(commands, /monitor\.work_area\(\)/);
  assert.match(native, /WM_EXITSIZEMOVE/);
  assert.match(native, /RemoveWindowSubclass/);
  assert.match(native, /emit_to\(window.label\(\), "opaldesk:cast-window-drag"/);
  const stage = read('site/cast/index.html');
  assert.match(stage, /id="castPreviewRestore"/);
  assert.match(stage, /desktop-edge\.css/);
});
