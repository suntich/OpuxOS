import { fitDimensionsToMaxBounds, normalizeCastWireDpi } from './protocol.js';

const BASE_ANDROID_DPI = 160;
const MAX_BACKING_SCALE = 2;
const MIN_ENCODER_EDGE = 480;

export function receiverViewportDpi(encoded, canvas) {
  const { width, height } = encoded;
  const values = [width, height, canvas?.width, canvas?.height];
  if (!values.every(value => Number.isFinite(value) && value > 0)) return 0;
  // Use the visible aspect-fit content, not the letterboxed area. CSS pixels
  // already reflect OS/browser presentation scale; DPR only determines the pixel budget.
  const pixelsPerLogicalUnit = Math.max(width / canvas.width, height / canvas.height);
  return normalizeCastWireDpi(BASE_ANDROID_DPI * pixelsPerLogicalUnit);
}

export function fitReceiverViewport(canvas, pixelRatio, maxBounds) {
  const { width, height } = canvas;
  const dpr = Number.isFinite(pixelRatio) && pixelRatio > 0 ? Math.min(pixelRatio, MAX_BACKING_SCALE) : 1;
  const scale = Math.max(dpr, MIN_ENCODER_EDGE / Math.min(width, height));
  return fitDimensionsToMaxBounds(width * scale, height * scale, maxBounds.width, maxBounds.height, 8);
}

/** Re-arm on monitor/zoom changes even when ResizeObserver sees identical CSS dimensions. */
export function observeReceiverPixelRatio(view, onChange) {
  let query;
  let ratio = view.devicePixelRatio;
  function watch() {
    query?.removeEventListener?.('change', changed);
    query = Number.isFinite(ratio) && ratio > 0
      ? view.matchMedia?.(`(resolution: ${ratio}dppx)`) : null;
    query?.addEventListener?.('change', changed);
  }
  function changed() {
    if (ratio === view.devicePixelRatio) return;
    ratio = view.devicePixelRatio;
    watch();
    onChange();
  }
  watch();
  // The window's resize event is also useful on hosts that update DPR without
  // dispatching a resolution media-query notification or start without DPR.
  view.addEventListener?.('resize', changed);
  return () => {
    query?.removeEventListener?.('change', changed);
    view.removeEventListener?.('resize', changed);
  };
}
