use serde::Serialize;
use std::env;
use std::path::{Path, PathBuf};
use std::process::Stdio;
use std::sync::Mutex;
use std::time::{Duration, Instant};

const HELPER_PACKAGE: &str = "io.github.lengsukq.opaldesk";
const DAEMON_CLASS: &str = "io.github.lengsukq.opaldesk.daemon.OpalDeskDaemon";
const DAEMON_PATTERN_SHORT: &str = "^app_process.*OpalDeskDaemon";
const DAEMON_PATTERN_FULL: &str = "^/system/bin/app_process.*OpalDeskDaemon";
const REMOTE_FORWARD_SPEC: &str = "localabstract:opaldesk_stream";

const EXIT_CODE_NO_JAR: i32 = 23;
const EXIT_CODE_UNTRUSTED_APK: i32 = 24;

const QUICK_TIMEOUT: Duration = Duration::from_secs(8);
const BOOTSTRAP_TIMEOUT: Duration = Duration::from_secs(24);
const SYNC_CLEANUP_PER_CMD_TIMEOUT: Duration = Duration::from_millis(1500);
const SYNC_CLEANUP_TOTAL_BUDGET: Duration = Duration::from_millis(4000);
const SYNC_WAIT_POLL_INTERVAL: Duration = Duration::from_millis(25);

