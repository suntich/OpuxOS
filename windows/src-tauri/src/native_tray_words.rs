// Only these non-destructive item labels are supplied by the WebView.
// Menu IDs, actions, permission prompts and connection/quit labels stay native.
pub struct TrayPresentation {
    pub show_main: Option<String>,
    pub show_cast_toolbar: Option<String>,
    pub open_files: Option<String>,
    pub open_storage: Option<String>,
}

const MAX_CHARS: usize = 72;
const MAX_BYTES: usize = MAX_CHARS * 4;

pub fn safe_tray_label(input: Option<String>) -> Option<String> {
    let input = input?;
    if input.len() > MAX_BYTES || input.chars().count() > MAX_CHARS {
        return None;
    }
    if input.chars().any(|c| {
        c.is_control()
            || matches!(c, '&' | '<' | '>' | '\u{061c}' | '\u{200b}'..='\u{200f}'
                | '\u{2028}'..='\u{202e}' | '\u{2060}'..='\u{206f}' | '\u{feff}')
    }) {
        return None;
    }
    let clean = input.trim();
    (!clean.is_empty()).then(|| clean.to_owned())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn native_labels_are_bounded_plain_text_without_shortcut_markers() {
        assert_eq!(safe_tray_label(Some(" 開啟主控台 ".into())).as_deref(), Some("開啟主控台"));
        for invalid in ["", "   ", "Menu\ncaption", "A & B", "<caption>", "a\u{202e}b"] {
            assert!(safe_tray_label(Some(invalid.into())).is_none());
        }
        assert!(safe_tray_label(Some("A".repeat(MAX_CHARS + 1))).is_none());
        assert!(safe_tray_label(None).is_none());
    }
}
