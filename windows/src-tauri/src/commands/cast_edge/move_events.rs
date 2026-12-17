//! Observe only this WebView's title-bar movement. WindowEvent::Moved alone also
//! fires for layout, resizing and DPI changes, and has no pointer-up boundary.
use serde::Serialize;
use std::cell::RefCell;
use std::collections::HashMap;
use std::ffi::c_void;
use std::time::{Duration, Instant};
use tauri::{Emitter, WebviewWindow};

type Hwnd = *mut c_void;
type SubclassProc = unsafe extern "system" fn(Hwnd, u32, usize, isize, usize, usize) -> isize;
const OBSERVER_ID: usize = 0x4341_5354;
const WM_NCDESTROY: u32 = 0x0082;
const WM_ENTERSIZEMOVE: u32 = 0x0231;
const WM_EXITSIZEMOVE: u32 = 0x0232;
const WM_MOVING: u32 = 0x0216;
const WM_SIZING: u32 = 0x0214;
const WM_CANCELMODE: u32 = 0x001f;
const HINT_INTERVAL: Duration = Duration::from_millis(48);

#[repr(C)]
#[derive(Default)]
struct Rect {
    left: i32,
    top: i32,
    right: i32,
    bottom: i32,
}

#[link(name = "comctl32")]
extern "system" {
    fn SetWindowSubclass(hwnd: Hwnd, callback: SubclassProc, id: usize, data: usize) -> i32;
    fn RemoveWindowSubclass(hwnd: Hwnd, callback: SubclassProc, id: usize) -> i32;
    fn DefSubclassProc(hwnd: Hwnd, message: u32, wparam: usize, lparam: isize) -> isize;
}

#[link(name = "user32")]
extern "system" {
    fn GetWindowRect(hwnd: Hwnd, rect: *mut Rect) -> i32;
    fn GetDpiForWindow(hwnd: Hwnd) -> u32;
    fn IsZoomed(hwnd: Hwnd) -> i32;
    fn IsIconic(hwnd: Hwnd) -> i32;
}

#[derive(Clone, Copy, Serialize)]
#[serde(rename_all = "camelCase")]
struct Origin {
    frame: super::Frame,
    scale: f64,
}

fn origin(hwnd: Hwnd) -> Option<Origin> {
    let mut outer = Rect::default();
    // All handles are the calling thread's own live HWND, never supplied by JS.
    let dpi = unsafe {
        if IsZoomed(hwnd) != 0 || IsIconic(hwnd) != 0 ||
            GetWindowRect(hwnd, &mut outer) == 0 {
            return None;
        }
        GetDpiForWindow(hwnd)
    };
    let width = outer.right - outer.left;
    let height = outer.bottom - outer.top;
    if dpi == 0 || width <= 0 || height <= 0 { return None; }
    Some(Origin {
        frame: super::Frame { x: outer.left, y: outer.top, width, height },
        scale: dpi as f64 / 96.0,
    })
}

#[derive(Clone, Copy, Serialize)]
struct Drag {
    phase: &'static str,
    origin: Origin,
}

struct Observer {
    window: WebviewWindow,
    start: Option<Origin>,
    last_hint: Option<Instant>,
}

impl Observer {
    fn update(&mut self, hwnd: Hwnd, message: u32) -> Option<Drag> {
        if message == WM_ENTERSIZEMOVE {
            self.start = origin(hwnd);
            self.last_hint = None;
            return None;
        }
        let start = self.start?;
        match message {
            WM_MOVING => {
                if self.last_hint.is_some_and(|at| at.elapsed() < HINT_INTERVAL) { return None; }
                self.last_hint = Some(Instant::now());
                Some(Drag { phase: "moving", origin: start })
            }
            WM_EXITSIZEMOVE | WM_SIZING | WM_CANCELMODE => {
                self.start = None;
                self.last_hint.take()?;
                let phase = if message == WM_EXITSIZEMOVE { "drop" } else { "cancel" };
                Some(Drag { phase, origin: start })
            }
            _ => None,
        }
    }
}

// Owned by the UI thread; no raw pointers to Rust objects cross the FFI boundary.
thread_local! {
    static OBSERVERS: RefCell<HashMap<usize, Observer>> = RefCell::new(HashMap::new());
}

unsafe extern "system" fn observe(
    hwnd: Hwnd, message: u32, wparam: usize, lparam: isize, id: usize, _: usize,
) -> isize {
    if message == WM_NCDESTROY {
        RemoveWindowSubclass(hwnd, observe, id);
        let _ = OBSERVERS.try_with(|all| {
            if let Ok(mut observers) = all.try_borrow_mut() {
                observers.remove(&(hwnd as usize));
            }
        });
    } else if matches!(message, WM_ENTERSIZEMOVE | WM_MOVING | WM_EXITSIZEMOVE | WM_SIZING | WM_CANCELMODE) {
        let event = OBSERVERS.try_with(|all| {
            let mut all = all.try_borrow_mut().ok()?;
            let observer = all.get_mut(&(hwnd as usize))?;
            let drag = observer.update(hwnd, message)?;
            Some((observer.window.clone(), drag))
        }).ok().flatten();
        // Emit after releasing the borrow: message delivery can re-enter the window.
        if let Some((window, drag)) = event {
            if let Err(err) = window.emit_to(window.label(), "opaldesk:cast-window-drag", drag) {
                eprintln!("Cast window drag signal failed: {err}");
            }
        }
    }
    DefSubclassProc(hwnd, message, wparam, lparam)
}

pub(super) fn install(window: WebviewWindow) -> Result<(), String> {
    let hwnd = window.hwnd().map_err(|e| e.to_string())?.0 as Hwnd;
    // SetWindowSubclass must run on the HWND owner thread.
    if unsafe { SetWindowSubclass(hwnd, observe, OBSERVER_ID, 0) } == 0 {
        return Err("Cannot attach cast window move observer".into());
    }
    OBSERVERS.with(|all| {
        all.borrow_mut().insert(hwnd as usize, Observer { window, start: None, last_hint: None });
    });
    Ok(())
}