#[derive(Debug, Clone, Serialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct AdbDevice {
    pub serial: String,
    pub state: String,
    pub product: String,
    pub model: String,
    pub device_code: String,
    pub transport_id: String,
    pub display_name: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AdbStatusInfo {
    pub available: bool,
    pub adb_path: Option<String>,
    pub custom_adb_path: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AdbForwardResult {
    pub serial: String,
    pub local_port: u16,
    pub local_ws_url: String,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ListedAdbForward {
    pub serial: String,
    pub local_port: u16,
    pub remote_spec: String,
}

#[derive(Default)]
struct MutableAdbState {
    custom_adb_path: Option<String>,
    active_forwards: Vec<(String, u16)>,
}

pub struct AdbManager {
    resource_dir: Option<PathBuf>,
    state: Mutex<MutableAdbState>,
    forward_lock: tokio::sync::Mutex<()>,
}

pub fn sanitize_custom_adb_path(path: Option<String>) -> Option<String> {
    let raw = path?;
    let mut cleaned = raw.trim();
    loop {
        let stripped = cleaned
            .strip_prefix('"')
            .and_then(|s| s.strip_suffix('"'))
            .or_else(|| cleaned.strip_prefix('\'').and_then(|s| s.strip_suffix('\'')))
            .map(str::trim);
        match stripped {
            Some(inner) => cleaned = inner,
            None => break,
        }
    }
    let cleaned = cleaned.trim_matches(|c| c == '"' || c == '\'').trim();
    if cleaned.is_empty() {
        None
    } else {
        Some(cleaned.to_string())
    }
}

impl AdbManager {
    pub fn new(resource_dir: Option<PathBuf>) -> Self {
        Self {
            resource_dir,
            state: Mutex::new(MutableAdbState::default()),
            forward_lock: tokio::sync::Mutex::new(()),
        }
    }

    pub fn set_custom_adb_path(&self, path: Option<String>) -> AdbStatusInfo {
        let cleaned = sanitize_custom_adb_path(path);
        if let Ok(mut s) = self.state.lock() {
            s.custom_adb_path = cleaned;
        }
        self.status()
    }

    pub fn status(&self) -> AdbStatusInfo {
        let custom = self.state.lock().ok().and_then(|s| s.custom_adb_path.clone());
        let resolved = self.locate_adb().map(|p| p.to_string_lossy().into_owned());
        AdbStatusInfo {
            available: resolved.is_some(),
            adb_path: resolved,
            custom_adb_path: custom,
        }
    }

    pub fn locate_adb(&self) -> Option<PathBuf> {
        let bin_name = if cfg!(windows) { "adb.exe" } else { "adb" };
        let mut candidates: Vec<PathBuf> = Vec::new();

        if let Some(custom) = self.state.lock().ok().and_then(|s| s.custom_adb_path.clone()) {
            let p = PathBuf::from(&custom);
            if p.is_dir() {
                candidates.push(p.join(bin_name));
                candidates.push(p.join("platform-tools").join(bin_name));
                candidates.push(p.join("Sdk").join("platform-tools").join(bin_name));
                candidates.push(p.join("sdk").join("platform-tools").join(bin_name));
            } else if cfg!(windows) && p.extension().is_none() {
                let with_exe = p.with_extension("exe");
                candidates.push(p);
                candidates.push(with_exe);
            } else {
                candidates.push(p);
            }
        }

        if let Some(ref res_dir) = self.resource_dir {
            if let Some(bundled) = bundled_adb(res_dir, bin_name) {
                candidates.push(bundled);
            }
            candidates.push(res_dir.join(bin_name));
        }

        if let Ok(exe_path) = env::current_exe() {
            if let Some(exe_dir) = exe_path.parent() {
                if let Some(bundled) = bundled_adb(exe_dir, bin_name) {
                    candidates.push(bundled);
                }
                candidates.push(exe_dir.join(bin_name));
            }
        }

        #[cfg(all(windows, debug_assertions))]
        if let Some(bundled) = bundled_adb(Path::new(env!("CARGO_MANIFEST_DIR")), bin_name) {
            candidates.push(bundled);
        }

        for env_key in ["ANDROID_HOME", "ANDROID_SDK_ROOT"] {
            if let Ok(val) = env::var(env_key) {
                if !val.trim().is_empty() {
                    candidates.push(PathBuf::from(val.trim()).join("platform-tools").join(bin_name));
                }
            }
        }

        if cfg!(windows) {
            if let Ok(local_app_data) = env::var("LOCALAPPDATA") {
                candidates.push(
                    PathBuf::from(&local_app_data)
                        .join("Android")
                        .join("Sdk")
                        .join("platform-tools")
                        .join(bin_name),
                );
            }
            if let Ok(user_profile) = env::var("USERPROFILE") {
                let up = PathBuf::from(&user_profile);
                candidates.push(
                    up.join("AppData")
                        .join("Local")
                        .join("Android")
                        .join("Sdk")
                        .join("platform-tools")
                        .join(bin_name),
                );
                candidates.push(
                    up.join("scoop")
                        .join("apps")
                        .join("adb")
                        .join("current")
                        .join(bin_name),
                );
            }
            candidates.push(PathBuf::from(r"C:\Android\sdk\platform-tools\adb.exe"));
            candidates.push(PathBuf::from(r"C:\Android\platform-tools\adb.exe"));
            candidates.push(PathBuf::from(r"C:\ProgramData\chocolatey\bin\adb.exe"));
        } else {
            candidates.push(PathBuf::from("/opt/homebrew/share/android-commandlinetools/platform-tools/adb"));
            candidates.push(PathBuf::from("/opt/homebrew/bin/adb"));
            candidates.push(PathBuf::from("/usr/local/bin/adb"));
            if let Ok(home) = env::var("HOME") {
                candidates.push(PathBuf::from(&home).join("Library/Android/sdk/platform-tools/adb"));
                candidates.push(PathBuf::from(&home).join("Android/Sdk/platform-tools/adb"));
            }
        }

        if let Some(path_os) = env::var_os("PATH") {
            for dir in env::split_paths(&path_os) {
                candidates.push(dir.join(bin_name));
            }
        }

        candidates.into_iter().find(|p| p.is_file())
    }

    pub async fn list_devices(&self) -> Result<Vec<AdbDevice>, String> {
        let adb = self.locate_adb().ok_or_else(|| {
            "未检测到 ADB：请重新安装 OpalCast 恢复内置工具，或指定自定义 adb.exe 路径".to_string()
        })?;
        let out = run_adb_command(&adb, &["devices", "-l"], QUICK_TIMEOUT).await?;
        if out.exit_code != 0 {
            return Err(format!("adb devices 执行失败: {}", out.combined_detail()));
        }
        Ok(parse_devices_output(&out.stdout))
    }

    pub async fn pair_wireless(&self, host: &str, port: u16, code: &str) -> Result<String, String> {
        let adb = self.locate_adb().ok_or_else(|| "未检测到 adb 工具".to_string())?;
        let target = format!("{}:{}", host.trim(), port);
        let clean_code = code.trim();
        let out = run_adb_command(&adb, &["pair", &target, clean_code], Duration::from_secs(15)).await?;
        let detail = out.combined_detail();
        if out.exit_code != 0 || detail.to_ascii_lowercase().contains("failed") {
            return Err(format!("无线调试配对失败: {detail}"));
        }
        Ok(detail)
    }

    pub async fn connect_wireless(&self, host: &str, port: u16) -> Result<String, String> {
        let adb = self.locate_adb().ok_or_else(|| "未检测到 adb 工具".to_string())?;
        let target = format!("{}:{}", host.trim(), port);
        let out = run_adb_command(&adb, &["connect", &target], Duration::from_secs(12)).await?;
        let detail = out.combined_detail();
        if out.exit_code != 0
            || detail.to_ascii_lowercase().contains("failed")
            || detail.to_ascii_lowercase().contains("cannot connect")
        {
            return Err(format!("无线 ADB 连接失败: {detail}"));
        }
        Ok(detail)
    }

    /// Sweeps stale `localabstract:opaldesk_stream` forwards left behind by prior crashed runs.
    pub async fn sweep_stale_forwards(&self) {
        let _guard = self.forward_lock.lock().await;
        let Some(adb) = self.locate_adb() else {
            return;
        };
        let listed = list_all_forwards(&adb).await;
        if listed.is_empty() {
            return;
        }
        let tracked = self
            .state
            .lock()
            .ok()
            .map(|s| s.active_forwards.clone())
            .unwrap_or_default();
        for entry in listed {
            if entry.remote_spec != REMOTE_FORWARD_SPEC {
                continue;
            }
            if !tracked.contains(&(entry.serial.clone(), entry.local_port)) {
                let _ = run_adb_command(
                    &adb,
                    &[
                        "-s",
                        &entry.serial,
                        "forward",
                        "--remove",
                        &format!("tcp:{}", entry.local_port),
                    ],
                    Duration::from_secs(3),
                )
                .await;
            }
        }
    }

    pub async fn bootstrap_and_forward(
        &self,
        serial: &str,
        preferred_port: Option<u16>,
    ) -> Result<AdbForwardResult, String> {
        if preferred_port == Some(0) {
            return Err("请输入 1 到 65535 之间的端口号".into());
        }
        let adb = self.locate_adb().ok_or_else(|| {
            "未检测到 ADB：请重新安装 OpalCast 或配置自定义 adb.exe 路径".to_string()
        })?;
        let clean_serial = serial.trim();
        if clean_serial.is_empty() {
            return Err("未选择目标 Android 设备序列号".into());
        }

        // Serialize per-manager forward lifecycle so concurrent desktop + popout launches
        // never TOCTOU-race into allocating duplicate host ports.
        let _guard = self.forward_lock.lock().await;

        ensure_daemon_running(&adb, clean_serial).await?;

        let live_forwards = list_all_forwards(&adb).await;
        // Prune dead in-memory entries no longer registered in the host adb server.
        if let Ok(mut s) = self.state.lock() {
            s.active_forwards.retain(|(ser, port)| {
                is_forward_present_in_list(&live_forwards, ser, *port)
            });
        }

        // Reuse an already-active forward for the same serial (including crash-surviving forwards)
        // when no explicit port is requested, and prune any extra duplicates for that serial.
        if preferred_port.is_none() {
            let matching_ports: Vec<u16> = live_forwards
                .iter()
                .filter(|f| f.serial == clean_serial && f.remote_spec == REMOTE_FORWARD_SPEC)
                .map(|f| f.local_port)
                .collect();
            if let Some(&reused_port) = matching_ports.first() {
                for &dup_port in matching_ports.iter().skip(1) {
                    let _ = run_adb_command(
                        &adb,
                        &["-s", clean_serial, "forward", "--remove", &format!("tcp:{dup_port}")],
                        Duration::from_secs(3),
                    )
                    .await;
                }
                if let Ok(mut s) = self.state.lock() {
                    let entry = (clean_serial.to_string(), reused_port);
                    if !s.active_forwards.contains(&entry) {
                        s.active_forwards.push(entry);
                    }
                }
                return Ok(AdbForwardResult {
                    serial: clean_serial.to_string(),
                    local_port: reused_port,
                    local_ws_url: format!("ws://127.0.0.1:{reused_port}/ws"),
                });
            }
        }

        let local_spec = preferred_port
            .map(|p| format!("tcp:{p}"))
            .unwrap_or_else(|| "tcp:0".to_string());

        let fwd = run_adb_command(
            &adb,
            &["-s", clean_serial, "forward", &local_spec, REMOTE_FORWARD_SPEC],
            QUICK_TIMEOUT,
        )
        .await?;
        if fwd.exit_code != 0 {
            return Err(format!("建立 ADB 端口转发失败: {}", fwd.combined_detail()));
        }

        let resolved_port = match preferred_port {
            Some(p) => p,
            None => fwd
                .stdout
                .trim()
                .parse::<u16>()
                .ok()
                .filter(|&p| p > 0)
                .ok_or_else(|| format!("无法解析 adb forward 分配端口: {}", fwd.stdout.trim()))?,
        };

        if let Ok(mut s) = self.state.lock() {
            let entry = (clean_serial.to_string(), resolved_port);
            if !s.active_forwards.contains(&entry) {
                s.active_forwards.push(entry);
            }
        }

        Ok(AdbForwardResult {
            serial: clean_serial.to_string(),
            local_port: resolved_port,
            local_ws_url: format!("ws://127.0.0.1:{resolved_port}/ws"),
        })
    }

    /// Removes tracked host ADB forwards on app exit with strict per-command and total timeouts
    /// so a wedged `adb` server can never hang shutdown.
    pub fn cleanup_all_forwards_sync(&self) {
        let forwards = self
            .state
            .lock()
            .ok()
            .map(|mut s| std::mem::take(&mut s.active_forwards))
            .unwrap_or_default();
        if forwards.is_empty() {
            return;
        }
        let Some(adb) = self.locate_adb() else {
            return;
        };
        let total_deadline = Instant::now() + SYNC_CLEANUP_TOTAL_BUDGET;
        for (serial, port) in forwards {
            let remaining = total_deadline.saturating_duration_since(Instant::now());
            if remaining.is_zero() {
                break;
            }
            let cmd_timeout = remaining.min(SYNC_CLEANUP_PER_CMD_TIMEOUT);
            run_sync_adb_with_timeout(
                &adb,
                &["-s", &serial, "forward", "--remove", &format!("tcp:{port}")],
                cmd_timeout,
            );
        }
    }
}

fn bundled_adb(root: &Path, bin_name: &str) -> Option<PathBuf> {
    let dir = root.join("platform-tools");
    let binary = dir.join(bin_name);
    if !binary.is_file() {
        return None;
    }
    if bin_name == "adb.exe"
        && !["AdbWinApi.dll", "AdbWinUsbApi.dll"]
            .iter()
            .all(|name| dir.join(name).is_file())
    {
        return None;
    }
    Some(binary)
}

fn run_sync_adb_with_timeout(adb: &Path, args: &[&str], timeout: Duration) {
    let mut cmd = std::process::Command::new(adb);
    cmd.args(args)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null());
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x08000000;
        cmd.creation_flags(CREATE_NO_WINDOW);
    }
    let Ok(mut child) = cmd.spawn() else {
        return;
    };
    let deadline = Instant::now() + timeout;
    loop {
        match child.try_wait() {
            Ok(Some(_)) => return,
            Ok(None) => {
                if Instant::now() >= deadline {
                    let _ = child.kill();
                    let _ = child.wait();
                    return;
                }
                std::thread::sleep(SYNC_WAIT_POLL_INTERVAL);
            }
            Err(_) => {
                let _ = child.kill();
                return;
            }
        }
    }
}

