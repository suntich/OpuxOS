import {
  KEY_DOWN,
  KEY_UP,
  MOUSE_BUTTON_DOWN,
  MOUSE_BUTTON_UP,
  MOUSE_HOVER_EXIT,
  MOUSE_SCROLL,
  TOUCH_CANCEL,
  TOUCH_DOWN,
  TOUCH_POINTER_DOWN,
  TOUCH_POINTER_UP,
  TOUCH_UP,
} from './protocol.js';
import {
  domButtonToAndroidMask,
  domButtonsToAndroidMask,
  isAltGraphKeyEvent,
  isImeCompositionOrNonAsciiKey,
  isImeToggleShortcut,
  isModifierDomCode,
  mapDomKeyboardEvent,
  shouldPreventDefaultForKeyEvent,
} from './input_keymap.js';

const COMPOSITION_DEDUP_WINDOW_MS = 120;
const SAFARI_POST_COMP_ENTER_WINDOW_MS = 50;
const PASTE_MODIFIER_CODES = ['ControlLeft', 'ControlRight', 'MetaLeft', 'MetaRight'];

async function convertImageFileToPngBytes(file) {
  if (!file) return null;
  if (file.type === 'image/png') {
    return new Uint8Array(await file.arrayBuffer());
  }
  if (typeof createImageBitmap !== 'function' || typeof document === 'undefined') {
    return null;
  }
  const bitmap = await createImageBitmap(file);
  try {
    const canvas = document.createElement('canvas');
    canvas.width = bitmap.width;
    canvas.height = bitmap.height;
    const ctx = canvas.getContext('2d');
    if (!ctx) return null;
    ctx.drawImage(bitmap, 0, 0);
    const pngBlob = await new Promise((resolve) => canvas.toBlob(resolve, 'image/png'));
    if (!pngBlob) return null;
    return new Uint8Array(await pngBlob.arrayBuffer());
  } finally {
    try { bitmap.close(); } catch {}
  }
}

