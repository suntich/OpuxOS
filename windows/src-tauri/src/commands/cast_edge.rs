//! The caller may resize only its own casting window. No generic window access
//! is granted to arbitrary pages, file windows, or the independent call HUD.
use crate::STANDALONE_LABEL_PREFIX;
use serde::{Deserialize, Serialize};
use tauri::{LogicalSize, Manager, WebviewWindow};

#[cfg(target_os = "windows")]
mod move_events;

#[derive(Clone, Copy, Deserialize, Serialize)]
pub struct Frame {
    x: i32,
    y: i32,
    width: i32,
    height: i32,
}

#[derive(Clone, Copy, Serialize)]
pub struct Chrome {
    width: i32,
    height: i32,
}

#[derive(Serialize)]
pub struct CastBounds {
    frame: Frame,
    chrome: Chrome,
    area: Frame,
    scale: f64,
    blocked: bool,
}

fn check_caller(label: &str) -> Result<(), String> {
    if label == "main" || label.starts_with(STANDALONE_LABEL_PREFIX) {
        Ok(())
    } else {
        Err("Not a cast window".into())
    }
}

#[tauri::command]
pub async fn watch_cast_window(window: WebviewWindow) -> Result<(), String> {
    check_caller(window.label())?;
    #[cfg(target_os = "windows")]
    {
        let (tx, rx) = tokio::sync::oneshot::channel();
        let target = window.clone();
        window.run_on_main_thread(move || {
            let _ = tx.send(move_events::install(target));
        }).map_err(|e| e.to_string())?;
        rx.await.map_err(|e| e.to_string())?
    }
    #[cfg(not(target_os = "windows"))]
    Err("Native cast window moves require Windows".into())
}

#[tauri::command]
pub fn drag_cast_preview(window: WebviewWindow) -> Result<(), String> {
    check_caller(window.label())?;
    window.start_dragging().map_err(|e| e.to_string())
}

fn work_area(monitor: &tauri::Monitor) -> Frame {
    let rect = monitor.work_area();
    Frame {
        x: rect.position.x, y: rect.position.y,
        width: rect.size.width as i32, height: rect.size.height as i32,
    }
}

impl Frame {
    fn center(self) -> (f64, f64) {
        (self.x as f64 + self.width as f64 / 2.0, self.y as f64 + self.height as f64 / 2.0)
    }

    fn clipped(self, area: Frame) -> Result<Frame, String> {
        if self.width <= 0 || self.height <= 0 || area.width <= 0 || area.height <= 0 {
            return Err("Invalid cast window bounds".into());
        }
        let width = self.width.min(area.width);
        let height = self.height.min(area.height);
        Ok(Frame {
            x: self.x.clamp(area.x, area.x.saturating_add(area.width - width)),
            y: self.y.clamp(area.y, area.y.saturating_add(area.height - height)),
            width, height,
        })
    }
}

fn monitor_for(window: &WebviewWindow, target: Option<Frame>) -> tauri::Result<Option<tauri::Monitor>> {
    if let Some(frame) = target {
        let (x, y) = frame.center();
        if let Some(monitor) = window.monitor_from_point(x, y)? {
            return Ok(Some(monitor));
        }
    }
    window.current_monitor()
}

#[tauri::command]
pub fn cast_window_bounds(window: WebviewWindow, target: Option<Frame>) -> Result<CastBounds, String> {
    check_caller(window.label())?;
    read_bounds(&window, target).map_err(|e| e.to_string())?
        .ok_or_else(|| "No active monitor".to_owned())
}