struct CmdOutput {
    exit_code: i32,
    stdout: String,
    stderr: String,
}

impl CmdOutput {
    fn combined_detail(&self) -> String {
        let mut parts = Vec::new();
        if !self.stderr.trim().is_empty() {
            parts.push(self.stderr.trim());
        }
        if !self.stdout.trim().is_empty() {
            parts.push(self.stdout.trim());
        }
        if parts.is_empty() {
            format!("exit {}", self.exit_code)
        } else {
            parts.join(" | ")
        }
    }
}

async fn run_adb_command(adb: &Path, args: &[&str], timeout: Duration) -> Result<CmdOutput, String> {
    let mut std_cmd = std::process::Command::new(adb);
    std_cmd
        .args(args)
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x08000000;
        std_cmd.creation_flags(CREATE_NO_WINDOW);
    }

    let mut cmd = tokio::process::Command::from(std_cmd);
    cmd.kill_on_drop(true);

    let out = tokio::time::timeout(timeout, cmd.output())
        .await
        .map_err(|_| format!("执行 adb {} 超时", args.first().copied().unwrap_or("")))?
        .map_err(|e| format!("启动 adb 进程失败: {e}"))?;

    Ok(CmdOutput {
        exit_code: out.status.code().unwrap_or(-1),
        stdout: String::from_utf8_lossy(&out.stdout).into_owned(),
        stderr: String::from_utf8_lossy(&out.stderr).into_owned(),
    })
}