export function attachInputEvents(controller) {
    const add = (el, type, fn, opts) => {
      if (!el || typeof el.addEventListener !== 'function') return;
      el.addEventListener(type, fn, opts);
      controller.boundHandlers.push([el, type, fn, opts]);
    };

    add(controller.canvas, 'contextmenu', (e) => {
      if (controller.enabled) e.preventDefault();
    });

    const preventAuxMouseDefault = (e) => {
      if (!controller.enabled) return;
      if (e.button === 1 || e.button >= 3) {
        e.preventDefault();
      }
    };
    add(controller.canvas, 'auxclick', preventAuxMouseDefault);
    add(controller.canvas, 'mousedown', preventAuxMouseDefault);
    add(controller.canvas, 'mouseup', preventAuxMouseDefault);

    add(controller.canvas, 'pointerdown', (e) => {
      if (!controller.enabled || e.pointerType === 'touch') return;
      controller.onUserGesture();
      e.preventDefault();
      controller.flushPendingMove();
      try { controller.canvas.setPointerCapture(e.pointerId); } catch {}
      const pt = controller.mapClientPoint(e.clientX, e.clientY);
      if (!pt) return;

      if (controller.primaryLeftAsTouch && e.button === 0) {
        controller.primaryTouchPointerId = e.pointerId;
        controller.lastTouchPt = pt;
        controller.onTouch(TOUCH_DOWN, 0, [{ pointerId: 0, x: pt.x, y: pt.y, pressure: 1.0 }]);
      } else {
        const actionButton = domButtonToAndroidMask(e.button);
        if (!actionButton || (controller.pressedMouseButtons & actionButton)) return;
        controller.lastMousePt = pt;
        controller.pressedMouseButtons |= actionButton;
        controller.onMouse(
          MOUSE_BUTTON_DOWN,
          pt.x,
          pt.y,
          domButtonsToAndroidMask(e.buttons) | controller.pressedMouseButtons,
          actionButton,
          0,
          0
        );
      }
      if (controller.composing) {
        controller._resetImeCompositionState(false);
      }
      if (e.pointerType === 'mouse' && controller.virtualKeyboardDevice && !controller.softKeyboardOpen) {
        controller.applyImeInputMode('text');
      }
      controller.positionImeBridge(e.clientX, e.clientY);
      controller.focusIme();
    });

    add(controller.canvas, 'pointermove', (e) => {
      if (!controller.enabled || e.pointerType === 'touch') return;
      const pt = controller.mapClientPoint(e.clientX, e.clientY);
      if (!pt) return;
      if (controller.primaryTouchPointerId === e.pointerId) {
        if ((e.buttons & 1) === 0) {
          controller.flushPendingMove();
          controller.primaryTouchPointerId = null;
          controller.lastTouchPt = pt;
          controller.onTouch(TOUCH_UP, 0, [{ pointerId: 0, x: pt.x, y: pt.y, pressure: 0 }]);
          return;
        }
        controller.lastTouchPt = pt;
        controller.queueCoalescedMove({
          kind: 'touch',
          pointers: [{ pointerId: 0, x: pt.x, y: pt.y, pressure: 1.0 }],
        });
        return;
      }
      controller.lastMousePt = pt;
      controller.queueCoalescedMove({
        kind: 'mouse',
        x: pt.x,
        y: pt.y,
        buttons: domButtonsToAndroidMask(e.buttons),
      });
    });

    const endPrimaryTouch = (e, cancelled) => {
      if (controller.primaryTouchPointerId !== e.pointerId) return false;
      controller.flushPendingMove();
      controller.primaryTouchPointerId = null;
      const pt = controller.mapClientPoint(e.clientX, e.clientY) || controller.lastTouchPt;
      if (pt) {
        controller.lastTouchPt = pt;
        controller.onTouch(cancelled ? TOUCH_CANCEL : TOUCH_UP, 0, [{ pointerId: 0, x: pt.x, y: pt.y, pressure: 0 }]);
      }
      return true;
    };

    add(controller.canvas, 'pointerup', (e) => {
      if (!controller.enabled || e.pointerType === 'touch') return;
      e.preventDefault();
      if (endPrimaryTouch(e, false)) return;
      controller.flushPendingMove();
      const pt = controller.mapClientPoint(e.clientX, e.clientY) || controller.lastMousePt;
      if (!pt) return;
      const actionButton = domButtonToAndroidMask(e.button);
      if (!actionButton || !(controller.pressedMouseButtons & actionButton)) return;
      controller.lastMousePt = pt;
      controller.pressedMouseButtons &= ~actionButton;
      controller.onMouse(
        MOUSE_BUTTON_UP,
        pt.x,
        pt.y,
        domButtonsToAndroidMask(e.buttons),
        actionButton,
        0,
        0
      );
    });

    add(controller.canvas, 'pointercancel', (e) => {
      if (e.pointerType === 'touch') return;
      if (!endPrimaryTouch(e, true)) {
        controller.flushPendingMove();
        controller.releaseMouseButtons(controller.mapClientPoint(e.clientX, e.clientY));
      }
    });

    add(controller.canvas, 'lostpointercapture', (e) => {
      if (e.pointerType === 'touch') return;
      if (!endPrimaryTouch(e, false)) {
        controller.flushPendingMove();
        controller.releaseMouseButtons(controller.mapClientPoint(e.clientX, e.clientY));
      }
    });

    add(controller.canvas, 'pointerleave', (e) => {
      if (!controller.enabled || e.pointerType === 'touch' || e.buttons !== 0 || controller.primaryTouchPointerId !== null) return;
      controller.flushPendingMove();
      const pt = controller.mapClientPoint(e.clientX, e.clientY);
      if (pt) controller.onMouse(MOUSE_HOVER_EXIT, pt.x, pt.y, 0, 0, 0, 0);
    });

    add(
      controller.canvas,
      'wheel',
      (e) => {
        if (!controller.enabled) return;
        e.preventDefault();
        controller.flushPendingMove();
        const pt = controller.mapClientPoint(e.clientX, e.clientY);
        if (!pt) return;
        // Android AXIS_VSCROLL positive scrolls up; invert DOM deltaY and normalize tick size
        const scale = e.deltaMode === 1 ? 1.0 : 1 / 48;
        const hScroll = Math.max(-8, Math.min(8, -e.deltaX * scale));
        const vScroll = Math.max(-8, Math.min(8, -e.deltaY * scale));
        controller.onMouse(MOUSE_SCROLL, pt.x, pt.y, 0, 0, hScroll, vScroll);
      },
      { passive: false }
    );

    // Multi-touch support for touchscreens / tablets (incremental Android MotionEvent sequencing)
    const emitTouch = (ev, type) => {
      if (!controller.enabled) return;
      controller.onUserGesture();
      ev.preventDefault();

      if (type === 'start') {
        controller.flushPendingMove();
        const changedIds = new Set();
        for (let i = 0; i < ev.changedTouches.length; i++) {
          changedIds.add(ev.changedTouches[i].identifier);
        }
        // Sync coordinates of already-down fingers before adding new fingers one-by-one.
        const nextExisting = new Map();
        for (let i = 0; i < ev.touches.length; i++) {
          const t = ev.touches[i];
          if (changedIds.has(t.identifier)) continue;
          const pt = controller.mapClientPoint(t.clientX, t.clientY);
          if (pt) nextExisting.set(t.identifier, { pointerId: t.identifier, x: pt.x, y: pt.y, pressure: t.force || 1.0 });
        }
        controller.activeTouches = nextExisting;

        if (ev.changedTouches.length > 0) {
          controller.positionImeBridge(ev.changedTouches[0].clientX, ev.changedTouches[0].clientY);
        }
        for (let i = 0; i < ev.changedTouches.length; i++) {
          const ct = ev.changedTouches[i];
          const pt = controller.mapClientPoint(ct.clientX, ct.clientY);
          if (!pt) continue;
          controller.activeTouches.set(ct.identifier, { pointerId: ct.identifier, x: pt.x, y: pt.y, pressure: ct.force || 1.0 });
          const pointers = Array.from(controller.activeTouches.values());
          const idx = pointers.findIndex((p) => p.pointerId === ct.identifier);
          if (idx < 0) continue;
          const action = pointers.length === 1 ? TOUCH_DOWN : TOUCH_POINTER_DOWN;
          controller.onTouch(action, idx, pointers);
        }
      } else if (type === 'move') {
        const nextActive = new Map();
        for (let i = 0; i < ev.touches.length; i++) {
          const t = ev.touches[i];
          const pt = controller.mapClientPoint(t.clientX, t.clientY);
          if (pt) nextActive.set(t.identifier, { pointerId: t.identifier, x: pt.x, y: pt.y, pressure: t.force || 1.0 });
        }
        controller.activeTouches = nextActive;
        const activeList = Array.from(controller.activeTouches.values());
        if (activeList.length > 0) {
          controller.queueCoalescedMove({ kind: 'touch', pointers: activeList });
        }
      } else {
        controller.flushPendingMove();
        // Rebuild full active snapshot including still-down touches + all lifting/cancelling touches.
        const working = new Map();
        for (let i = 0; i < ev.touches.length; i++) {
          const t = ev.touches[i];
          const pt = controller.mapClientPoint(t.clientX, t.clientY);
          if (pt) working.set(t.identifier, { pointerId: t.identifier, x: pt.x, y: pt.y, pressure: t.force || 1.0 });
        }
        for (let i = 0; i < ev.changedTouches.length; i++) {
          const ct = ev.changedTouches[i];
          const pt = controller.mapClientPoint(ct.clientX, ct.clientY);
          if (pt) working.set(ct.identifier, { pointerId: ct.identifier, x: pt.x, y: pt.y, pressure: 0 });
        }

        if (type === 'cancel') {
          const all = Array.from(working.values()).map((p) => ({ ...p, pressure: 0 }));
          if (all.length > 0) {
            controller.onTouch(TOUCH_CANCEL, 0, all);
          }
          for (let i = 0; i < ev.changedTouches.length; i++) {
            working.delete(ev.changedTouches[i].identifier);
          }
          controller.activeTouches = working;
          return;
        }

        // Lift fingers incrementally so only the final finger emits TOUCH_UP.
        for (let i = 0; i < ev.changedTouches.length; i++) {
          const ct = ev.changedTouches[i];
          const pointers = Array.from(working.values());
          const idx = pointers.findIndex((p) => p.pointerId === ct.identifier);
          if (idx < 0) continue;
          const action = pointers.length === 1 ? TOUCH_UP : TOUCH_POINTER_UP;
          controller.onTouch(action, idx, pointers);
          working.delete(ct.identifier);
        }
        controller.activeTouches = working;
      }
    };
    add(controller.canvas, 'touchstart', (e) => emitTouch(e, 'start'), { passive: false });
    add(controller.canvas, 'touchmove', (e) => emitTouch(e, 'move'), { passive: false });
    add(controller.canvas, 'touchend', (e) => emitTouch(e, 'end'), { passive: false });
    add(controller.canvas, 'touchcancel', (e) => emitTouch(e, 'cancel'), { passive: false });

    // Keyboard & CJK IME bridge
    add(controller.imeInput, 'compositionstart', () => {
      controller.composing = true;
      controller._setComposingVisual(Boolean(controller.imeInput?.value));
    });
    add(controller.imeInput, 'compositionupdate', (e) => {
      if (!controller.enabled) return;
      controller.composing = true;
      const preview = (e && typeof e.data === 'string' && e.data.length > 0) ? e.data : (controller.imeInput?.value || '');
      controller._setComposingVisual(Boolean(preview));
    });
    add(controller.imeInput, 'compositionend', (e) => {
      controller.composing = false;
      controller.imeConsumedCodes.clear();
      controller._setComposingVisual(false);
      controller.lastCompositionEndAt = controller.now();
      const text = e.data || controller.imeInput.value;
      controller.imeInput.value = '';
      controller.lastCompositionCommitText = text || '';
      if (controller.enabled && text) {
        controller.onText(text, true);
      }
    });
    add(controller.imeInput, 'compositioncancel', () => {
      controller._resetImeCompositionState(false);
    });
    add(controller.imeInput, 'input', (e) => {
      if (controller.composing || e?.isComposing || e?.inputType === 'insertCompositionText' || !controller.enabled) {
        return;
      }
      const val = controller.imeInput.value;
      if (!val) return;
      controller.imeInput.value = '';
      const nowMs = controller.now();
      if (
        controller.lastCompositionCommitText
        && val === controller.lastCompositionCommitText
        && (nowMs - controller.lastCompositionEndAt) < COMPOSITION_DEDUP_WINDOW_MS
      ) {
        controller.lastCompositionCommitText = '';
        return;
      }
      const remainder = controller._stripSuppressedEchoPrefix(val, nowMs);
      if (!remainder) return;
      // Commit CJK/non-ASCII punctuation, AltGr characters, and mobile/tablet soft-keyboard text.
      controller.onText(remainder, true);
    });
    add(controller.imeInput, 'blur', () => {
      controller._resetImeCompositionState(true);
      if (controller.virtualKeyboardDevice && controller.softKeyboardOpen) {
        controller.softKeyboardOpen = false;
        controller.applyImeInputMode('none');
        controller.onSoftKeyboardStateChange(false);
      }
    });
    add(controller.imeInput, 'paste', async (e) => {
      if (!controller.enabled) return;
      const dt = e.clipboardData;
      if (!dt) return;
      controller.releaseHeldModifiers(PASTE_MODIFIER_CODES);
      const imgItem = Array.from(dt.items || []).find((it) => it.type && it.type.startsWith('image/'));
      if (imgItem && controller.onImageClipboard) {
        e.preventDefault();
        const file = imgItem.getAsFile();
        if (file) {
          try {
            const buf = await convertImageFileToPngBytes(file);
            if (buf && buf.byteLength > 0) {
              controller.onImageClipboard(buf);
            }
          } catch {
            // Fall through silently if browser refuses clipboard image decode
          }
        }
        return;
      }
      const text = dt.getData('text/plain');
      if (text) {
        e.preventDefault();
        controller.onText(text, true);
      }
    });

    const handleKey = (ev, action) => {
      if (!controller.enabled || ev.defaultPrevented) return;
      const code = ev.code || '';

      // Do not steal keystrokes while typing in modal search/input fields or when a modal/popover is open
      const active = typeof document !== 'undefined' ? document.activeElement : null;
      const inOtherInput = Boolean(
        active
        && active !== controller.imeInput
        && active !== document.body
        && ['INPUT', 'TEXTAREA', 'SELECT'].includes(active.tagName)
      );
      if (inOtherInput || (action === KEY_DOWN && controller.isInputBlocked())) {
        if (!(action === KEY_UP && code && controller.pressedKeys.has(code))) {
          return;
        }
      }
      if (
        action === KEY_DOWN
        && !inOtherInput
        && !controller.isInputBlocked()
        && !controller.virtualKeyboardDevice
        && active !== controller.imeInput
      ) {
        controller.focusIme();
      }

      if (isImeToggleShortcut(ev)) {
        if (action === KEY_DOWN && code) {
          controller.imeConsumedCodes.add(code);
        } else if (action === KEY_UP && code) {
          controller.imeConsumedCodes.delete(code);
        }
        return;
      }

      // Always remove IME-consumed key codes on KEY_UP even while `controller.composing` is still true.
      if (action === KEY_UP && code && controller.imeConsumedCodes.delete(code)) {
        return;
      }

      if (
        controller.composing
        || isImeCompositionOrNonAsciiKey(ev)
        || ev.key === 'AltGraph'
        || (isAltGraphKeyEvent(ev) && !isModifierDomCode(code))
      ) {
        if (action === KEY_DOWN && code) {
          controller.imeConsumedCodes.add(code);
          return;
        }
        if (!(action === KEY_UP && code && controller.pressedKeys.has(code))) {
          return;
        }
      }

      // Guard Safari's duplicate Enter keydown fired right after compositionend commits CJK text
      const nowMs = controller.now();
      if (
        action === KEY_DOWN
        && (code === 'Enter' || code === 'NumpadEnter')
        && (nowMs - controller.lastCompositionEndAt) < SAFARI_POST_COMP_ENTER_WINDOW_MS
      ) {
        controller.imeConsumedCodes.add(code);
        return;
      }

      // Let browser handle paste event cleanly when Ctrl/Cmd+V is pressed inside imeInput
      if (
        action === KEY_DOWN
        && (ev.ctrlKey || ev.metaKey)
        && !ev.altKey
        && code === 'KeyV'
        && active === controller.imeInput
      ) {
        controller.imeConsumedCodes.add('KeyV');
        controller.releaseHeldModifiers(PASTE_MODIFIER_CODES);
        return;
      }

      // On macOS, short-pressing CapsLock switches ABC <-> Chinese IME without toggling CapsLock state.
      if (code === 'CapsLock') {
        const capsNow = Boolean(ev.getModifierState && ev.getModifierState('CapsLock'));
        const capsUnchanged = capsNow === controller.lastCapsLockState;
        controller.lastCapsLockState = capsNow;
        if (controller.isMac && capsUnchanged) {
          return;
        }
      }

      const mapped = mapDomKeyboardEvent(ev, controller.isMac);
      if (!mapped) return;
      const keyId = code || `kc:${mapped.androidKeyCode}`;

      // Suppress orphaned KEY_UP when KEY_DOWN was consumed locally (shortcut, IME commit, modal).
      if (action === KEY_UP && !controller.pressedKeys.has(keyId)) {
        return;
      }

      const prevent = shouldPreventDefaultForKeyEvent(ev, {
        imeFocused: active === controller.imeInput,
        isModifier: isModifierDomCode(code),
      });
      if (prevent) {
        ev.preventDefault();
      } else if (
        action === KEY_DOWN
        && active === controller.imeInput
        && typeof ev.key === 'string'
        && ev.key.length === 1
        && /[\x20-\x7e]/.test(ev.key)
      ) {
        controller._enqueueSuppressedEcho(ev.key, nowMs);
      }

      if (action === KEY_DOWN) {
        if (code) controller.imeConsumedCodes.delete(code);
        controller.pressedKeys.set(keyId, {
          androidKeyCode: mapped.androidKeyCode,
          metaState: mapped.metaState,
          isModifier: isModifierDomCode(code),
        });
      } else if (action === KEY_UP) {
        controller.pressedKeys.delete(keyId);
      }
      controller.onKey(action, mapped.androidKeyCode, mapped.metaState, ev.repeat ? 1 : 0);
    };

    if (typeof window !== 'undefined') {
      add(window, 'keydown', (e) => handleKey(e, KEY_DOWN));
      add(window, 'keyup', (e) => handleKey(e, KEY_UP));
      add(window, 'blur', () => controller.releaseAllInputs());
      add(window, 'focus', () => {
        if (!controller.enabled || controller.isInputBlocked()) return;
        const active = typeof document !== 'undefined' ? document.activeElement : null;
        if (!active || active === document.body || !['INPUT', 'TEXTAREA', 'SELECT'].includes(active.tagName)) {
          controller.focusIme();
        }
      });
    }
    if (typeof document !== 'undefined') {
      add(document, 'visibilitychange', () => {
        if (document.hidden) {
          controller.releaseAllInputs();
        }
      });
    }

    // Drag & Drop File Upload onto Canvas
    add(controller.canvas, 'dragover', (e) => {
      if (!controller.enabled) return;
      e.preventDefault();
      e.dataTransfer.dropEffect = 'copy';
    });
    add(controller.canvas, 'drop', (e) => {
      if (!controller.enabled) return;
      e.preventDefault();
      const files = Array.from(e.dataTransfer?.files || []);
      if (files.length > 0 && controller.onFileDrop) {
        controller.onFileDrop(files);
      }
    });
  }
