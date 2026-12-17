/**
 * Browser Mouse, Multi-Touch, Keyboard (DOM KeyboardEvent.code -> Android KeyEvent.KEYCODE_*),
 * Chinese/CJK IME bridge, Clipboard paste, and Drag-and-Drop File Transfer input controller.
 */

import { KEY_UP, MOUSE_BUTTON_UP, MOUSE_MOVE_ABS, TOUCH_CANCEL, TOUCH_MOVE } from './protocol.js';
import {
  clampImeBridgeCoords,
  detectBrowserVirtualKeyboardDevice,
  domButtonToAndroidMask,
  domButtonsToAndroidMask,
  isAltGraphKeyEvent,
  isImeCompositionOrNonAsciiKey,
  isImeToggleShortcut,
  isModifierDomCode,
  mapClientPointToRemote,
  mapDomKeyboardEvent,
  MAX_EXTENDED_MOUSE_BUTTON,
  resolveWebInputMode,
  shouldPreventDefaultForKeyEvent,
} from './input_keymap.js';
import { attachInputEvents } from './input_events.js';

export {
  META_SHIFT_ON,
  META_ALT_ON,
  META_ALT_LEFT_ON,
  META_SHIFT_LEFT_ON,
  META_CTRL_ON,
  META_CTRL_LEFT_ON,
  META_META_ON,
  META_META_LEFT_ON,
  META_CAPS_LOCK_ON,
  DOM_CODE_TO_ANDROID_KEYCODE,
  domButtonToAndroidMask,
  domButtonsToAndroidMask,
  isAltGraphKeyEvent,
  isModifierDomCode,
  isImeToggleShortcut,
  isImeCompositionOrNonAsciiKey,
  shouldPreventDefaultForKeyEvent,
  isVirtualKeyboardDevice,
  resolveWebInputMode,
  clampImeBridgeCoords,
  mapDomKeyboardEvent,
} from './input_keymap.js';

const MOVE_COALESCE_INTERVAL_MS = 8; // ~120Hz ceiling; prevents 500-1000Hz gaming mice from flooding Wi-Fi/Binder
const ECHO_SUPPRESS_TTL_MS = 180;
const MAX_ECHO_QUEUE_LEN = 64;

const BLOCKING_OVERLAY_IDS = [
  'tofuModalOverlay',
  'lobbyAppsModalOverlay',
  'reloadStandaloneModalOverlay',
  'feedbackModalOverlay',
  'fileManagerOverlay',
  'fmPreviewOverlay',
  'dialerModalOverlay',
  'approvalOverlay',
  'qualityPopover',
  'appsPopover',
];

export function hasBlockingModalOpen() {
  if (typeof document !== 'undefined' && (document.getElementById?.('fmTransferDialog')?.open ||
      document.getElementById?.('companionClipboardDialog')?.open ||
      document.getElementById?.('deviceDashboardDialog')?.open)) return true;
  if (typeof document === 'undefined' || typeof document.getElementById !== 'function') {
    return false;
  }
  for (const id of BLOCKING_OVERLAY_IDS) {
    const el = document.getElementById(id);
    if (el && !el.hidden) {
      return true;
    }
  }
  return false;
}

function defaultScheduleMoveFlush(cb) {
  if (typeof requestAnimationFrame === 'function') {
    return { kind: 'raf', id: requestAnimationFrame(cb) };
  }
  return { kind: 'timeout', id: setTimeout(cb, MOVE_COALESCE_INTERVAL_MS) };
}

function defaultCancelMoveFlush(token) {
  if (!token) return;
  if (token.kind === 'raf' && typeof cancelAnimationFrame === 'function') {
    cancelAnimationFrame(token.id);
  } else if (token.kind === 'timeout') {
    clearTimeout(token.id);
  }
}

