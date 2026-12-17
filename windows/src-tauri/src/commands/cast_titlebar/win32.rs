use super::{drag_hit, CastTitlebarMetrics};
use std::ffi::c_void;
use tauri::WebviewWindow;

type Hwnd = *mut c_void;
type SubclassProc = unsafe extern "system" fn(Hwnd, u32, usize, isize, usize, usize) -> isize;

const SUBCLASS: usize = 0x5449_544c;
const FRAME_CHANGED: u32 = 0x0037; // FRAMECHANGED, NOACTIVATE, NOZORDER, NOMOVE, NOSIZE
const CAPTION_METRIC: i32 = 4; // SM_CYCAPTION
const CAPTION_BOUNDS: u32 = 5; // DWMWA_CAPTION_BUTTON_BOUNDS
const CAPTION_BUTTONS: [isize; 3] = [8, 9, 20]; // HTMINBUTTON, HTMAXBUTTON, HTCLOSE
const TITLE_DRAG_HIT: isize = 2; // HTCAPTION
const CLIENT_HIT: isize = 1;
const WINDOW_MIN_WIDTH_DIP: i32 = 420;
const MIN_DRAG_DIP: i32 = 44;
const CONTROLS_DIP: i32 = 205;
// Match the popout action row's fixed width in cast-native-titlebar.css.
const POPOUT_CONTROLS_DIP: i32 = 128;

const WM_NCCALCSIZE: u32 = 0x0083;
const WM_NCDESTROY: u32 = 0x0082;
const WM_NCHITTEST: u32 = 0x0084;
const WM_NCMOUSELEAVE: u32 = 0x02A2;

#[repr(C)]
#[derive(Default, Clone, Copy)]
struct Rect { left: i32, top: i32, right: i32, bottom: i32 }
#[repr(C)]
struct Point { x: i32, y: i32 }
#[repr(C)]
struct Margins { left: i32, right: i32, top: i32, bottom: i32 }

#[link(name = "comctl32")]
extern "system" {
    fn SetWindowSubclass(hwnd: Hwnd, callback: SubclassProc, id: usize, data: usize) -> i32;
    fn GetWindowSubclass(hwnd: Hwnd, callback: SubclassProc, id: usize, data: *mut usize) -> i32;
    fn RemoveWindowSubclass(hwnd: Hwnd, callback: SubclassProc, id: usize) -> i32;
    fn DefSubclassProc(hwnd: Hwnd, msg: u32, w: usize, l: isize) -> isize;
}
#[link(name = "dwmapi")]
extern "system" {
    fn DwmIsCompositionEnabled(enabled: *mut i32) -> i32;
    fn DwmExtendFrameIntoClientArea(hwnd: Hwnd, margins: *const Margins) -> i32;
    fn DwmGetWindowAttribute(hwnd: Hwnd, attribute: u32, value: *mut c_void, len: u32) -> i32;
    fn DwmDefWindowProc(hwnd: Hwnd, msg: u32, w: usize, l: isize, result: *mut isize) -> i32;
}
#[link(name = "user32")]
extern "system" {
    fn GetDpiForWindow(hwnd: Hwnd) -> u32;
    fn GetSystemMetricsForDpi(metric: i32, dpi: u32) -> i32;
    fn SetWindowPos(hwnd: Hwnd, after: Hwnd, x: i32, y: i32, cx: i32, cy: i32, flags: u32) -> i32;
    fn GetWindowRect(hwnd: Hwnd, rect: *mut Rect) -> i32;
    fn GetClientRect(hwnd: Hwnd, rect: *mut Rect) -> i32;
    fn ScreenToClient(hwnd: Hwnd, point: *mut Point) -> i32;
    fn IsIconic(hwnd: Hwnd) -> i32;
}

// Several Tauri windows share a UI thread. A thread-local flag would leave
// subsequent windows unsubclassed and let one window reset another's state.
unsafe fn installed(hwnd: Hwnd) -> bool {
    let mut data = 0;
    GetWindowSubclass(hwnd, subclass, SUBCLASS, &mut data) != 0
}

fn px(dip: i32, dpi: u32) -> i32 { (dip * dpi as i32 + 95) / 96 }
fn dip(physical: i32, dpi: u32) -> u32 { ((physical.max(0) as u32 * 96) + dpi - 1) / dpi }

unsafe fn extend(hwnd: Hwnd, top: i32) -> bool {
    DwmExtendFrameIntoClientArea(hwnd, &Margins { left: 0, right: 0, top, bottom: 0 }) >= 0
}

unsafe fn reflow(hwnd: Hwnd) -> bool {
    SetWindowPos(hwnd, std::ptr::null_mut(), 0, 0, 0, 0, FRAME_CHANGED) != 0
}

unsafe fn reset(hwnd: Hwnd) {
    if installed(hwnd) {
        RemoveWindowSubclass(hwnd, subclass, SUBCLASS);
        extend(hwnd, 0);
        reflow(hwnd);
    }
}

unsafe fn caption_bounds(hwnd: Hwnd) -> Option<Rect> {
    let mut bounds = Rect::default();
    let result = DwmGetWindowAttribute(hwnd, CAPTION_BOUNDS, (&mut bounds as *mut Rect).cast(), std::mem::size_of::<Rect>() as u32);
    (result >= 0 && bounds.right > bounds.left && bounds.bottom > bounds.top).then_some(bounds)
}

