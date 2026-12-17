// A locally OPEN WebSocket to the Tauri tunnel does not prove the Android
// peer is reachable. Allow 36 s of consecutive unanswered *sent* probes;
// delayed timers, sleep, clock changes and local backpressure break the run.
const PROBE_WINDOW_MS = 36_000;

export class DesktopHeartbeat {
  constructor(periodMs) {
    this.periodMs = periodMs;
    this.limit = Math.ceil(PROBE_WINDOW_MS / periodMs);
    this.lastTick = null;
    this.unanswered = 0;
  }

  received() {
    this.unanswered = 0;
  }

  probe(socket, send) {
    if (socket.readyState !== WebSocket.OPEN) return false;
    const now = Date.now();
    const gap = now - this.lastTick;
    this.lastTick = now;
    if (gap < this.periodMs / 2 || gap > this.periodMs * 1.5) this.unanswered = 0;
    if (socket.bufferedAmount > 0) {
      this.unanswered = 0;
      return true;
    }
    if (this.unanswered >= this.limit) return false;
    if (send() !== false) this.unanswered++;
    else this.unanswered = 0;
    return true;
  }
}
