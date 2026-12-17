import { t } from './i18n.js';
import { previewFrame, restoreFrame, snapEdge } from './cast_edge_geometry.js';

const MIN_WINDOW_MOVE = 5;
const NATIVE_FRAME_TOLERANCE = 8;
const $ = id => document.getElementById(id);

export function planCastDrop(origin, bounds, saved, previousEdge, aspect) {
  if (bounds.blocked) return null;
  const { frame, scale, area } = bounds;
  const start = origin.frame;
  const travel = Math.hypot(start.x - frame.x, start.y - frame.y);
  if (travel < MIN_WINDOW_MOVE * scale) return null;
  // Windows Snap layouts can change both position and size at release. Let
  // Windows own that operation; crossing DPI boundaries alone is not a resize.
  const resized = ['width', 'height'].some(dimension =>
    Math.abs(frame[dimension] / scale - start[dimension] / origin.scale) > NATIVE_FRAME_TOLERANCE);
  if (resized && !saved) return null;

  const edge = snapEdge(frame, area, previousEdge, scale);
  if (edge) return { edge, frame: previewFrame(bounds, edge, aspect) };
  if (saved) return { edge: '', frame: restoreFrame(saved, bounds, true) };
  return null;
}

function bindRestoreGesture(button, desktop, restore, report) {
  let press = null;
  button.addEventListener('pointerdown', e => {
    if (press || e.button !== 0 || e.isPrimary === false) return;
    e.stopPropagation();
    e.preventDefault();
    try {
      button.setPointerCapture(e.pointerId);
      press = { id: e.pointerId, x: e.clientX, y: e.clientY };
    } catch (error) {
      report(error);
    }
  });
  button.addEventListener('pointermove', e => {
    if (press?.id !== e.pointerId) return;
    if (Math.hypot(e.clientX - press.x, e.clientY - press.y) < MIN_WINDOW_MOVE) return;
    press = null;
    button.releasePointerCapture(e.pointerId);
    // Let Windows handle capture, pen input, and mixed-DPI monitor crossings.
    desktop.dragCastPreview().catch(report);
  });
  button.addEventListener('pointerup', e => {
    if (press?.id !== e.pointerId) return;
    press = null;
    e.stopPropagation();
    e.preventDefault();
    restore();
  });
  for (const event of ['pointercancel', 'lostpointercapture']) {
    button.addEventListener(event, e => { if (press?.id === e.pointerId) press = null; });
  }
  window.addEventListener('blur', () => { press = null; });
  button.addEventListener('click', e => { if (e.detail === 0) restore(); });
  button.addEventListener('keydown', e => {
    if (e.key !== 'Escape') return;
    e.preventDefault();
    e.stopPropagation();
    restore();
  });
}

export function bindDesktopPreview(app) {
  const action = $('castPreviewRestore');
  const stage = $('stageView');
  const desktop = app.desktop;
  let saved = null, edge = '', hintVersion = 0, session = 0;
  let queue = Promise.resolve();

  const report = error => {
    app.diagnostics?.log('W', 'CastWindow', String(error));
    app.showToast(t('stage.previewFailed'));
  };

  function enqueue(job) {
    queue = queue.then(job).catch(report);
    return queue;
  }

  function setPreview(active) {
    app.cancelToolbarDrag?.();
    app.castPreviewActive = active;
    app.syncNativeCastTitlebar?.();
    clearTimeout(app.resizeDebounceTimer);
    clearTimeout(app.standalone?.windowSizeSaveTimer);
    stage.classList.toggle('cast-preview', active);
    action.hidden = !active;
    if (active) {
      clearTimeout(app.toolbarFadeTimer);
      // Releases held keys/touches before suppressing remote events. The original
      // decoder, canvas, audio, session and pin state are never replaced.
      app.input.setEnabled(false);
      action.focus({ preventScroll: true });
    } else if (app.authenticated) {
      app.input.setEnabled(true);
      app.bumpToolbarVisibility();
    }
  }

  async function place(next, origin) {
    const preview = Boolean(next.edge);
    if (preview && !saved) setPreview(true);
    try {
      await desktop.placeCastWindow(next.frame, preview);
    } catch (error) {
      if (!saved) setPreview(false);
      throw error;
    }
    edge = next.edge;
    saved = preview ? (saved || origin) : null;
    if (!preview) setPreview(false);
  }

  function restore() {
    return enqueue(async () => {
      if (!saved) return;
      const target = await desktop.castWindowBounds(saved.frame);
      await place({ edge: '', frame: restoreFrame(saved, target) });
    });
  }

  function eligible() {
    return app.authenticated && !stage.hidden && !app.isStageFullscreen() &&
      !app.toolbarDragging && (saved || !app.input.isInputBlocked());
  }

  function signal({ phase, origin }) {
    const hint = ++hintVersion;
    const owner = session;
    if (phase !== 'moving') delete stage.dataset.windowEdge;
    if (!eligible() || phase === 'cancel') return;
    if (phase === 'moving') {
      desktop.castWindowBounds().then(bounds => {
        if (hint !== hintVersion || !eligible()) return;
        stage.dataset.windowEdge = bounds.blocked ? '' :
          snapEdge(bounds.frame, bounds.area, edge, bounds.scale);
      }).catch(error => app.diagnostics?.log('W', 'CastWindow', String(error)));
      return;
    }
    if (phase !== 'drop') return;
    return enqueue(async () => {
      const bounds = await desktop.castWindowBounds();
      if (owner !== session || !eligible()) return;
      const next = planCastDrop(origin, bounds, saved, edge, app.remoteWidth / app.remoteHeight);
      if (next) await place(next, origin);
    });
  }

  app.dismissCastPreview = () => {
    ++session;
    ++hintVersion;
    delete stage.dataset.windowEdge;
    app.cancelToolbarDrag?.();
    return restore();
  };
  bindRestoreGesture(action, desktop, restore, report);
  desktop.listenEvent('opaldesk:cast-window-drag', signal)
    .then(() => desktop.watchCastWindow())
    .catch(error => app.diagnostics?.log('W', 'CastWindow', String(error)));
}
