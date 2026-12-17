import { SESSION_ROLE_STANDALONE_APP } from './protocol.js';
import { t } from './i18n.js';
import { dockAnchor, handleRect, moveHandle, readAnchor, snapEdge } from './cast_edge_geometry.js';
import { moveToolbar, toolbarOffset, toolbarPopover } from './toolbar_position.js';

const $ = id => document.getElementById(id);
const viewport = () => ({ width: window.innerWidth, height: window.innerHeight });
// One arrow press clears the 36px release zone even when the narrow edge
// cap rotates back into the wider free handle.
const KEY_STEP = 64;
const MOVE_SLOP = { mouse: 4, pen: 5, touch: 8 };

function loadAnchor(key) {
  try {
    return readAnchor(JSON.parse(localStorage.getItem(key)));
  } catch {
    return readAnchor(null); // Storage may be disabled; an in-memory anchor still works.
  }
}

function placePopovers(bar, screen) {
  for (const id of ['qualityPopover', 'appsPopover']) {
    const pop = $(id);
    if (!pop || pop.hidden) continue;
    const point = toolbarPopover(bar.getBoundingClientRect(), pop.offsetWidth, pop.offsetHeight,
      screen.width, screen.height);
    pop.classList.add('toolbar-moved');
    pop.style.left = point.x + 'px';
    pop.style.top = point.y + 'px';
  }
}

