// All snap distances are logical pixels. Native window coordinates remain physical
// until placement, so a monitor left of the primary display keeps its negative x.
export const SNAP_DISTANCE = 24;
const RELEASE_DISTANCE = 36;
const EDGES = ['left', 'right', 'top', 'bottom'];
const GRAB_WIDTH = 56;
const GRAB_HEIGHT = 28;
const PEEK_DEPTH = 24;
const PREVIEW_LONG_SIDE = 232;
const PREVIEW_MIN_WIDTH = 156;
const PREVIEW_MIN_HEIGHT = 88;
const clamp = (x, min, max) => Math.max(min, Math.min(max, x));

export function snapEdge(frame, area, previous = '', scale = 1) {
  const distance = {
    left: frame.x - area.x,
    right: area.x + area.width - frame.x - frame.width,
    top: frame.y - area.y,
    bottom: area.y + area.height - frame.y - frame.height,
  };
  const nearest = EDGES.reduce((a, b) => distance[a] <= distance[b] ? a : b);
  if (distance[nearest] <= SNAP_DISTANCE * scale) return nearest;
  return EDGES.includes(previous) && distance[previous] <= RELEASE_DISTANCE * scale ? previous : '';
}

export function readAnchor(value) {
  if (!value || !Number.isFinite(value.x) || !Number.isFinite(value.y)) {
    return { x: .5, y: 0, edge: 'top' };
  }
  return { x: clamp(value.x, 0, 1), y: clamp(value.y, 0, 1),
    edge: EDGES.includes(value.edge) ? value.edge : '' };
}

export function handleRect(anchor, viewport) {
  const { edge } = anchor;
  const side = edge === 'left' || edge === 'right';
  const width = Math.min(viewport.width, side ? PEEK_DEPTH : GRAB_WIDTH);
  const height = Math.min(viewport.height, side ? GRAB_WIDTH : edge ? PEEK_DEPTH : GRAB_HEIGHT);
  const x = edge === 'left' ? 0 : edge === 'right' ? 1 : anchor.x;
  const y = edge === 'top' ? 0 : edge === 'bottom' ? 1 : anchor.y;
  return { x: x * (viewport.width - width), y: y * (viewport.height - height), width, height };
}

// Use the same free handle footprint throughout a gesture; rotating the tip live
// would move the grab point under the user's finger on every edge crossing.
export function moveHandle(origin, dx, dy, viewport) {
  const rect = handleRect(origin, viewport);
  const normalized = (center, size, grip) =>
    size > grip ? clamp((center - grip / 2) / (size - grip), 0, 1) : .5;
  const free = {
    x: normalized(rect.x + rect.width / 2 + dx, viewport.width, GRAB_WIDTH),
    y: normalized(rect.y + rect.height / 2 + dy, viewport.height, GRAB_HEIGHT),
    edge: '',
  };
  const frame = handleRect(free, viewport);
  const edge = snapEdge(frame, { ...viewport, x: 0, y: 0 }, origin.edge);
  return { free, snapped: dockAnchor(free, edge) };
}

export function dockAnchor(anchor, edge) {
  const x = edge === 'left' ? 0 : edge === 'right' ? 1 : anchor.x;
  const y = edge === 'top' ? 0 : edge === 'bottom' ? 1 : anchor.y;
  return { x, y, edge };
}

function centeredFrame(center, width, height, area) {
  const x = clamp(Math.round(center.x - width / 2), area.x, area.x + area.width - width);
  const y = clamp(Math.round(center.y - height / 2), area.y, area.y + area.height - height);
  return { x, y, width, height };
}

const midpoint = frame => ({ x: frame.x + frame.width / 2, y: frame.y + frame.height / 2 });

export function previewFrame(bounds, edge, aspect) {
  const { area, frame, scale, chrome } = bounds;
  const videoAspect = Number.isFinite(aspect) && aspect > 0 ? aspect : 1;
  const width = clamp(PREVIEW_LONG_SIDE * videoAspect, PREVIEW_MIN_WIDTH, PREVIEW_LONG_SIDE);
  const height = clamp(PREVIEW_LONG_SIDE / videoAspect, PREVIEW_MIN_HEIGHT, PREVIEW_LONG_SIDE);
  const center = midpoint(frame);
  // Keep the native title bar and its minimize/close affordances inside the work area.
  if (edge === 'left' || edge === 'right') center.x = area.x + (edge === 'right' ? area.width : 0);
  if (edge === 'top' || edge === 'bottom') center.y = area.y + (edge === 'bottom' ? area.height : 0);
  return centeredFrame(center, Math.min(area.width, Math.round(width * scale) + chrome.width),
    Math.min(area.height, Math.round(height * scale) + chrome.height), area);
}

export function restoreFrame(saved, target, atDrop = false) {
  const { area, scale } = target;
  const width = Math.round(saved.frame.width * scale / saved.scale);
  const height = Math.round(saved.frame.height * scale / saved.scale);
  return centeredFrame(midpoint(atDrop ? target.frame : saved.frame),
    Math.min(width, area.width), Math.min(height, area.height), area);
}
