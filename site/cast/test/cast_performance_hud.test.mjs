import test from 'node:test';
import assert from 'node:assert/strict';
import { moveHud, placementKey } from '../js/cast_performance_hud.js';

test('free travel uses remaining space and never stores screen coordinates', () => {
  const start = { x: 1, y: 0 };
  const center = moveHud(start, -320, 180, { x: 640, y: 360 });
  assert.deepEqual(center, { x: .5, y: .5 });
  assert.deepEqual(moveHud(center, -900, 600, { x: 360, y: 480 }), { x: 0, y: 1 });
  assert.deepEqual(moveHud(center, -90, 50, { x: 0, y: 100 }), { x: .5, y: 1 });
  assert.deepEqual(moveHud(center, 300, -400, { x: 150, y: 460 }), start);
});

test('positions are isolated by window role and profile without storing session or connection data', () => {
  const app = '?role=standalone_app&pkg=test.app';
  assert.notEqual(placementKey(app), placementKey(''));
  assert.notEqual(placementKey(app), placementKey(app + '&userId=999'));
  assert.notEqual(placementKey(app), placementKey('?role=standalone_app&pkg=test.other'));
  assert.equal(placementKey(app), placementKey(app + '&fp=private&deviceKey=private&host=host'));
});
