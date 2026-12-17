import { SESSION_ROLE_STANDALONE_APP } from './protocol.js';

const DEFAULT = Object.freeze({ x: 1, y: 0 });
const KEY_STEP = 12;
const DOUBLE_TAP_MS = 350;
const clamp = value => Math.min(1, Math.max(0, value));

export function placementKey(search) {
  const params = new URLSearchParams(search);
  const pkg = params.get('pkg');
  const scope = params.get('role') === SESSION_ROLE_STANDALONE_APP && pkg
    ? 'app.' + encodeURIComponent(pkg) + '.' + (Number(params.get('userId')) || 0)
    : 'desktop';
  return 'opalcast.hud.position.v1.' + scope;
}

export function moveHud(anchor, dx, dy, travel) {
  return {
    x: travel.x > 0 ? clamp(anchor.x + dx / travel.x) : anchor.x,
    y: travel.y > 0 ? clamp(anchor.y + dy / travel.y) : anchor.y,
  };
}

function load(key) {
  try {
    const saved = JSON.parse(localStorage.getItem(key));
    if (Number.isFinite(saved?.x) && Number.isFinite(saved?.y) &&
        saved.x === clamp(saved.x) && saved.y === clamp(saved.y)) return saved;
  } catch {
    // Private mode or invalid stored data: the overlay still works for this window.
  }
  return DEFAULT;
}

// The HUD is a sibling of canvasWrap, never a child of the remote input surface.
// ResizeObserver is the only path that reads layout. Dragging changes only transform.
export function bindPerformanceHud(stage, hud) {
  if (!hud) return;
  const region = hud.parentElement;
  const topControls = stage.querySelectorAll('.receiver-fullscreen-exits, .hidden-toolbar-capture-status');
  const canvas = stage.querySelector('#canvasWrap');
  const key = placementKey(window.location.search);
  let anchor = load(key);
  let travel = { x: 0, y: 0 };
  let drag = null;
  let lastTap = null;

  function render(point) {
    hud.style.transform = 'translate3d(' + Math.round(point.x * travel.x) + 'px,' +
      Math.round(point.y * travel.y) + 'px,0)';
  }

  function commit(next) {
    lastTap = null;
    render(next);
    if (anchor.x === next.x && anchor.y === next.y) return;
    anchor = next;
    try {
      if (next === DEFAULT) localStorage.removeItem(key);
      else localStorage.setItem(key, JSON.stringify(next));
    } catch (error) {
      console.warn('HUD position is available for this window only', error);
    }
  }

  function cancel() {
    drag = lastTap = null;
    hud.classList.remove('dragging');
    render(anchor);
  }

  function resize() {
    if (hud.hidden || stage.hidden || !hud.offsetWidth) { cancel(); return; }
    // Keep both exit actions and active camera/mic/recording indicators clear.
    let reserved = canvas.offsetTop;
    for (const control of topControls) {
      if (control.offsetHeight) reserved = Math.max(reserved, control.offsetTop + control.offsetHeight);
    }
    region.style.setProperty('--hud-clearance', (reserved + 12) + 'px');
    travel = {
      x: Math.max(0, region.clientWidth - hud.offsetWidth),
      y: Math.max(0, region.clientHeight - hud.offsetHeight),
    };
    render(drag?.point ?? anchor);
  }

  const observer = new ResizeObserver(resize);
  for (const element of [region, hud, canvas, ...topControls]) observer.observe(element);
  window.addEventListener('blur', cancel);
  hud.addEventListener('pointerdown', event => {
    if (!event.isPrimary || event.button !== 0 || drag) return;
    event.preventDefault();
    hud.setPointerCapture(event.pointerId);
    drag = { id: event.pointerId, x: event.clientX, y: event.clientY };
  });

  function move(event) {
    if (event.pointerId !== drag?.id) return;
    const dx = event.clientX - drag.x, dy = event.clientY - drag.y;
    const slop = event.pointerType === 'touch' ? 8 : 4;
    if (!drag.point && dx * dx + dy * dy < slop * slop) return;
    if (!drag.point) hud.classList.add('dragging');
    drag.point = moveHud(anchor, dx, dy, travel);
    render(drag.point);
  }
  hud.addEventListener('pointermove', move);
  hud.addEventListener('pointerup', event => {
    if (event.pointerId !== drag?.id) return;
    move(event);
    const point = drag.point;
    drag = null;
    hud.classList.remove('dragging');
    if (point) commit(point);
    else if (lastTap && event.timeStamp - lastTap.time < DOUBLE_TAP_MS &&
      Math.hypot(lastTap.x - event.clientX, lastTap.y - event.clientY) < 20) commit(DEFAULT);
    else lastTap = { time: event.timeStamp, x: event.clientX, y: event.clientY };
  });
  for (const type of ['pointercancel', 'lostpointercapture']) hud.addEventListener(type, event => {
    if (event.pointerId === drag?.id) cancel();
  });

  const steps = {
    ArrowLeft: [-KEY_STEP, 0], ArrowRight: [KEY_STEP, 0],
    ArrowUp: [0, -KEY_STEP], ArrowDown: [0, KEY_STEP],
  };
  hud.addEventListener('keydown', event => {
    event.stopPropagation();
    const step = steps[event.key];
    if (!step && !['Enter', 'Home', ' '].includes(event.key)) return;
    event.preventDefault();
    if (!drag) commit(step ? moveHud(anchor, step[0], step[1], travel) : DEFAULT);
  });
  hud.addEventListener('keyup', event => event.stopPropagation());
  hud.addEventListener('click', event => {
    if (!drag && event.detail === 0) commit(DEFAULT); // Assistive activation.
  });
}