fn read_bounds(window: &WebviewWindow, target: Option<Frame>) -> tauri::Result<Option<CastBounds>> {
    let Some(monitor) = monitor_for(window, target)? else { return Ok(None); };
    let position = window.outer_position()?;
    let outer = window.outer_size()?;
    let inner = window.inner_size()?;
    let scale = monitor.scale_factor();
    let ratio = scale / window.scale_factor()?;
    Ok(Some(CastBounds {
        frame: Frame { x: position.x, y: position.y, width: outer.width as i32, height: outer.height as i32 },
        chrome: Chrome {
            width: (outer.width.saturating_sub(inner.width) as f64 * ratio).round() as i32,
            height: (outer.height.saturating_sub(inner.height) as f64 * ratio).round() as i32,
        },
        area: work_area(&monitor), scale,
        blocked: window.is_maximized()? || window.is_fullscreen()? || window.is_minimized()?,
    }))
}

fn size_policy(window: &WebviewWindow, preview: bool) -> tauri::Result<()> {
    let minimum = if preview {
        LogicalSize::new(120.0, 72.0)
    } else if window.label() == "main" {
        let main = window.app_handle().config().app.windows.iter().find(|win| win.label == "main");
        LogicalSize::new(main.and_then(|w| w.min_width).unwrap_or(0.0),
                         main.and_then(|w| w.min_height).unwrap_or(0.0))
    } else {
        LogicalSize::new(super::window::STANDALONE_MIN_WIDTH, super::window::STANDALONE_MIN_HEIGHT)
    };
    window.set_min_size(Some(minimum))?;
    window.set_resizable(!preview)
}

#[cfg(target_os = "windows")]
fn apply_frame(window: &WebviewWindow, frame: Frame) -> Result<(), String> {
    use std::ffi::c_void;
    #[link(name = "user32")]
    extern "system" {
        fn SetWindowPos(hwnd: *mut c_void, after: *mut c_void, x: i32, y: i32,
            cx: i32, cy: i32, flags: u32) -> i32;
    }
    const SWP_NOZORDER: u32 = 0x0004;
    const SWP_NOACTIVATE: u32 = 0x0010;
    let hwnd = window.hwnd().map_err(|e| e.to_string())?.0 as *mut c_void;
    // A single physical move + resize avoids an intermediate frame on the wrong
    // monitor; keep pinning, minimize and focus under the control of Windows.
    let ok = unsafe { SetWindowPos(hwnd, std::ptr::null_mut(), frame.x, frame.y,
        frame.width, frame.height, SWP_NOZORDER | SWP_NOACTIVATE) };
    if ok == 0 { return Err(std::io::Error::last_os_error().to_string()); }
    Ok(())
}

#[cfg(not(target_os = "windows"))]
fn apply_frame(_: &WebviewWindow, _: Frame) -> Result<(), String> {
    Err("Native cast window moves require Windows".into())
}

#[tauri::command]
pub fn place_cast_window(window: WebviewWindow, frame: Frame, preview: bool) -> Result<(), String> {
    check_caller(window.label())?;
    let monitor = monitor_for(&window, Some(frame)).map_err(|e| e.to_string())?
        .ok_or_else(|| "No active monitor".to_owned())?;
    let frame = frame.clipped(work_area(&monitor))?;
    let was_preview = !window.is_resizable().map_err(|e| e.to_string())?;
    let result = size_policy(&window, preview).map_err(|e| e.to_string())
        .and_then(|_| apply_frame(&window, frame));
    if let Err(err) = result {
        size_policy(&window, was_preview).map_err(|e| format!("{err}; rollback failed: {e}"))?;
        return Err(err);
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn scope_is_current_cast_window_only() {
        assert!(check_caller("main").is_ok());
        assert!(check_caller("standalone-example").is_ok());
        assert!(check_caller("call-hud").is_err());
        assert!(check_caller("device-files-example").is_err());
    }

    #[test]
    fn clips_to_negative_monitor_and_excludes_taskbar() {
        let area = Frame { x: -1920, y: 40, width: 1920, height: 1040 };
        let card = Frame { x: -7, y: -17, width: 250, height: 192 }.clipped(area).unwrap();
        assert_eq!((card.x, card.y), (-250, 40));
        assert!(Frame { width: 0, ..area }.clipped(area).is_err());
    }
}