async fn is_daemon_running(adb: &Path, serial: &str) -> Result<bool, String> {
    let check_cmd = format!(
        "pgrep -f '{DAEMON_PATTERN_SHORT}' || pgrep -f '{DAEMON_PATTERN_FULL}'"
    );
    let res = run_adb_command(adb, &["-s", serial, "shell", &check_cmd], QUICK_TIMEOUT).await?;
    Ok(res.exit_code == 0 && !res.stdout.trim().is_empty())
}

/// Parses `adb forward --list` output using exact whitespace tokens (preserving serials with spaces).
pub fn parse_forward_list_output(output: &str) -> Vec<ListedAdbForward> {
    let mut out = Vec::new();
    for raw_line in output.lines() {
        let line = raw_line.trim();
        if line.is_empty() {
            continue;
        }
        let Some((head_and_local, remote_spec)) = split_last_whitespace_token(line) else {
            continue;
        };
        let Some((serial_part, local_spec)) = split_last_whitespace_token(head_and_local) else {
            continue;
        };
        let Some(port_str) = local_spec.strip_prefix("tcp:") else {
            continue;
        };
        let Ok(local_port) = port_str.parse::<u16>() else {
            continue;
        };
        let serial = serial_part.trim();
        if serial.is_empty() || local_port == 0 {
            continue;
        }
        out.push(ListedAdbForward {
            serial: serial.to_string(),
            local_port,
            remote_spec: remote_spec.to_string(),
        });
    }
    out
}

