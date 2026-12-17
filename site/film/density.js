// Target display pixels, not CSS dimensions. The physical drawing buffer
// tracks zoom on a retina display but avoids overcommitting a 4K panel.
export function outputRatio(width,height,dpr) {
  const requested=Math.max(1.45,Math.min(3,dpr));
  const budget=Math.max(5_100_000,Math.min(8_300_000,width*height));
  return Math.min(requested,Math.sqrt(budget/Math.max(1,width*height)));
}

// Text/pictograms are drawn at the original design coordinates. A wide tablet
// and the detached app layers need different sampling densities because the
// latter can move closer to the camera. Use tiers, not a reraster on each px.
export function artworkTier(width,height,dpr) {
  const pixels=Math.min(width*.83,height*1.39)*outputRatio(width,height,dpr);
  return pixels>2360 ? 2 : pixels>1730 ? 1.5 : pixels>1140 ? 1.25 : 1;
}
