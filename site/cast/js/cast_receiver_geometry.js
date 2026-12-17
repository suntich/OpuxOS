import { normalizeCastWireDpi, SESSION_ROLE_STANDALONE_APP } from './protocol.js';
import { fitReceiverViewport, receiverViewportDpi } from './cast_receiver_density.js';
import { resolvePopoutLaunchGeometry } from './standalone_prefs.js';

const requestedBySocket = new WeakMap();

export function rememberReceiverGeometry(socket, { width, height, dpi }) {
  if (socket) requestedBySocket.set(socket, { width, height, dpi });
}

export function sameReceiverGeometry(socket, geometry) {
  const previous = requestedBySocket.get(socket);
  return previous?.width === geometry.width && previous.height === geometry.height && previous.dpi === geometry.dpi;
}

export function resolveDesktopReceiverGeometry({ viewport, pixelRatio, preset, fullscreen, wired, manualDpi }) {
  let encoded;
  if (!fullscreen && preset && preset !== 'auto') {
    const [width, height] = preset.split('x').map(Number);
    if (width > 0 && height > 0) encoded = { width, height };
  }
  encoded ??= fitReceiverViewport(viewport || { width: 1280, height: 720 }, pixelRatio,
    wired ? { width: 3840, height: 2160 } : { width: 2560, height: 1600 });
  return { ...encoded, dpi: manualDpi > 0 ? normalizeCastWireDpi(manualDpi) : receiverViewportDpi(encoded, viewport) };
}

export function readCastReceiverGeometry(app) {
  const rect = document.getElementById('canvasWrap')?.getBoundingClientRect?.();
  // No physical display API is required: fall back to the ordinary CSS view if
  // the preview is hidden before HELLO; if DPR is unavailable it defaults to 1.
  const viewport = rect?.width > 0 && rect?.height > 0
    ? { width: rect.width, height: rect.height }
    : (window.innerWidth > 0 && window.innerHeight > 0
      ? { width: window.innerWidth, height: window.innerHeight } : null);
  const pixelRatio = window.devicePixelRatio;
  if (app.sessionRole === SESSION_ROLE_STANDALONE_APP) {
    const geo = resolvePopoutLaunchGeometry(app.standalone.getCurrentStandalonePref(), { viewport, pixelRatio });
    return { width: geo.streamWidth, height: geo.streamHeight, dpi: geo.dpi };
  }
  return resolveDesktopReceiverGeometry({
    viewport, pixelRatio, preset: app.resizeMode, fullscreen: app.isStageFullscreen?.() === true,
    wired: app.transportMode === 'usb', manualDpi: Number(document.getElementById('liveDpiSelect')?.value) || 0,
  });
}
