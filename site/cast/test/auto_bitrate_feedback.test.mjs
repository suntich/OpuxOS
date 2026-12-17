import test from 'node:test';
import assert from 'node:assert/strict';
import { evaluateAutoAdaptiveBitrate } from '../js/cast_session_transport.js';
import { handleDownlinkFrame } from '../js/cast_frame_router.js';
import { TYPE_VIDEO_FRAME, TYPE_PONG, TYPE_RESIZE_CONFIG, encodePingPong } from '../js/protocol.js';
import { computeAdaptiveAutoBitrateStep } from '../js/desktop_bridge.js';

test('24fps source at 60fps target, sporadic updates and idle output do not imply congestion', () => {
  for (const fps of [24, 12, 1, 0]) {
    const step = computeAdaptiveAutoBitrateStep({ currentKbps: 20000, targetFps: 60, actualFps: fps, healthyStreak: 2, rttMs: 12 });
    assert.equal(step.nextKbps, 20000);
    assert.equal(step.changed, false);
  }
});

test('Web and Windows ABR consume fresh feedback only while video is arriving and respect manual settings', () => {
  const original = globalThis.document;
  globalThis.document = { getElementById: () => ({ value: '60' }) };
  try {
    for (const desktop of [false, true]) {
      const writes = [];
      const app = {
        authenticated: true, desktop: { enabled: desktop }, bitrateMode: 'auto',
        autoAdaptiveBitrateKbps: 20000, autoHealthyStreak: 0, remoteFps: 24, pingSentMap: new Map(),
        sendOpalFrame: (type, flags, bytes) => writes.push([type, new DataView(bytes.buffer, bytes.byteOffset).getInt32(8)]),
        video: { decodeFrame() {} }, updateTelemetry() {},
      };
      function sample(frames, rtt) {
        for (let i = 0; i < frames; i++) handleDownlinkFrame(app, { type: TYPE_VIDEO_FRAME });
        if (rtt) {
          app.pingSentMap.set(42n, performance.now() - rtt);
          handleDownlinkFrame(app, { type: TYPE_PONG, payload: encodePingPong(42) });
        }
        evaluateAutoAdaptiveBitrate(app);
      }
      for (let i = 0; i < 4; i++) sample(72, 10);
      app.remoteFps = 60; // The last renderer stats stay frozen on a static screen.
      sample(0, 90); sample(0, 10); sample(0, 10);
      assert.deepEqual(writes, []);
      sample(90, 90);
      sample(90, null); // High RTT must not be reused on the next heartbeat.
      assert.deepEqual(writes, [[TYPE_RESIZE_CONFIG, 16000]]);
      for (const mode of ['custom', 'preset']) {
        app.bitrateMode = mode;
        sample(90, 100);
      }
      app.bitrateMode = 'auto';
      sample(90, null);
      assert.equal(writes.length, 1);
    }
  } finally {
    globalThis.document = original;
  }
});
