import { clamp, ease, mix } from '../experience/motion.js';

// Time is independent of viewport height; native scrolling and the scrubber are
// two ways of moving the very same playhead. The last shot has a real hold.
export const LENGTHS = [6, 6.5, 6, 6.5];
export const CUES = LENGTHS.reduce((points, length) => [...points, points.at(-1) + length], [0]);
export const DURATION = CUES.at(-1);
const LAST = LENGTHS.length - 1;
export const timecode = seconds => {
  const t = Math.floor(clamp(seconds+1e-4, 0, DURATION));
  return [Math.floor(t / 60), t % 60].map(value => String(value).padStart(2, '0')).join(':');
};

export function remap(value, input, output) {
  const index = input.findIndex(stop => stop > value);
  if (!index) return output[0];
  if (index === -1) return output.at(-1);
  const i = index - 1;
  return mix(output[i], output[index], (value - input[i]) / (input[index] - input[i]));
}

export function frameAt(time, reduced = false) {
  const seconds = clamp(time, 0, DURATION);
  const shot = Math.min(LAST, CUES.filter(point => point <= seconds).length - 1);
  const phase = (seconds - CUES[shot]) / LENGTHS[shot];
  const dissolve = shot === LAST ? 0 : ease((phase - .67) / .33);
  const active = shot + Number(dissolve > .5);
  const t = reduced ? active : shot + dissolve;
  const crossing = reduced ? 0 : Math.sin(Math.PI * dissolve);
  const presence = reduced ? 1 : 1 - ease((Math.abs(active - t) - .20) / .30);
  return { seconds, shot, phase, active, t, crossing, presence };
}

export function framing(frames, playhead) {
  const i = Math.floor(playhead.t);
  const origin = frames[i];
  const target = frames[Math.min(i + 1, LAST)];
  const k = playhead.t - i;
  const between = property => mix(origin[property], target[property], k);
  return {
    x:between('x'),
    y:between('y'),
    width:between('width'),
    height:between('height'),
  };
}