unsafe fn probe_buttons(hwnd: Hwnd, outer: Rect, bounds: Rect) -> bool {
    let y = outer.top + bounds.top + (bounds.bottom - bounds.top) / 2;
    let one_button = (bounds.right - bounds.left) / 3;
    if one_button < 16 { return false; }
    for (index, expected) in CAPTION_BUTTONS.iter().enumerate() {
        let x = outer.left + bounds.left + index as i32 * one_button + one_button / 2;
        let l = ((x as u16 as u32) | ((y as u16 as u32) << 16)) as isize;
        let mut result = 0;
        if DwmDefWindowProc(hwnd, WM_NCHITTEST, 0, l, &mut result) == 0
            || result != *expected {
            return false;
        }
    }
    true
}

unsafe extern "system" fn subclass(hwnd: Hwnd, msg: u32, w: usize, l: isize, _: usize, controls: usize) -> isize {
    match msg {
        WM_NCDESTROY => {
            RemoveWindowSubclass(hwnd, subclass, SUBCLASS);
        }
        WM_NCCALCSIZE if l != 0 => {
            let original_top = (*(l as *const Rect)).top;
            let result = DefSubclassProc(hwnd, msg, w, l);
            let rect = &mut *(l as *mut Rect); // NCCALCSIZE_PARAMS begins with the proposed RECT.
            let height = GetSystemMetricsForDpi(CAPTION_METRIC, GetDpiForWindow(hwnd).max(96));
            rect.top = (rect.top - height).max(original_top);
            return result;
        }
        WM_NCHITTEST | WM_NCMOUSELEAVE => {
            let mut system = 0;
            let standard = if DwmDefWindowProc(hwnd, msg, w, l, &mut system) != 0 {
                system
            } else {
                DefSubclassProc(hwnd, msg, w, l)
            };
            if msg == WM_NCHITTEST && matches!(standard, CLIENT_HIT | TITLE_DRAG_HIT) {
                return hit_client(hwnd, l, controls as i32);
            }
            return standard;
        }
        _ => {}
    }
    DefSubclassProc(hwnd, msg, w, l)
}

unsafe fn hit_client(hwnd: Hwnd, l: isize, controls: i32) -> isize {
    let mut point = Point { x: l as i16 as i32, y: (l >> 16) as i16 as i32 };
    let mut rect = Rect::default();
    let dpi = GetDpiForWindow(hwnd).max(96);
    let caption = caption_bounds(hwnd).map_or(px(160, dpi), |r| r.right - r.left);
    if ScreenToClient(hwnd, &mut point) != 0 && GetClientRect(hwnd, &mut rect) != 0
        && drag_hit(point.x, point.y, rect.right, GetSystemMetricsForDpi(CAPTION_METRIC, dpi), px(controls, dpi), caption)
    {
        return TITLE_DRAG_HIT;
    }
    CLIENT_HIT
}

pub(super) fn configure(window: &WebviewWindow, enabled: bool) -> Result<Option<CastTitlebarMetrics>, String> {
    let (min_width, controls) = if window.label().starts_with(crate::STANDALONE_LABEL_PREFIX) {
        (super::super::window::STANDALONE_MIN_WIDTH as i32, POPOUT_CONTROLS_DIP)
    } else {
        (WINDOW_MIN_WIDTH_DIP, CONTROLS_DIP)
    };
    let hwnd = window.hwnd().map_err(|error| error.to_string())?.0 as Hwnd;
    unsafe {
        if !enabled || window.is_fullscreen().unwrap_or(true) || IsIconic(hwnd) != 0 {
            reset(hwnd);
            return Ok(None);
        }
        let dpi = GetDpiForWindow(hwnd).max(96);
        let mut outer = Rect::default();
        let mut composition = 0;
        if DwmIsCompositionEnabled(&mut composition) < 0 || composition == 0
            || GetWindowRect(hwnd, &mut outer) == 0 || outer.right - outer.left < px(min_width, dpi)
        {
            reset(hwnd);
            return Ok(None);
        }
        let height = GetSystemMetricsForDpi(CAPTION_METRIC, dpi);
        if !(16..=64).contains(&dip(height, dpi)) || !extend(hwnd, height) { reset(hwnd); return Ok(None); }
        if !installed(hwnd) {
            if SetWindowSubclass(hwnd, subclass, SUBCLASS, controls as usize) == 0 {
                extend(hwnd, 0);
                return Ok(None);
            }
            if !reflow(hwnd) { reset(hwnd); return Ok(None); }
        }
        if let Some(bounds) = caption_bounds(hwnd).filter(|bounds| {
            bounds.left >= px(controls + MIN_DRAG_DIP, dpi)
                && probe_buttons(hwnd, outer, *bounds)
        }) {
            let caption_inset = dip(outer.right - outer.left - bounds.left, dpi);
            if (70..=320).contains(&caption_inset) {
                return Ok(Some(CastTitlebarMetrics { height: dip(height, dpi), caption_inset }));
            }
        }
        reset(hwnd);
        Ok(None)
    }
}