fn split_last_whitespace_token(s: &str) -> Option<(&str, &str)> {
    let trimmed = s.trim_end();
    if trimmed.is_empty() {
        return None;
    }
    let idx = trimmed.rfind(char::is_whitespace)?;
    let head = trimmed[..idx].trim_end();
    let tail = &trimmed[idx..].trim_start();
    if head.is_empty() || tail.is_empty() {
        return None;
    }
    Some((head, tail))
}

pub fn is_forward_present_in_list(
    listed: &[ListedAdbForward],
    serial: &str,
    local_port: u16,
) -> bool {
    listed.iter().any(|entry| {
        entry.serial == serial
            && entry.local_port == local_port
            && entry.remote_spec == REMOTE_FORWARD_SPEC
    })
}

async fn list_all_forwards(adb: &Path) -> Vec<ListedAdbForward> {
    let Ok(out) = run_adb_command(adb, &["forward", "--list"], QUICK_TIMEOUT).await else {
        return Vec::new();
    };
    if out.exit_code != 0 {
        return Vec::new();
    }
    parse_forward_list_output(&out.stdout)
}

async fn is_helper_installed(adb: &Path, serial: &str) -> Result<bool, String> {
    let res = run_adb_command(
        adb,
        &["-s", serial, "shell", "pm", "path", HELPER_PACKAGE],
        QUICK_TIMEOUT,
    )
    .await?;
    Ok(res.exit_code == 0 && res.stdout.contains("package:"))
}