export class OpalInputController {
  constructor(canvas, imeInput, {
    getRemoteSize,
    onMouse,
    onTouch,
    onKey,
    onText,
    onImageClipboard,
    onFileDrop,
    onUserGesture,
    onSoftKeyboardStateChange,
    isInputBlocked,
    virtualKeyboardDevice,
    now,
    scheduleMoveFlush,
    cancelMoveFlush,
  }) {
    this.canvas = canvas;
    this.imeInput = imeInput;
    this.getRemoteSize = getRemoteSize;
    this.onMouse = onMouse;
    this.onTouch = onTouch;
    this.onKey = onKey;
    this.onText = onText;
    this.onImageClipboard = onImageClipboard;
    this.onFileDrop = onFileDrop;
    this.onUserGesture = onUserGesture || (() => {});
    this.onSoftKeyboardStateChange = onSoftKeyboardStateChange || (() => {});
    this.isInputBlocked = isInputBlocked || hasBlockingModalOpen;
    this.now = now || (() => (typeof performance !== 'undefined' ? performance.now() : Date.now()));
    this.scheduleMoveFlush = scheduleMoveFlush || defaultScheduleMoveFlush;
    this.cancelMoveFlush = cancelMoveFlush || defaultCancelMoveFlush;

    this.virtualKeyboardDevice = typeof virtualKeyboardDevice === 'boolean'
      ? virtualKeyboardDevice
      : detectBrowserVirtualKeyboardDevice();
    this.softKeyboardOpen = false;
    this.suppressedEchoQueue = [];

    this.enabled = false;
    this.composing = false;
    this.imeConsumedCodes = new Set();
    this.lastCompositionEndAt = 0;
    this.lastCompositionCommitText = '';
    this.lastCapsLockState = false;
    this.primaryLeftAsTouch = false; // Physical mice preserve button events; touch emulation is opt-in.
    this.primaryTouchPointerId = null;
    this.lastTouchPt = null;
    this.pressedMouseButtons = 0;
    this.lastMousePt = null;
    this.pressedKeys = new Map();
    this.activeTouches = new Map();
    this.pendingMove = null;
    this.lastMoveSentAt = -MOVE_COALESCE_INTERVAL_MS;
    this.moveFlushHandle = null;
    this.isMac = /Mac|iPhone|iPad/.test(
      (typeof navigator !== 'undefined' && (navigator.platform || navigator.userAgent)) || ''
    );
    this.boundHandlers = [];
    this.applyImeInputMode(this.virtualKeyboardDevice ? 'none' : 'text');
  }

  queueCoalescedMove(move) {
    this.pendingMove = move;
    const elapsed = this.now() - this.lastMoveSentAt;
    if (elapsed >= MOVE_COALESCE_INTERVAL_MS && this.moveFlushHandle === null) {
      this.flushPendingMove();
      return;
    }
    if (this.moveFlushHandle === null) {
      this.moveFlushHandle = this.scheduleMoveFlush(() => {
        this.moveFlushHandle = null;
        this.flushPendingMove();
      });
    }
  }

  flushPendingMove() {
    if (this.moveFlushHandle !== null) {
      this.cancelMoveFlush(this.moveFlushHandle);
      this.moveFlushHandle = null;
    }
    const move = this.pendingMove;
    this.pendingMove = null;
    if (!move || !this.enabled) return;
    this.lastMoveSentAt = this.now();
    if (move.kind === 'mouse') {
      this.onMouse(MOUSE_MOVE_ABS, move.x, move.y, move.buttons, 0, 0, 0);
    } else if (move.kind === 'touch') {
      this.onTouch(TOUCH_MOVE, 0, move.pointers);
    }
  }

  cancelPendingMove() {
    if (this.moveFlushHandle !== null) {
      this.cancelMoveFlush(this.moveFlushHandle);
      this.moveFlushHandle = null;
    }
    this.pendingMove = null;
  }

  setPrimaryLeftAsTouch(useTouch) {
    if (this.primaryLeftAsTouch === Boolean(useTouch)) return;
    this.flushPendingMove();
    this.releaseMouseButtons();
    if (this.primaryTouchPointerId !== null && this.lastTouchPt) {
      this.onTouch(TOUCH_CANCEL, 0, [{ pointerId: 0, x: this.lastTouchPt.x, y: this.lastTouchPt.y, pressure: 0 }]);
      this.primaryTouchPointerId = null;
    }
    this.primaryLeftAsTouch = Boolean(useTouch);
  }

