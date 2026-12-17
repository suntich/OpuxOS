import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

import { receiverViewportDpi, observeReceiverPixelRatio } from '../js/cast_receiver_density.js';
import { rememberReceiverGeometry, resolveDesktopReceiverGeometry, sameReceiverGeometry } from '../js/cast_receiver_geometry.js';
import { encodeHello, encodeResizeConfig } from '../js/protocol.js';
import { resolvePopoutLaunchGeometry } from '../js/standalone_prefs.js';

const vectors = readFileSync(new URL('../../../shared/opalcast/test-vectors/receiver-density.tsv', import.meta.url), 'utf8');
for (const line of vectors.trim().split('\n')) {
  if (line.startsWith('#')) continue;
  const [name, width, height, canvasW, canvasH, dpi] = line.trim().split(/\s+/);
  test(`receiver viewport density: ${name}`, () => {
    assert.equal(receiverViewportDpi({ width: +width, height: +height }, { width: +canvasW, height: +canvasH }), +dpi);
  });
}

test('Windows 125% to 150% adjusts encoder pixels and density once, without changing logical zoom', () => {
  const viewport = { width: 960, height: 640 };
  const config = { viewport, preset: 'auto', wired: false };
  const initial = resolveDesktopReceiverGeometry({ ...config, pixelRatio: 1.25 });
  const moved = resolveDesktopReceiverGeometry({ ...config, pixelRatio: 1.5 });
  assert.deepEqual(initial, { width: 1200, height: 800, dpi: 200 });
  assert.deepEqual(moved, { width: 1440, height: 960, dpi: 240 });
  assert.equal(160 * initial.width / initial.dpi, 160 * moved.width / moved.dpi);
  const socket = {};
  assert.equal(sameReceiverGeometry(socket, initial), false);
  rememberReceiverGeometry(socket, initial);
  assert.equal(sameReceiverGeometry(socket, initial), true);
  assert.equal(sameReceiverGeometry(socket, moved), false);
  rememberReceiverGeometry(socket, moved);
  assert.equal(sameReceiverGeometry(socket, moved), true);
  assert.equal(sameReceiverGeometry({}, moved), false);
});

test('DPR change is observed independently of CSS resize, and repeated same-ratio events are ignored', () => {
  const queryListeners = new Map();
  const view = {
    devicePixelRatio: 1.25,
    matchMedia(query) {
      return {
        addEventListener(name, callback) { queryListeners.set(query, callback); },
        removeEventListener() { queryListeners.delete(query); },
      };
    },
  };
  let changes = 0;
  const stop = observeReceiverPixelRatio(view, () => { changes += 1; });
  queryListeners.get('(resolution: 1.25dppx)')();
  assert.equal(changes, 0);
  view.devicePixelRatio = 1.5;
  queryListeners.get('(resolution: 1.25dppx)')();
  assert.equal(changes, 1);
  assert.equal(queryListeners.has('(resolution: 1.25dppx)'), false);
  assert.equal(queryListeners.has('(resolution: 1.5dppx)'), true);
  stop();
  assert.equal(queryListeners.size, 0);
});

test('a resize event catches DPR becoming available in a browser lacking matchMedia', () => {
  let listener = null;
  const view = {
    addEventListener(event, callback) { assert.equal(event, 'resize'); listener = callback; },
    removeEventListener(event, callback) { assert.equal(event, 'resize'); assert.equal(listener, callback); listener = null; },
  };
  let changes = 0;
  const stop = observeReceiverPixelRatio(view, () => { changes += 1; });
  view.devicePixelRatio = 1.25;
  listener();
  listener();
  assert.equal(changes, 1);
  stop();
  assert.equal(listener, null);
});

test('manual DPI, fixed compatibility and unknown CSS/physical metrics remain distinct', () => {
  const viewport = { width: 960, height: 640 };
  assert.deepEqual(resolveDesktopReceiverGeometry({ viewport, pixelRatio: undefined, preset: 'auto' }),
    { width: 960, height: 640, dpi: 160 });
  assert.equal(resolveDesktopReceiverGeometry({ viewport: null, preset: '1920x1080' }).dpi, 0);
  assert.equal(resolveDesktopReceiverGeometry({ viewport, pixelRatio: 1.5, preset: 'auto', manualDpi: 280 }).dpi, 280);
  const narrow = { width: 460, height: 860 };
  const normal = resolvePopoutLaunchGeometry({ preferredPreset: 'phone' }, { viewport: narrow, pixelRatio: 1.5 });
  assert.equal(normal.dpi, 240);
  const compat = resolvePopoutLaunchGeometry({ compatibilityResolution: true },
    { viewport: narrow, pixelRatio: 1.5 });
  assert.equal(compat.dpi, 400);
  const explicit = resolvePopoutLaunchGeometry({ compatibilityResolution: true, customDpi: 320 },
    { viewport: viewport, pixelRatio: 1.25 });
  assert.equal(explicit.dpi, 320);
});

test('HELLO and resize preserve the shared wire DPI range and unknown-DPI fallback', () => {
  for (const dpi of [0, 80, 106, 240, 600, 640]) {
    const hello = JSON.parse(new TextDecoder().decode(encodeHello({ dpi })));
    const resize = encodeResizeConfig({ width: 1440, height: 960, dpi, fps: 0 });
    const view = new DataView(resize.buffer, resize.byteOffset, resize.byteLength);
    assert.equal(hello.dpi, dpi);
    assert.equal(view.getUint16(4), dpi);
    assert.equal(view.getUint16(6), 0);
  }
});
