import { test } from 'node:test';
import assert from 'node:assert/strict';
import { shouldMountFullscreenEscape } from '../js/cast_fullscreen_escape.js';

test('mini fullscreen controls are available in native title/fullscreen and when a legacy strip is hidden or collapsed', () => {
  const connected = { main: true, hasExit: true };
  assert.equal(shouldMountFullscreenEscape(connected), false);
  for (const reason of ['nativeFullscreen', 'nativeCaption', 'toolbarHidden', 'toolbarDimmed']) {
    assert.equal(shouldMountFullscreenEscape({ ...connected, [reason]: true }), true);
  }
});

test('no escape surface when no fullscreen exit is owned by this live desktop', () => {
  assert.equal(shouldMountFullscreenEscape({ main: false, hasExit: true, nativeFullscreen: true }), false);
  assert.equal(shouldMountFullscreenEscape({ main: true, hasExit: false, nativeFullscreen: true }), false);
});