  releaseMouseButtons(ptOverride = null) {
    if (this.pressedMouseButtons === 0) return;
    const pt = ptOverride || this.lastMousePt || { x: 0, y: 0 };
    let remaining = this.pressedMouseButtons;
    this.pressedMouseButtons = 0;
    if (!this.enabled) return;
    for (let bit = 0; bit <= MAX_EXTENDED_MOUSE_BUTTON && remaining !== 0; bit++) {
      const mask = 1 << bit;
      if ((remaining & mask) === 0) continue;
      remaining &= ~mask;
      this.onMouse(MOUSE_BUTTON_UP, pt.x, pt.y, remaining, mask, 0, 0);
    }
  }

  releaseHeldModifiers(codes) {
    for (const code of codes) {
      const entry = this.pressedKeys.get(code);
      if (!entry) continue;
      this.pressedKeys.delete(code);
      this.imeConsumedCodes.add(code);
      if (this.enabled) {
        this.onKey(KEY_UP, entry.androidKeyCode, 0, 0);
      }
    }
  }

  releaseAllInputs() {
    this.cancelPendingMove();

    if (this.primaryTouchPointerId !== null) {
      this.primaryTouchPointerId = null;
      if (this.enabled && this.lastTouchPt) {
        this.onTouch(TOUCH_CANCEL, 0, [{ pointerId: 0, x: this.lastTouchPt.x, y: this.lastTouchPt.y, pressure: 0 }]);
      }
    }

    if (this.activeTouches.size > 0) {
      const cancelled = Array.from(this.activeTouches.values()).map((p) => ({ ...p, pressure: 0 }));
      this.activeTouches.clear();
      if (this.enabled && cancelled.length > 0) {
        this.onTouch(TOUCH_CANCEL, 0, cancelled);
      }
    }

    this.releaseMouseButtons();

    if (this.pressedKeys.size > 0) {
      const held = Array.from(this.pressedKeys.values());
      this.pressedKeys.clear();
      if (this.enabled) {
        // Release non-modifiers first, then modifiers last for clean Android key state transitions.
        for (const entry of held) {
          if (!entry.isModifier) this.onKey(KEY_UP, entry.androidKeyCode, 0, 0);
        }
        for (const entry of held) {
          if (entry.isModifier) this.onKey(KEY_UP, entry.androidKeyCode, 0, 0);
        }
      }
    }

    this._resetImeCompositionState(true);
  }

  _setComposingVisual(active) {
    this.imeInput?.classList?.toggle?.('ime-composing', Boolean(active));
  }

  _resetImeCompositionState(clearEchoes = false) {
    this.composing = false;
    this.imeConsumedCodes.clear();
    if (clearEchoes) {
      this.suppressedEchoQueue.length = 0;
      this.lastCompositionCommitText = '';
      this.lastCompositionEndAt = 0;
    }
    this._setComposingVisual(false);
    if (this.imeInput) {
      this.imeInput.value = '';
    }
  }

  _enqueueSuppressedEcho(char, nowMs) {
    this.suppressedEchoQueue.push({ char, at: nowMs });
    if (this.suppressedEchoQueue.length > MAX_ECHO_QUEUE_LEN) {
      this.suppressedEchoQueue.splice(0, this.suppressedEchoQueue.length - MAX_ECHO_QUEUE_LEN);
    }
  }

  _stripSuppressedEchoPrefix(val, nowMs) {
    while (
      this.suppressedEchoQueue.length > 0
      && (nowMs - this.suppressedEchoQueue[0].at) >= ECHO_SUPPRESS_TTL_MS
    ) {
      this.suppressedEchoQueue.shift();
    }
    let idx = 0;
    while (idx < val.length && this.suppressedEchoQueue.length > 0) {
      if (this.suppressedEchoQueue[0].char === val[idx]) {
        this.suppressedEchoQueue.shift();
        idx++;
      } else {
        break;
      }
    }
    return idx > 0 ? val.slice(idx) : val;
  }