export function bindDesktopToolbar(app, reveal) {
  const stage = $('stageView');
  const bar = $('stageToolbar');
  const grip = $('tbDragGrip');
  const handle = $('stageRevealHandle');
  const scope = app.sessionRole === SESSION_ROLE_STANDALONE_APP ? 'app' : 'desktop';
  const key = 'opalcast.toolbar.position.v1.' + scope;
  let anchor = loadAnchor(key);
  let gesture = null;
  stage.classList.add('native-cast-stage');
  bar.classList.add('toolbar-moved');
  handle.classList.add('toolbar-moved');

  for (const [element, id] of [[handle, 'stage.desktopHandle'], [grip, 'stage.desktopGrip']]) {
    element.dataset.i18nTitle = id;
    element.dataset.i18nAria = id;
    element.title = t(id);
    element.setAttribute('aria-label', t(id));
    element.setAttribute('aria-keyshortcuts', 'ArrowUp ArrowDown ArrowLeft ArrowRight Home');
  }

  function layout() {
    if (app.hasNativeCastTitlebar || !bar.offsetWidth || !bar.offsetHeight) return;
    const screen = viewport();
    const collapsed = bar.classList.contains('dimmed');
    bar.inert = collapsed;
    handle.hidden = !collapsed;
    const rect = handleRect(anchor, screen);
    handle.dataset.edge = anchor.edge;
    Object.assign(handle.style, {
      left: rect.x + 'px', top: rect.y + 'px', width: rect.width + 'px', height: rect.height + 'px',
    });
    bar.style.left = toolbarOffset(anchor.x, screen.width, bar.offsetWidth) + 'px';
    bar.style.top = toolbarOffset(anchor.y, screen.height, bar.offsetHeight) + 'px';
    placePopovers(bar, screen);
  }

  function remember(next) {
    anchor = next;
    try {
      localStorage.setItem(key, JSON.stringify(next));
    } catch (error) {
      app.diagnostics?.log('W', 'Toolbar', String(error));
    }
    layout();
  }

  function toggle(source, keyboard) {
    if (source === handle) {
      reveal();
      if (keyboard) grip.focus();
      return;
    }
    clearTimeout(app.toolbarFadeTimer);
    $('qualityPopover').hidden = true;
    $('appsPopover').hidden = true;
    bar.classList.add('dimmed');
    layout();
    if (keyboard) handle.focus();
    else app.input.focusIme();
  }

  function start(e) {
    if (app.hasNativeCastTitlebar || gesture || e.isPrimary === false || e.button !== 0 || app.castPreviewActive) return;
    e.preventDefault();
    e.stopPropagation();
    const source = e.currentTarget;
    try {
      source.setPointerCapture(e.pointerId);
    } catch (error) {
      app.diagnostics?.log('W', 'Toolbar', String(error));
      return;
    }
    gesture = { source, pointer: e.pointerId, startX: e.clientX, startY: e.clientY,
      slop: MOVE_SLOP[e.pointerType] ?? MOVE_SLOP.mouse, origin: anchor, moved: false };
    clearTimeout(app.toolbarFadeTimer);
    clearTimeout(app.revealHoverTimer);
    app.toolbarDragging = true;
    app.collapsedDragActive = source === handle;
  }

  function move(e) {
    if (gesture?.pointer !== e.pointerId) return;
    e.preventDefault();
    e.stopPropagation();
    const dx = e.clientX - gesture.startX, dy = e.clientY - gesture.startY;
    if (!gesture.moved && Math.hypot(dx, dy) < gesture.slop) return;
    gesture.moved = true;
    stage.classList.add('dragging-controls');
    const screen = viewport(), origin = gesture.origin;
    if (gesture.source === handle) {
      const { free, snapped } = moveHandle(origin, dx, dy, screen);
      anchor = free;
      gesture.drop = snapped;
    } else {
      anchor = { x: moveToolbar(origin.x, dx, screen.width, bar.offsetWidth),
        y: moveToolbar(origin.y, dy, screen.height, bar.offsetHeight), edge: '' };
      const edge = snapEdge(handleRect(anchor, screen), { ...screen, x: 0, y: 0 }, origin.edge);
      gesture.drop = dockAnchor(anchor, edge);
    }
    stage.dataset.toolbarEdge = gesture.drop.edge;
    layout();
  }

  function finish(e) {
    if (!gesture || (e.pointerId != null && e.pointerId !== gesture.pointer)) return;
    const { pointer, source, origin, moved, drop } = gesture;
    gesture = null;
    app.toolbarDragging = false;
    app.collapsedDragActive = false;
    stage.classList.remove('dragging-controls');
    delete stage.dataset.toolbarEdge;
    if (source.hasPointerCapture(pointer)) source.releasePointerCapture(pointer);
    if (e.type !== 'pointerup') {
      anchor = origin;
      layout();
    } else if (moved) {
      remember(drop);
    } else {
      toggle(source, false);
      return;
    }
    if (source === grip) reveal();
  }

  const keys = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] };
  for (const source of [handle, grip]) {
    source.addEventListener('pointerdown', start);
    source.addEventListener('pointermove', move);
    for (const event of ['pointerup', 'pointercancel', 'lostpointercapture']) {
      source.addEventListener(event, finish);
    }
    source.addEventListener('click', e => {
      // Pointer taps are resolved at pointerup. Keep keyboard/AT activation native.
      e.stopPropagation();
      if (e.detail === 0) toggle(source, true);
    });
    source.addEventListener('keydown', e => {
      if (e.key === 'Enter' || e.key === ' ') {
        e.stopPropagation();
        return;
      }
      if (!Object.hasOwn(keys, e.key) && e.key !== 'Home') return;
      e.preventDefault();
      e.stopPropagation();
      if (e.key === 'Home') return remember(readAnchor(null));
      const [dx, dy] = keys[e.key];
      remember(moveHandle(anchor, dx * KEY_STEP, dy * KEY_STEP, viewport()).snapped);
    });
    source.addEventListener('keyup', e => e.stopPropagation());
  }
  app.repositionToolbar = layout;
  app.cancelToolbarDrag = () => finish({ type: 'cancel' });
  window.addEventListener('blur', finish);
  window.addEventListener('resize', () => { app.cancelToolbarDrag(); layout(); });
  window.addEventListener('keydown', e => {
    if (gesture && e.key === 'Escape') {
      e.preventDefault();
      e.stopImmediatePropagation();
      finish(e);
    }
  }, true);
  new ResizeObserver(layout).observe(bar);
  layout();
}
