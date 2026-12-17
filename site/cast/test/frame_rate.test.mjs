import test from 'node:test';
import assert from 'node:assert/strict';
import { FPS_PRESETS, isTargetFps, parseCustomFps, requestedFps } from '../js/frame_rate.js';
import { loadLocalCastPrefs, saveLocalCastPrefs } from '../js/cast_storage.js';
import { applyLiveResizeConfig } from '../js/cast_session_transport.js';
import { TYPE_RESIZE_CONFIG } from '../js/protocol.js';

test('custom target input rejects invalid drafts without silently clamping', () => {
  assert.deepEqual(FPS_PRESETS, [60, 90, 100, 120, 144, 165, 185]);
  for (const text of ['', '0', '-30', '+60', '29', '186', '1e2', '120.5', '1850', ' 75 ']) {
    assert.equal(parseCustomFps(text), null);
  }
  for (const fps of [30, 75, 120, 165, 173, 185]) {
    assert.equal(parseCustomFps(String(fps)), fps);
    assert.equal(requestedFps(fps), fps);
  }
  assert.equal(isTargetFps(0), true);
  assert.equal(requestedFps(0), 60);
});

test('user target and automatic mode persist; invalid edits cannot clobber a saved target', t => {
  const prev = globalThis.localStorage;
  t.after(() => { globalThis.localStorage = prev; });
  const entries = new Map();
  globalThis.localStorage = { getItem: key => entries.get(key) ?? null, setItem: (k,v) => entries.set(k,v) };
  for (const fps of [60, 120, 165, 173, 185, 0]) {
    saveLocalCastPrefs({ targetFps: fps });
    for (const invalid of [-1, 29, 30.5, 186, NaN, Infinity]) saveLocalCastPrefs({ targetFps: invalid });
    assert.equal(loadLocalCastPrefs().targetFps, fps);
  }
});

test('live target changes preserve geometry and bitrate, persist auto but never send it as unchanged', t => {
  const prev = globalThis.document;
  t.after(() => { globalThis.document = prev; });
  const controls = { castFpsSelect: { value: '120' }, liveFpsSelect: { value: '0' } };
  globalThis.document = { getElementById: id => controls[id] };
  const frames = [], saved = [];
  const app = {
    authenticated: true,
    resolveSelectedBitrateConfig: () => ({ bitrateKbps: 20000 }),
    persistCastPrefs: prefs => saved.push(prefs),
    sendOpalFrame: (...args) => frames.push(args),
  };
  for (const fps of [0, 173, 185]) {
    controls.liveFpsSelect.value = String(fps);
    applyLiveResizeConfig(app, { fpsOnly: true });
    assert.equal(controls.castFpsSelect.value, String(fps));
    assert.deepEqual(saved.at(-1), { targetFps: fps });
    const [type, , payload] = frames.at(-1);
    assert.equal(type, TYPE_RESIZE_CONFIG);
    const v = new DataView(payload.buffer);
    assert.deepEqual([v.getUint16(0), v.getUint16(2), v.getUint16(4), v.getUint16(6), v.getInt32(8)],
      [0, 0, 0, (fps || 60) * 100, 20000]);
  }
});