  attach() {
    attachInputEvents(this);
  }

  applyImeInputMode(mode) {
    if (!this.imeInput) return;
    if (typeof this.imeInput.setAttribute === 'function') {
      this.imeInput.setAttribute('inputmode', mode);
    }
    try {
      this.imeInput.inputMode = mode;
    } catch {
      // Ignore read-only stub in tests
    }
  }

  setEnabled(enabled) {
    const nextEnabled = Boolean(enabled);
    if (!nextEnabled) {
      this.releaseAllInputs();
      this.enabled = false;
      this.dismissSoftKeyboard();
      return;
    }
    this.enabled = true;
    if (this.virtualKeyboardDevice) {
      this.applyImeInputMode('none');
    } else {
      this.applyImeInputMode('text');
      this.focusIme();
    }
  }

  /**
   * Passive background focus for desktop hardware CJK IME.
   * On tablets / touch devices (`virtualKeyboardDevice === true`), this intentionally avoids
   * focusing `#imeBridge` unless the user or remote app explicitly requested the soft keyboard,
   * preventing the virtual keyboard from popping up on every tap or toolbar button click.
   */
  focusIme() {
    if (!this.enabled || !this.imeInput) return;
    if (this.virtualKeyboardDevice && !this.softKeyboardOpen) return;
    if (typeof document !== 'undefined' && document.activeElement !== this.imeInput) {
      this.imeInput.focus({ preventScroll: true });
    }
  }

  openSoftKeyboard(androidInputType = 0) {
    if (!this.enabled || !this.imeInput) return false;
    const mode = resolveWebInputMode(androidInputType);
    this.applyImeInputMode(mode);
    this.softKeyboardOpen = true;
    this.imeInput.focus({ preventScroll: true });
    this.onSoftKeyboardStateChange(true);
    return true;
  }

  dismissSoftKeyboard() {
    const wasOpen = this.softKeyboardOpen;
    this.softKeyboardOpen = false;
    if (this.imeInput && this.virtualKeyboardDevice) {
      this.applyImeInputMode('none');
      if (typeof document !== 'undefined' && document.activeElement === this.imeInput) {
        this.imeInput.blur();
      }
    }
    if (wasOpen) {
      this.onSoftKeyboardStateChange(false);
    }
  }

  toggleSoftKeyboard() {
    if (this.softKeyboardOpen) {
      this.dismissSoftKeyboard();
      return false;
    }
    return this.openSoftKeyboard(0);
  }

  positionImeBridge(clientX, clientY) {
    if (!this.imeInput || !this.imeInput.style || typeof window === 'undefined') return;
    const boxW = Number(this.imeInput.offsetWidth) || 220;
    const boxH = Number(this.imeInput.offsetHeight) || 32;
    const { left, top } = clampImeBridgeCoords(
      clientX,
      clientY + 6,
      window.innerWidth,
      window.innerHeight,
      16,
      boxW,
      boxH
    );
    this.imeInput.style.left = `${left}px`;
    this.imeInput.style.top = `${top}px`;
  }

  handleRemoteImeRequest(show, inputType = 0) {
    if (!this.enabled) return;
    if (show) {
      if (this.virtualKeyboardDevice) {
        this.openSoftKeyboard(inputType);
      } else {
        this.focusIme();
      }
    } else if (this.virtualKeyboardDevice) {
      this.dismissSoftKeyboard();
    }
  }

  mapClientPoint(clientX, clientY) {
    const rect = this.canvas.getBoundingClientRect();
    const { width: rw, height: rh } = this.getRemoteSize();
    return mapClientPointToRemote(rect, rw, rh, clientX, clientY);
  }

  detach() {
    this.releaseAllInputs();
    for (const [el, type, fn, opts] of this.boundHandlers) {
      el.removeEventListener(type, fn, opts);
    }
    this.boundHandlers.length = 0;
  }
}