async fn ensure_daemon_running(adb: &Path, serial: &str) -> Result<(), String> {
    if is_daemon_running(adb, serial).await? {
        return Ok(());
    }

    let helper_installed = is_helper_installed(adb, serial).await?;
    let script = build_remote_bootstrap_script(helper_installed);
    let boot = run_adb_command(adb, &["-s", serial, "shell", &script], BOOTSTRAP_TIMEOUT).await?;

    if boot.exit_code == EXIT_CODE_NO_JAR {
        return Err(format!(
            "设备 {serial} 尚未安装 OpalDesk Android 客户端，请先在手机安装 APK"
        ));
    }
    if boot.exit_code == EXIT_CODE_UNTRUSTED_APK {
        return Err(format!(
            "设备 {serial} 上的 OpalDesk APK 签名校验未通过，已拒绝启动守护进程"
        ));
    }
    if boot.exit_code != 0 {
        return Err(format!(
            "拉起手机端 OpalDesk 守护进程失败: {}",
            boot.combined_detail()
        ));
    }

    tokio::time::sleep(Duration::from_millis(450)).await;
    if !is_daemon_running(adb, serial).await? {
        return Err("启动命令已执行，但未检测到手机端 OpalDeskDaemon 进程存活".into());
    }
    Ok(())
}

mod bootstrap;
pub use bootstrap::build_remote_bootstrap_script;

const KNOWN_ADB_STATES: &[&str] = &[
    "device",
    "unauthorized",
    "offline",
    "authorizing",
    "recovery",
    "sideload",
    "bootloader",
    "connecting",
];

pub fn parse_devices_output(output: &str) -> Vec<AdbDevice> {
    let mut devices = Vec::new();
    for raw_line in output.lines() {
        let line = raw_line.trim();
        if line.is_empty() || line.starts_with("List of devices") || line.starts_with('*') {
            continue;
        }
        let tokens: Vec<&str> = line.split_whitespace().collect();
        if tokens.len() < 2 {
            continue;
        }
        let (serial, state, attrs) = split_device_line(line, &tokens);
        if serial.is_empty() {
            continue;
        }

        let mut product = String::new();
        let mut model = String::new();
        let mut device_code = String::new();
        let mut transport_id = String::new();

        for attr in attrs {
            if let Some((k, v)) = attr.split_once(':') {
                match k {
                    "product" => product = v.to_string(),
                    "model" => model = v.replace('_', " "),
                    "device" => device_code = v.to_string(),
                    "transport_id" => transport_id = v.to_string(),
                    _ => {}
                }
            }
        }

        let display_name = if !model.is_empty() {
            model.clone()
        } else if !device_code.is_empty() {
            device_code.clone()
        } else {
            serial.clone()
        };

        devices.push(AdbDevice {
            serial,
            state,
            product,
            model,
            device_code,
            transport_id,
            display_name,
        });
    }
    devices
}

fn split_device_line<'a>(line: &'a str, tokens: &[&'a str]) -> (String, String, Vec<&'a str>) {
    for idx in 1..tokens.len() {
        let candidate = tokens[idx];
        if KNOWN_ADB_STATES.contains(&candidate)
            && tokens[idx + 1..].iter().all(|t| t.contains(':'))
        {
            if let Some(pos) = line.find(candidate) {
                let serial = line[..pos].trim().to_string();
                if !serial.is_empty() {
                    return (
                        serial,
                        candidate.to_string(),
                        tokens[idx + 1..].to_vec(),
                    );
                }
            }
        }
        if candidate == "no" && tokens.get(idx + 1) == Some(&"permissions") {
            if let Some(pos) = line.find("no") {
                let serial = line[..pos].trim().to_string();
                return (
                    serial,
                    "no_permissions".to_string(),
                    tokens[idx + 2..].to_vec(),
                );
            }
        }
    }
    (
        tokens[0].to_string(),
        tokens[1].to_string(),
        tokens[2..].to_vec(),
    )
}

#[cfg(test)]
mod tests;
