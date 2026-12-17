use super::*;

#[test]
fn parses_usb_and_wireless_mdns_adb_devices() {
    let sample = "List of devices attached
        * daemon started successfully
        f8a92b11               device usb:1-2 product:shennong model:Xiaomi_14_Pro device:shennong transport_id:4
        adb-R52X10 (2)._adb-tls-connect._tcp device product:gts9p model:SM_X810 transport_id:9
        192.168.31.88:41555    unauthorized transport_id:11
";

    let parsed = parse_devices_output(sample);
    assert_eq!(parsed.len(), 3);
    assert_eq!(parsed[0].serial, "f8a92b11");
    assert_eq!(parsed[0].state, "device");
    assert_eq!(parsed[0].model, "Xiaomi 14 Pro");
    assert_eq!(parsed[1].serial, "adb-R52X10 (2)._adb-tls-connect._tcp");
    assert_eq!(parsed[1].state, "device");
    assert_eq!(parsed[2].state, "unauthorized");
}

#[test]
fn parses_forward_list_with_exact_port_matching_and_spaced_serials() {
    let sample = format!(
        "f8a92b11 tcp:50001 {REMOTE_FORWARD_SPEC}\n\
         adb-R52X10 (2)._adb-tls-connect._tcp tcp:5000 {REMOTE_FORWARD_SPEC}\n\
         f8a92b11 tcp:5000 localabstract:other_socket\n"
    );
    let listed = parse_forward_list_output(&sample);
    assert_eq!(listed.len(), 3);
    assert!(is_forward_present_in_list(&listed, "f8a92b11", 50001));
    // Must NOT substring-match tcp:5000 against tcp:50001 or against a different remote socket.
    assert!(!is_forward_present_in_list(&listed, "f8a92b11", 5000));
    assert!(is_forward_present_in_list(
        &listed,
        "adb-R52X10 (2)._adb-tls-connect._tcp",
        5000
    ));
}

#[test]
fn bootstrap_script_contains_helper_signature_verification_and_no_oem_hacks() {
    let script = build_remote_bootstrap_script(true);
    assert!(script.contains("--verify-helper"));
    assert!(script.contains("exit 24"));
    assert!(!script.contains("10021"));
    assert!(!script.contains("SYSTEM_ALERT_WINDOW"));
    assert!(!script.contains("opaldesk_healed_v2"));
    let fallback = build_remote_bootstrap_script(false);
    assert!(fallback.contains("exit 23"));
    assert!(!fallback.contains("opaldesk_healed_v2"));
}

#[test]
fn bundled_adb_requires_both_windows_dlls() {
    let nanos = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .unwrap()
        .as_nanos();
    let root = std::env::temp_dir().join(format!("opaldesk_adb_bundle_{nanos}"));
    let dir = root.join("platform-tools");
    std::fs::create_dir_all(&dir).unwrap();
    std::fs::write(dir.join("adb.exe"), b"test").unwrap();
    assert!(bundled_adb(&root, "adb.exe").is_none());
    std::fs::write(dir.join("AdbWinApi.dll"), b"test").unwrap();
    assert!(bundled_adb(&root, "adb.exe").is_none());
    std::fs::write(dir.join("AdbWinUsbApi.dll"), b"test").unwrap();
    assert_eq!(bundled_adb(&root, "adb.exe"), Some(dir.join("adb.exe")));
    #[cfg(windows)]
    {
        let mgr = AdbManager::new(Some(root.clone()));
        assert_eq!(mgr.locate_adb(), Some(dir.join("adb.exe")));
    }
    std::fs::remove_dir_all(root).unwrap();
}

#[test]
fn sanitizes_quoted_custom_adb_paths_and_locates_from_dir() {
    assert_eq!(
        sanitize_custom_adb_path(Some(r#"  "C:\Android\platform-tools\adb.exe"  "#.into())).as_deref(),
        Some(r"C:\Android\platform-tools\adb.exe")
    );
    assert_eq!(
        sanitize_custom_adb_path(Some(" 'D:\\Tools\\adb.exe' ".into())).as_deref(),
        Some(r"D:\Tools\adb.exe")
    );
    assert_eq!(sanitize_custom_adb_path(Some(r#"  ""  "#.into())), None);
    assert_eq!(sanitize_custom_adb_path(None), None);

    let nanos = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    let root = std::env::temp_dir().join(format!("opaldesk_adb_loc_{nanos}"));
    let pt_dir = root.join("platform-tools");
    std::fs::create_dir_all(&pt_dir).expect("create temp platform-tools dir");
    let bin_name = if cfg!(windows) { "adb.exe" } else { "adb" };
    let fake_bin = pt_dir.join(bin_name);
    std::fs::write(&fake_bin, b"fake-adb").expect("write fake adb binary");

    let mgr = AdbManager::new(None);
    let status = mgr.set_custom_adb_path(Some(format!("\"{}\"", root.display())));
    assert_eq!(
        status.custom_adb_path.as_deref(),
        Some(&*root.to_string_lossy())
    );
    assert!(status.available);
    assert_eq!(
        status.adb_path.as_deref(),
        Some(&*fake_bin.to_string_lossy())
    );

    let _ = std::fs::remove_dir_all(&root);
}
