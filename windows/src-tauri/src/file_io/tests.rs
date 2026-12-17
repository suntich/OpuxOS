use super::*;
use std::time::{SystemTime, UNIX_EPOCH};

fn temp_dir(tag: &str) -> PathBuf {
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    std::env::temp_dir().join(format!("opaldesk_file_io_{tag}_{nanos}"))
}

#[test]
fn sanitizes_traversal_illegal_chars_metachars_and_reserved_device_names() {
    assert_eq!(sanitize_filename("../../evil:file?.png"), "evilfile.png");
    assert_eq!(sanitize_filename(r"C:\Temp\my<doc>.pdf"), "mydoc.pdf");
    assert_eq!(sanitize_filename("..."), "opaldesk_file.bin");
    assert_eq!(sanitize_filename("foo&calc^%PATH%!bar.txt"), "foocalcPATHbar.txt");
    assert_eq!(sanitize_filename("CON"), "_CON");
    assert_eq!(sanitize_filename("nul.txt"), "_nul.txt");
    assert_eq!(sanitize_filename("LPT1.pdf"), "_LPT1.pdf");
    assert_eq!(sanitize_filename("COM9"), "_COM9");
    assert_eq!(percent_decode("%E5%BE%AE%E4%BF%A1%201.png"), "微信 1.png");
}

#[test]
fn blocks_dangerous_extensions_and_paths_outside_allowed_roots() {
    let allowed = temp_dir("allowed_root");
    let outside = temp_dir("outside_root");
    fs::create_dir_all(&allowed).unwrap();
    fs::create_dir_all(&outside).unwrap();

    let safe_pdf = allowed.join("report.pdf");
    let bad_lnk = allowed.join("shortcut.lnk");
    let bad_ps1 = allowed.join("script.PS1");
    let bad_jar = allowed.join("app.jar");
    let outside_txt = outside.join("secret.txt");

    fs::write(&safe_pdf, b"%PDF-1.4").unwrap();
    fs::write(&bad_lnk, b"lnk").unwrap();
    fs::write(&bad_ps1, b"ps1").unwrap();
    fs::write(&bad_jar, b"jar").unwrap();
    fs::write(&outside_txt, b"secret").unwrap();

    assert!(validate_open_file_target(&safe_pdf.to_string_lossy(), &[allowed.clone()]).is_ok());
    assert!(validate_open_file_target(&bad_lnk.to_string_lossy(), &[allowed.clone()]).is_err());
    assert!(validate_open_file_target(&bad_ps1.to_string_lossy(), &[allowed.clone()]).is_err());
    assert!(validate_open_file_target(&bad_jar.to_string_lossy(), &[allowed.clone()]).is_err());
    assert!(validate_open_file_target(&outside_txt.to_string_lossy(), &[allowed.clone()]).is_err());
    assert!(validate_open_file_target(&allowed.to_string_lossy(), &[allowed.clone()]).is_err());

    let _ = fs::remove_dir_all(&allowed);
    let _ = fs::remove_dir_all(&outside);
}

#[test]
fn resumable_download_survives_manager_restart() {
    let dir = temp_dir("resume");
    let key = "a".repeat(64);
    let first = FileDownloadManager::new();
    let job = first.begin_resumable_download(&dir, "report.txt", &key, 6).unwrap();
    first.write_chunk(&job.session_id, b"abc").unwrap();
    assert!(first.begin_resumable_download(&dir, "report.txt", &key, 6).is_err());
    first.abort_all();
    let second = FileDownloadManager::new();
    let job = second.begin_resumable_download(&dir, "report.txt", &key, 6).unwrap();
    let checkpoint = second.checkpoint(&job.session_id).unwrap();
    assert_eq!(checkpoint.offset, 3);
    assert_eq!(checkpoint.prefix, format!("{:x}", Sha256::digest(b"abc")));
    assert!(second.write_chunk(&job.session_id, b"too long").is_err());
    second.write_chunk(&job.session_id, b"def").unwrap();
    let completed = second.finish_download(&job.session_id).unwrap();
    assert_eq!(fs::read(&completed.saved_path).unwrap(), b"abcdef");
    assert!(second.begin_resumable_download(&dir, "x", "../bad", 1).is_err());
    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn deduplicates_colliding_filenames_stages_part_files_and_cleans_on_abort_all() {
    let dir = temp_dir("stream");
    let first = save_binary_file_to_dir(&dir, "shot.png", b"abc").expect("save first");
    let second = save_binary_file_to_dir(&dir, "shot.png", b"defg").expect("save second");
    assert_ne!(first.saved_path, second.saved_path);
    assert!(second.saved_path.ends_with("shot (1).png"));

    let mgr = FileDownloadManager::new();
    let begun = mgr.begin_download(&dir, "report.txt").expect("begin");
    // While in progress, final filename must NOT exist yet (crash-safe .opalpart staging).
    assert!(!dir.join("report.txt").exists());
    assert_eq!(mgr.write_chunk(&begun.session_id, b"hello ").expect("w1"), 6);
    let checkpoint = mgr.checkpoint(&begun.session_id).expect("checkpoint");
    assert_eq!(checkpoint.offset, 6);
    assert_eq!(checkpoint.prefix, format!("{:x}", Sha256::digest(b"hello ")));
    assert_eq!(mgr.write_chunk(&begun.session_id, b"world").expect("w2"), 11);
    let done = mgr.finish_download(&begun.session_id).expect("finish");
    assert!(mgr.checkpoint(&begun.session_id).is_err());
    assert_eq!(done.bytes_written, 11);
    assert_eq!(fs::read_to_string(&done.saved_path).expect("read"), "hello world");

    let aborted = mgr.begin_download(&dir, "partial.bin").expect("begin abort");
    let _ = mgr.write_chunk(&aborted.session_id, b"123");
    mgr.abort_all();
    assert!(!Path::new(&aborted.saved_path).exists());
    // Verify no .opalpart files remain in directory after abort_all
    let leftover_parts: Vec<_> = fs::read_dir(&dir)
        .unwrap()
        .flatten()
        .filter(|e| e.file_name().to_string_lossy().ends_with(PART_EXTENSION_SUFFIX))
        .collect();
    assert!(leftover_parts.is_empty());

    let _ = fs::remove_dir_all(&dir);
}
