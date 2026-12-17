import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readWorkspaceQuickSnapshot, workspaceQuickAvailable } from '../js/workspace_quick.js';
import { DISPLAY_MODE_DEX, DISPLAY_MODE_MIRROR, SESSION_ROLE_DESKTOP } from '../js/protocol.js';

test('workspace controls require authentication, desktop role, DeX output and known capability', () => {
  const app = { authenticated: true, sessionRole: SESSION_ROLE_DESKTOP };
  const cast = { displayMode: DISPLAY_MODE_DEX, workspaceQuickVersion: 1 };
  assert.equal(workspaceQuickAvailable(app, cast), true);
  assert.equal(workspaceQuickAvailable(app, { displayMode: DISPLAY_MODE_DEX }), false);
  assert.equal(workspaceQuickAvailable(app, { ...cast, workspaceQuickVersion: 2 }), false);
  assert.equal(workspaceQuickAvailable(app, { ...cast, displayMode: DISPLAY_MODE_MIRROR }), false);
  assert.equal(workspaceQuickAvailable({ ...app, sessionRole: 'companion' }, cast), false);
  assert.equal(workspaceQuickAvailable({ ...app, sessionRole: 'standalone_app' }, cast), false);
  assert.equal(workspaceQuickAvailable({ ...app, authenticated: false }, cast), false);
});

test('snapshot accepts only known modes, scoped tokens and bounded labelled rows', () => {
  assert.equal(readWorkspaceQuickSnapshot({ scope: '', mode: 'dex' }), null);
  assert.equal(readWorkspaceQuickSnapshot({ scope: 'scope', mode: 'unknown' }), null);
  const apps = [{ id: '', label: 'bad' }, { id: 'news-1', label: ' App ', active: true }, null];
  apps.push(...Array(150).fill({ id: 'app', label: 'a'.repeat(200) }));
  const snapshot = readWorkspaceQuickSnapshot({ scope: 'scope', mode: 'dex', apps });
  assert.equal(snapshot.apps.length, 98);
  assert.deepEqual(snapshot.apps[0], { id: 'news-1', label: 'App', detail: '', active: true });
  assert.equal(snapshot.apps[1].label.length, 160);
  assert.deepEqual(snapshot.layouts, []);
});

test('workspace diagrams are optional and bounded, and malformed boxes do not disable controls', () => {
  const valid = [0, .1, .5, 1];
  const rows = [{ id: 'l_0', label: 'Workspace', diagram: [valid, [0, 0, 1, 2], ['0', 0, 1, 1], [1, 0, 0, 1]] },
    { id: 'l_1', label: 'Old host' }];
  const snapshot = readWorkspaceQuickSnapshot({ scope: 'test', mode: 'stage', layouts: rows });
  assert.deepEqual(snapshot.layouts[0].diagram, [valid]);
  assert.equal(snapshot.layouts[1].diagram, undefined);
  const bounded = readWorkspaceQuickSnapshot({ scope: 'test', mode: 'stage',
    layouts: [{ ...rows[0], diagram: Array(30).fill(valid) }] });
  assert.equal(bounded.layouts[0].diagram.length, 10);
});
