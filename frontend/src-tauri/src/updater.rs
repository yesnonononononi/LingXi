//! 应用自动更新与 Ed25519 签名安全校验。
//!
//! 安全边界（全部 fail-closed）：
//! 1. 下载 URL 白名单（仅 HTTPS、默认端口 443、无 userinfo、主机在白名单内），
//!    通过自定义 reqwest 重定向策略在每一次跳转（含 302）后强制重新校验。
//! 2. 版本只升不降（严格 SemVer 比较）+ `minSupportedVersion` 强制升级门槛。
//! 3. `forceupdate` / `minSupportedVersion` 必须通过内置 Ed25519 公钥验签；
//!    未签名正文忽略强制标记，签名非法则整包拒绝。
//! 4. 下载后按 `latest.yml` 中的 SHA-512（base64）做常量时间比对，校验失败自动删包。
//! 5. 仅在打包态启用；开发态返回 `disabled`。

use std::collections::HashMap;
use std::fs::{self, OpenOptions};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use base64::engine::general_purpose::STANDARD as BASE64_STD;
use base64::Engine;
use chrono::Local;
use ed25519_dalek::{Signature, VerifyingKey};
use reqwest::redirect::Policy;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha512};
use tauri::{AppHandle, Emitter};
use tauri_plugin_opener::OpenerExt;
use url::Url;

use crate::user_data;

const UPDATE_FEED_OWNER: &str = "yesnonononononi";
const UPDATE_FEED_REPO: &str = "LingXi";

const UPDATE_PUBLIC_KEY_PEM: &str = "-----BEGIN PUBLIC KEY-----\nMCowBQYDK2VwAyEAS6AFXz8kD4DCOy4IrSSkpF9X/hqkAwtuei+DwLaNrGg=\n-----END PUBLIC KEY-----";

const ALLOWED_DOWNLOAD_HOSTS: &[&str] = &[
    "github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
];

/// Tauri NSIS 被动更新参数：
/// - `/P`：被动模式，跳过向导交互仅显示进度条，自动沿用原安装目录覆盖安装；
/// - `/R`：安装完成后自动重启应用；
/// - `/UPDATE`：标记为应用内更新。
const NSIS_PASSIVE_UPDATE_ARGS: &[&str] = &["/P", "/R", "/UPDATE"];

/// 进入应用即检查：启动后很快发起首轮检查，发现新版本时通知才来得及出现在用户眼前。
const FIRST_CHECK_DELAY: Duration = Duration::from_secs(3);
const CHECK_INTERVAL: Duration = Duration::from_secs(6 * 60 * 60);
const PROGRESS_EMIT_INTERVAL: Duration = Duration::from_millis(150);

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateProgress {
    pub percent: u8,
    pub bytes_per_second: u64,
    pub transferred: u64,
    pub total: u64,
}

impl Default for UpdateProgress {
    fn default() -> Self {
        Self {
            percent: 0,
            bytes_per_second: 0,
            transferred: 0,
            total: 0,
        }
    }
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PendingUpdateView {
    pub version: String,
    pub release_notes: String,
    pub forceupdate: bool,
    pub mandatory: bool,
    pub installable: bool,
    pub reject_reason: Option<String>,
}

#[derive(Debug, Clone)]
struct PendingUpdate {
    version: String,
    release_notes: String,
    forceupdate: bool,
    mandatory: bool,
    installable: bool,
    reject_reason: Option<String>,
    download_url: String,
    expected_sha512: String,
    file_name: String,
    downloaded_file: Option<PathBuf>,
}

impl PendingUpdate {
    fn to_view(&self) -> PendingUpdateView {
        PendingUpdateView {
            version: self.version.clone(),
            release_notes: self.release_notes.clone(),
            forceupdate: self.forceupdate,
            mandatory: self.mandatory,
            installable: self.installable,
            reject_reason: self.reject_reason.clone(),
        }
    }

    fn to_persisted(&self) -> Option<PersistedPending> {
        self.downloaded_file.as_ref()?;
        Some(PersistedPending {
            version: self.version.clone(),
            release_notes: self.release_notes.clone(),
            forceupdate: self.forceupdate,
            mandatory: self.mandatory,
            download_url: self.download_url.clone(),
            expected_sha512: self.expected_sha512.clone(),
            file_name: self.file_name.clone(),
        })
    }
}

/// 已下载、待安装更新的落盘形态。
///
/// 为什么要落盘：用户点「稍后」后可能直接关掉应用，重进时要能接着装同一个包，
/// 而不是把安装包再下一遍。安装包路径不入盘 —— 恢复时按 `file_name` 从 updates
/// 目录推回，避免这条本地记录被改后指到目录外。
#[derive(Debug, Clone, Serialize, Deserialize)]
struct PersistedPending {
    version: String,
    release_notes: String,
    forceupdate: bool,
    mandatory: bool,
    download_url: String,
    expected_sha512: String,
    file_name: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateLookupResult {
    pub current_version: String,
    pub enabled: bool,
    pub phase: String,
    pub error: Option<String>,
    pub progress: UpdateProgress,
    pub pending: Option<PendingUpdateView>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateActionResult {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateStatePayload {
    pub state: String,
    pub current_version: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub available_version: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub release_notes: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub forceupdate: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub mandatory: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub installable: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub reject_reason: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub percent: Option<u8>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub bytes_per_second: Option<u64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub transferred: Option<u64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub total: Option<u64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub reason: Option<String>,
}

#[derive(Debug, Deserialize)]
struct GithubRelease {
    tag_name: Option<String>,
    body: Option<String>,
    #[serde(default)]
    assets: Vec<GithubAsset>,
}

#[derive(Debug, Deserialize)]
struct GithubAsset {
    name: String,
    browser_download_url: String,
}

struct UpdaterInner {
    enabled: bool,
    stopped: bool,
    phase: String,
    last_error: Option<String>,
    disabled_reason: Option<String>,
    progress: UpdateProgress,
    pending: Option<PendingUpdate>,
}

impl UpdaterInner {
    /// 是否已有「下载完成、待安装」的更新；这种状态不能被新一轮检查抹掉。
    fn has_downloaded_pending(&self) -> bool {
        self.phase == "downloaded"
            && self
                .pending
                .as_ref()
                .and_then(|p| p.downloaded_file.as_ref())
                .is_some()
    }
}

pub struct UpdaterManager {
    current_version: String,
    user_data_dir: PathBuf,
    inner: Mutex<UpdaterInner>,
    app: Mutex<Option<AppHandle>>,
    on_before_install: Mutex<Option<Arc<dyn Fn(&AppHandle) + Send + Sync>>>,
}

impl UpdaterManager {
    pub fn new(user_data_dir: PathBuf) -> Self {
        Self {
            current_version: env!("CARGO_PKG_VERSION").to_string(),
            user_data_dir,
            inner: Mutex::new(UpdaterInner {
                enabled: false,
                stopped: false,
                phase: "idle".to_string(),
                last_error: None,
                disabled_reason: None,
                progress: UpdateProgress::default(),
                pending: None,
            }),
            app: Mutex::new(None),
            on_before_install: Mutex::new(None),
        }
    }

    /// 初始化自动更新（仅打包态 Windows 启用，开发态自动禁用）。
    pub fn start<F>(self: &Arc<Self>, app: AppHandle, on_before_install: F)
    where
        F: Fn(&AppHandle) + Send + Sync + 'static,
    {
        if let Ok(mut guard) = self.app.lock() {
            *guard = Some(app);
        }
        if let Ok(mut guard) = self.on_before_install.lock() {
            *guard = Some(Arc::new(on_before_install));
        }

        if !user_data::is_packaged() {
            self.log_line("INFO", "开发态，自动更新已禁用");
            self.set_disabled("development");
            return;
        }
        if !cfg!(windows) {
            self.log_line("INFO", "非 Windows 平台无 NSIS 更新产物，已禁用");
            self.set_disabled("platform");
            return;
        }

        if let Ok(mut inner) = self.inner.lock() {
            inner.enabled = true;
            inner.phase = "idle".to_string();
            inner.disabled_reason = None;
        }
        self.restore_pending();
        self.log_line(
            "INFO",
            &format!(
                "已启用，feed={}/{}，当前 {}",
                UPDATE_FEED_OWNER, UPDATE_FEED_REPO, self.current_version
            ),
        );
        self.emit_state(None, None);

        let manager = Arc::clone(self);
        tauri::async_runtime::spawn(async move {
            tokio::time::sleep(FIRST_CHECK_DELAY).await;
            loop {
                if manager.is_stopped() {
                    break;
                }
                let _ = manager.check(false).await;
                tokio::time::sleep(CHECK_INTERVAL).await;
            }
        });
    }

    pub fn stop(&self) {
        if let Ok(mut inner) = self.inner.lock() {
            inner.stopped = true;
        }
    }

    fn is_stopped(&self) -> bool {
        self.inner.lock().map(|g| g.stopped).unwrap_or(true)
    }

    fn updates_dir(&self) -> PathBuf {
        self.user_data_dir.join("updates")
    }

    fn pending_state_path(&self) -> PathBuf {
        self.updates_dir().join("pending.json")
    }

    /// 记下「已下载、尚未安装」的更新，供跨重启的「稍后自行重启」接着用。
    fn persist_pending(&self) {
        let persisted = {
            let inner = self.inner.lock().unwrap();
            inner.pending.as_ref().and_then(PendingUpdate::to_persisted)
        };
        let Some(persisted) = persisted else { return };
        let Ok(json) = serde_json::to_vec_pretty(&persisted) else {
            self.log_line("WARN", "序列化待安装更新记录失败");
            return;
        };
        let path = self.pending_state_path();
        if let Some(parent) = path.parent() {
            let _ = fs::create_dir_all(parent);
        }
        if let Err(err) = fs::write(&path, json) {
            self.log_line("WARN", &format!("写入待安装更新记录失败: {err}"));
        }
    }

    fn clear_pending_state(&self) {
        let _ = fs::remove_file(self.pending_state_path());
    }

    /// 启动时接回上次下载完成、尚未安装的更新；版本已升或安装包不在则丢弃记录。
    fn restore_pending(&self) {
        let path = self.pending_state_path();
        let Ok(raw) = fs::read(&path) else { return };
        let Ok(saved) = serde_json::from_slice::<PersistedPending>(&raw) else {
            self.log_line("WARN", "待安装更新记录损坏，已丢弃");
            let _ = fs::remove_file(&path);
            return;
        };
        let installer = self.updates_dir().join(sanitize_file_name(&saved.file_name));
        let still_needed = matches!(
            is_update_allowed(&self.current_version, &saved.version, None),
            VersionGate::Allowed { .. }
        );
        if !still_needed || !installer.is_file() {
            let _ = fs::remove_file(&path);
            return;
        }
        if let Ok(mut inner) = self.inner.lock() {
            inner.pending = Some(PendingUpdate {
                version: saved.version,
                release_notes: saved.release_notes,
                forceupdate: saved.forceupdate,
                mandatory: saved.mandatory,
                installable: true,
                reject_reason: None,
                download_url: saved.download_url,
                expected_sha512: saved.expected_sha512,
                file_name: saved.file_name,
                downloaded_file: Some(installer),
            });
            inner.phase = "downloaded".to_string();
            inner.progress = UpdateProgress {
                percent: 100,
                ..UpdateProgress::default()
            };
            inner.last_error = None;
        }
        self.log_line("INFO", "已恢复上次下载完成、尚未安装的更新");
    }

    /// 同一份安装包已经下载过就复用它，别让「已下载」被新一轮检查打回「待下载」。
    fn reusable_downloaded_file(&self, version: &str, expected_sha512: &str) -> Option<PathBuf> {
        let inner = self.inner.lock().ok()?;
        let pending = inner.pending.as_ref()?;
        if !pending.installable
            || pending.version != version
            || pending.expected_sha512 != expected_sha512
        {
            return None;
        }
        pending
            .downloaded_file
            .as_ref()
            .filter(|path| path.is_file())
            .cloned()
    }

    /// 是否已有「下载完成、待安装」的更新；这种状态不能被新一轮检查抹掉。
    #[cfg(test)]
    fn has_downloaded_pending(&self) -> bool {
        self.inner
            .lock()
            .map(|inner| inner.has_downloaded_pending())
            .unwrap_or(false)
    }

    fn set_disabled(&self, reason: &str) {
        if let Ok(mut inner) = self.inner.lock() {
            inner.enabled = false;
            inner.phase = "disabled".to_string();
            inner.disabled_reason = Some(reason.to_string());
        }
        self.emit_state(None, Some(reason.to_string()));
    }

    pub fn get_state(&self) -> UpdateLookupResult {
        let inner = self.inner.lock().unwrap();
        UpdateLookupResult {
            current_version: self.current_version.clone(),
            enabled: inner.enabled,
            phase: inner.phase.clone(),
            error: inner.last_error.clone(),
            progress: inner.progress.clone(),
            pending: inner.pending.as_ref().map(PendingUpdate::to_view),
        }
    }

    pub async fn check(self: &Arc<Self>, manual: bool) -> UpdateActionResult {
        let has_downloaded = {
            let mut inner = self.inner.lock().unwrap();
            if !inner.enabled {
                drop(inner);
                if manual {
                    self.set_error("当前环境不支持自动更新");
                }
                return UpdateActionResult {
                    ok: false,
                    error: Some("当前环境不支持自动更新".to_string()),
                };
            }
            // 正在检查、下载或安装时不再发起新一轮检查，避免把下载中的阶段打回 checking/available
            if matches!(
                inner.phase.as_str(),
                "checking" | "downloading" | "installing"
            ) {
                return UpdateActionResult {
                    ok: true,
                    error: None,
                };
            }
            // 已下载完成的更新保持「待安装」：检查只在后台看有没有更新的版本，
            // 不该把已就绪的安装包显示成「检查中 / 待下载」。
            let downloaded = inner.has_downloaded_pending();
            if !downloaded {
                inner.phase = "checking".to_string();
                inner.last_error = None;
            }
            downloaded
        };
        if !has_downloaded {
            self.emit_state(None, None);
        }

        match self.fetch_latest_release().await {
            Ok(Some(candidate)) => {
                self.handle_candidate(candidate).await;
                UpdateActionResult {
                    ok: true,
                    error: None,
                }
            }
            Ok(None) => {
                if has_downloaded || self.is_busy_download_or_install() {
                    return UpdateActionResult {
                        ok: true,
                        error: None,
                    };
                }
                if let Ok(mut inner) = self.inner.lock() {
                    if matches!(inner.phase.as_str(), "downloading" | "installing") {
                        return UpdateActionResult {
                            ok: true,
                            error: None,
                        };
                    }
                    inner.pending = None;
                    inner.phase = "not-available".to_string();
                    inner.last_error = None;
                }
                self.clear_pending_state();
                self.emit_state(None, None);
                UpdateActionResult {
                    ok: true,
                    error: None,
                }
            }
            Err(err) => {
                self.log_line("WARN", &format!("检查更新失败: {err}"));
                if self.is_busy_download_or_install() {
                    return UpdateActionResult {
                        ok: false,
                        error: Some(err),
                    };
                }
                if manual {
                    self.set_error(&err);
                } else if !has_downloaded {
                    self.set_phase("idle", None);
                }
                UpdateActionResult {
                    ok: false,
                    error: Some(err),
                }
            }
        }
    }

    fn is_busy_download_or_install(&self) -> bool {
        self.inner
            .lock()
            .map(|inner| matches!(inner.phase.as_str(), "downloading" | "installing"))
            .unwrap_or(false)
    }

    pub async fn download(self: &Arc<Self>) -> UpdateActionResult {
        let (download_url, expected_sha512, file_name) = {
            let mut inner = self.inner.lock().unwrap();
            // 单飞守卫：正在下载时直接复用当前任务，避免并发下载互相覆写进度与 .part 文件
            if inner.phase == "downloading" {
                return UpdateActionResult {
                    ok: true,
                    error: None,
                };
            }
            if inner.phase == "installing" {
                return UpdateActionResult {
                    ok: false,
                    error: Some("正在安装更新".to_string()),
                };
            }
            let Some(pending) = inner.pending.as_ref() else {
                return UpdateActionResult {
                    ok: false,
                    error: Some("当前没有可安装的更新".to_string()),
                };
            };
            if !pending.installable {
                return UpdateActionResult {
                    ok: false,
                    error: Some(
                        pending
                            .reject_reason
                            .clone()
                            .unwrap_or_else(|| "当前更新不可安装".to_string()),
                    ),
                };
            }
            if inner.phase == "downloaded"
                && pending
                    .downloaded_file
                    .as_ref()
                    .is_some_and(|p| p.is_file())
            {
                return UpdateActionResult {
                    ok: true,
                    error: None,
                };
            }
            let tuple = (
                pending.download_url.clone(),
                pending.expected_sha512.clone(),
                pending.file_name.clone(),
            );
            inner.progress = UpdateProgress::default();
            inner.phase = "downloading".to_string();
            inner.last_error = None;
            tuple
        };
        self.emit_state(None, None);

        if let Err(reason) = validate_download_url(&download_url) {
            let msg = format!("已拦截非白名单下载地址（{reason}）");
            self.log_line("ERROR", &msg);
            self.set_error(&msg);
            return UpdateActionResult {
                ok: false,
                error: Some(msg),
            };
        }

        let client = match build_guarded_client() {
            Ok(c) => c,
            Err(err) => {
                self.set_error(&err);
                return UpdateActionResult {
                    ok: false,
                    error: Some(err),
                };
            }
        };

        let mut response = match client
            .get(&download_url)
            .header(
                reqwest::header::USER_AGENT,
                format!("LX-Updater/{}", self.current_version),
            )
            .send()
            .await
        {
            Ok(resp) => resp,
            Err(err) => {
                let msg = format!("下载更新失败: {err}");
                self.log_line("ERROR", &msg);
                self.set_error(&msg);
                return UpdateActionResult {
                    ok: false,
                    error: Some(msg),
                };
            }
        };

        if !response.status().is_success() {
            let msg = format!("下载更新失败: HTTP {}", response.status().as_u16());
            self.log_line("ERROR", &msg);
            self.set_error(&msg);
            return UpdateActionResult {
                ok: false,
                error: Some(msg),
            };
        }

        let updates_dir = self.updates_dir();
        if let Err(err) = fs::create_dir_all(&updates_dir) {
            let msg = format!("创建更新缓存目录失败: {err}");
            self.set_error(&msg);
            return UpdateActionResult {
                ok: false,
                error: Some(msg),
            };
        }

        let safe_name = sanitize_file_name(&file_name);
        let target_path = updates_dir.join(&safe_name);
        let part_path = updates_dir.join(format!("{safe_name}.part"));
        let mut out_file = match fs::File::create(&part_path) {
            Ok(f) => f,
            Err(err) => {
                let msg = format!("创建临时安装包失败: {err}");
                self.set_error(&msg);
                return UpdateActionResult {
                    ok: false,
                    error: Some(msg),
                };
            }
        };

        let total = response.content_length().unwrap_or(0);
        let mut transferred: u64 = 0;
        let mut hasher = Sha512::new();
        let started_at = Instant::now();
        let mut last_emit = Instant::now();

        loop {
            match response.chunk().await {
                Ok(Some(chunk)) => {
                    if let Err(err) = out_file.write_all(&chunk) {
                        let _ = fs::remove_file(&part_path);
                        let msg = format!("写入安装包失败: {err}");
                        self.set_error(&msg);
                        return UpdateActionResult {
                            ok: false,
                            error: Some(msg),
                        };
                    }
                    hasher.update(&chunk);
                    transferred += chunk.len() as u64;

                    if last_emit.elapsed() >= PROGRESS_EMIT_INTERVAL {
                        last_emit = Instant::now();
                        let elapsed_secs = started_at.elapsed().as_secs_f64().max(0.001);
                        let bps = (transferred as f64 / elapsed_secs) as u64;
                        let percent = if total > 0 {
                            ((transferred.saturating_mul(100)) / total).min(100) as u8
                        } else {
                            0
                        };
                        if let Ok(mut inner) = self.inner.lock() {
                            inner.progress = UpdateProgress {
                                percent,
                                bytes_per_second: bps,
                                transferred,
                                total,
                            };
                        }
                        self.emit_state(None, None);
                    }
                }
                Ok(None) => break,
                Err(err) => {
                    let _ = fs::remove_file(&part_path);
                    let msg = format!("下载流中断: {err}");
                    self.log_line("ERROR", &msg);
                    self.set_error(&msg);
                    return UpdateActionResult {
                        ok: false,
                        error: Some(msg),
                    };
                }
            }
        }

        if let Err(err) = out_file.flush() {
            let _ = fs::remove_file(&part_path);
            let msg = format!("刷新安装包文件失败: {err}");
            self.set_error(&msg);
            return UpdateActionResult {
                ok: false,
                error: Some(msg),
            };
        }
        drop(out_file);

        let actual_sha512 = BASE64_STD.encode(hasher.finalize());
        if !constant_time_eq(actual_sha512.as_bytes(), expected_sha512.trim().as_bytes()) {
            let _ = fs::remove_file(&part_path);
            let msg = "安装包 SHA-512 校验失败，已拒绝安装".to_string();
            self.log_line("ERROR", &msg);
            self.set_error(&msg);
            return UpdateActionResult {
                ok: false,
                error: Some(msg),
            };
        }

        let _ = fs::remove_file(&target_path);
        if let Err(err) = fs::rename(&part_path, &target_path) {
            let _ = fs::remove_file(&part_path);
            let msg = format!("保存安装包失败: {err}");
            self.set_error(&msg);
            return UpdateActionResult {
                ok: false,
                error: Some(msg),
            };
        }

        let mandatory = {
            let mut inner = self.inner.lock().unwrap();
            let is_mandatory = inner.pending.as_ref().map(|p| p.mandatory).unwrap_or(false);
            if let Some(pending) = inner.pending.as_mut() {
                pending.downloaded_file = Some(target_path.clone());
            }
            inner.progress = UpdateProgress {
                percent: 100,
                bytes_per_second: 0,
                transferred,
                total: if total > 0 { total } else { transferred },
            };
            inner.phase = "downloaded".to_string();
            inner.last_error = None;
            is_mandatory
        };
        self.log_line("INFO", &format!("更新下载并校验完成: {}", target_path.display()));
        self.persist_pending();
        self.emit_state(None, None);

        if mandatory {
            self.log_line("INFO", "强制更新已下载完成，自动安装");
            return self.install();
        }

        UpdateActionResult {
            ok: true,
            error: None,
        }
    }

    pub fn install(&self) -> UpdateActionResult {
        let installer_path = {
            let inner = self.inner.lock().unwrap();
            let Some(pending) = inner.pending.as_ref() else {
                return UpdateActionResult {
                    ok: false,
                    error: Some("当前没有可安装的更新".to_string()),
                };
            };
            if !pending.installable {
                return UpdateActionResult {
                    ok: false,
                    error: Some("当前没有可安装的更新".to_string()),
                };
            }
            if inner.phase != "downloaded" {
                return UpdateActionResult {
                    ok: false,
                    error: Some("更新尚未下载完成，无法安装".to_string()),
                };
            }
            match pending.downloaded_file.clone() {
                Some(path) if path.is_file() => path,
                _ => {
                    return UpdateActionResult {
                        ok: false,
                        error: Some("安装包文件已丢失，请重新下载".to_string()),
                    };
                }
            }
        };

        self.set_phase("installing", None);

        let app_handle = self.app.lock().ok().and_then(|g| g.clone());
        let before_hook = self.on_before_install.lock().ok().and_then(|g| g.clone());

        match std::process::Command::new(&installer_path)
            .args(NSIS_PASSIVE_UPDATE_ARGS)
            .spawn()
        {
            Ok(_) => {
                self.log_line(
                    "INFO",
                    &format!(
                        "已启动安装程序: {} {}",
                        installer_path.display(),
                        NSIS_PASSIVE_UPDATE_ARGS.join(" ")
                    ),
                );
                self.clear_pending_state();
                if let Some(handle) = app_handle {
                    std::thread::spawn(move || {
                        // 立即回收后端 JVM 释放 resources/backend 文件锁，避免 NSIS 覆盖安装冲突；
                        // 留短暂窗口让 IPC 返回后再退出主进程。
                        if let Some(hook) = before_hook {
                            hook(&handle);
                        }
                        std::thread::sleep(Duration::from_millis(150));
                        handle.exit(0);
                    });
                }
                UpdateActionResult {
                    ok: true,
                    error: None,
                }
            }
            Err(err) => {
                let msg = format!("启动安装失败：{err}");
                self.log_line("ERROR", &msg);
                self.set_error(&msg);
                UpdateActionResult {
                    ok: false,
                    error: Some(msg),
                }
            }
        }
    }

    pub fn open_log(&self, app: &AppHandle) -> bool {
        let log_path = self.log_file_path();
        if log_path.is_file() {
            return app
                .opener()
                .open_path(log_path.to_string_lossy().into_owned(), None::<&str>)
                .is_ok();
        }
        let log_dir = self.user_data_dir.join("logs");
        let _ = fs::create_dir_all(&log_dir);
        app.opener()
            .open_path(log_dir.to_string_lossy().into_owned(), None::<&str>)
            .is_ok()
    }

    async fn fetch_latest_release(&self) -> Result<Option<ReleaseCandidate>, String> {
        let client = build_api_client()?;
        let api_url = format!(
            "https://api.github.com/repos/{}/{}/releases/latest",
            UPDATE_FEED_OWNER, UPDATE_FEED_REPO
        );
        let resp = client
            .get(&api_url)
            .header(
                reqwest::header::USER_AGENT,
                format!("LX-Updater/{}", self.current_version),
            )
            .header(reqwest::header::ACCEPT, "application/vnd.github+json")
            .send()
            .await
            .map_err(|e| format!("请求 GitHub Release 失败: {e}"))?;

        if resp.status().as_u16() == 404 {
            return Ok(None);
        }
        if !resp.status().is_success() {
            return Err(format!("GitHub Release 返回 HTTP {}", resp.status().as_u16()));
        }

        let release: GithubRelease = resp
            .json()
            .await
            .map_err(|e| format!("解析 Release JSON 失败: {e}"))?;

        let yml_asset = release
            .assets
            .iter()
            .find(|a| a.name.eq_ignore_ascii_case("latest.yml"));
        let Some(yml_asset) = yml_asset else {
            return Ok(None);
        };

        validate_download_url(&yml_asset.browser_download_url)
            .map_err(|r| format!("已拦截非白名单 latest.yml 地址（{r}）"))?;

        let dl_client = build_guarded_client()?;
        let yml_text = dl_client
            .get(&yml_asset.browser_download_url)
            .header(
                reqwest::header::USER_AGENT,
                format!("LX-Updater/{}", self.current_version),
            )
            .send()
            .await
            .map_err(|e| format!("下载 latest.yml 失败: {e}"))?
            .error_for_status()
            .map_err(|e| format!("读取 latest.yml 失败: {e}"))?
            .text()
            .await
            .map_err(|e| format!("解码 latest.yml 失败: {e}"))?;

        let parsed = parse_latest_yml(&yml_text)?;
        let target_version = if !parsed.version.is_empty() {
            parsed.version
        } else {
            release
                .tag_name
                .unwrap_or_default()
                .trim_start_matches(['v', 'V'])
                .to_string()
        };

        let installer_asset = release
            .assets
            .iter()
            .find(|a| a.name == parsed.file_name)
            .or_else(|| {
                release
                    .assets
                    .iter()
                    .find(|a| a.name.to_ascii_lowercase().ends_with("-setup.exe") || a.name.to_ascii_lowercase().ends_with(".exe"))
            })
            .ok_or_else(|| format!("Release 中未找到安装包资产: {}", parsed.file_name))?;

        validate_download_url(&installer_asset.browser_download_url)
            .map_err(|r| format!("已拦截非白名单下载地址（{r}）"))?;

        Ok(Some(ReleaseCandidate {
            version: target_version,
            release_notes: release.body.unwrap_or_default(),
            sha512: parsed.sha512,
            file_name: installer_asset.name.clone(),
            download_url: installer_asset.browser_download_url.clone(),
        }))
    }

    async fn handle_candidate(self: &Arc<Self>, candidate: ReleaseCandidate) {
        if self.is_busy_download_or_install() {
            return;
        }
        self.log_line(
            "INFO",
            &format!(
                "远端版本 {}（当前 {}）",
                candidate.version, self.current_version
            ),
        );

        let claim_check = verify_claim(&candidate.version, &candidate.sha512, &candidate.release_notes);
        let (forceupdate, min_supported) = match claim_check {
            Ok(v) => v,
            Err(reason) => {
                if let Ok(mut inner) = self.inner.lock() {
                    if matches!(inner.phase.as_str(), "downloading" | "installing") {
                        return;
                    }
                    inner.pending = Some(PendingUpdate {
                        version: candidate.version,
                        release_notes: candidate.release_notes,
                        forceupdate: false,
                        mandatory: false,
                        installable: false,
                        reject_reason: Some(reason.clone()),
                        download_url: candidate.download_url,
                        expected_sha512: candidate.sha512,
                        file_name: candidate.file_name,
                        downloaded_file: None,
                    });
                    inner.phase = "error".to_string();
                    inner.last_error = Some(reason.clone());
                }
                self.clear_pending_state();
                self.emit_state(Some(reason), None);
                return;
            }
        };

        match is_update_allowed(
            &self.current_version,
            &candidate.version,
            min_supported.as_deref(),
        ) {
            VersionGate::Rejected { reason, is_same } => {
                if let Ok(mut inner) = self.inner.lock() {
                    if matches!(inner.phase.as_str(), "downloading" | "installing") {
                        return;
                    }
                    inner.pending = Some(PendingUpdate {
                        version: candidate.version,
                        release_notes: candidate.release_notes,
                        forceupdate: false,
                        mandatory: false,
                        installable: false,
                        reject_reason: if is_same { None } else { Some(reason) },
                        download_url: candidate.download_url,
                        expected_sha512: candidate.sha512,
                        file_name: candidate.file_name,
                        downloaded_file: None,
                    });
                    inner.phase = "not-available".to_string();
                    inner.last_error = None;
                }
                self.clear_pending_state();
                self.emit_state(None, None);
                return;
            }
            VersionGate::Allowed { mandatory: gate_mandatory } => {
                let mandatory = forceupdate || gate_mandatory;
                let reused = self.reusable_downloaded_file(&candidate.version, &candidate.sha512);
                let downloaded = reused.is_some();
                if let Ok(mut inner) = self.inner.lock() {
                    if matches!(inner.phase.as_str(), "downloading" | "installing") {
                        return;
                    }
                    inner.pending = Some(PendingUpdate {
                        version: candidate.version,
                        release_notes: candidate.release_notes,
                        forceupdate,
                        mandatory,
                        installable: true,
                        reject_reason: None,
                        download_url: candidate.download_url,
                        expected_sha512: candidate.sha512,
                        file_name: candidate.file_name,
                        downloaded_file: reused,
                    });
                    inner.phase = if downloaded { "downloaded" } else { "available" }.to_string();
                    if downloaded {
                        inner.progress = UpdateProgress {
                            percent: 100,
                            ..UpdateProgress::default()
                        };
                    }
                    inner.last_error = None;
                }
                self.emit_state(None, None);

                if mandatory && !downloaded {
                    self.log_line("INFO", "强制更新，自动开始下载");
                    let manager = Arc::clone(self);
                    tauri::async_runtime::spawn(async move {
                        let _ = manager.download().await;
                    });
                }
            }
        }
    }

    fn set_phase(&self, phase: &str, error: Option<String>) {
        if let Ok(mut inner) = self.inner.lock() {
            inner.phase = phase.to_string();
            inner.last_error = error.clone();
        }
        self.emit_state(error, None);
    }

    fn set_error(&self, message: &str) {
        self.set_phase("error", Some(message.to_string()));
    }

    fn emit_state(&self, explicit_error: Option<String>, reason: Option<String>) {
        let payload = {
            let inner = self.inner.lock().unwrap();
            let pending = inner.pending.as_ref();
            let is_dl = inner.phase == "downloading" || inner.phase == "downloaded";
            UpdateStatePayload {
                state: inner.phase.clone(),
                current_version: self.current_version.clone(),
                available_version: pending.map(|p| p.version.clone()),
                release_notes: pending.map(|p| p.release_notes.clone()),
                forceupdate: pending.map(|p| p.forceupdate),
                mandatory: pending.map(|p| p.mandatory),
                installable: pending.map(|p| p.installable),
                reject_reason: pending.and_then(|p| p.reject_reason.clone()),
                percent: is_dl.then_some(inner.progress.percent),
                bytes_per_second: is_dl.then_some(inner.progress.bytes_per_second),
                transferred: is_dl.then_some(inner.progress.transferred),
                total: is_dl.then_some(inner.progress.total),
                error: explicit_error.or_else(|| inner.last_error.clone()),
                reason: reason.or_else(|| inner.disabled_reason.clone()),
            }
        };

        if let Some(app) = self.app.lock().ok().and_then(|g| g.clone()) {
            let _ = app.emit("updater:state", payload);
        }
    }

    fn log_file_path(&self) -> PathBuf {
        self.user_data_dir.join("logs").join("updater.log")
    }

    fn log_line(&self, level: &str, msg: &str) {
        let line = format!(
            "[{}] [{}] [updater] {}\n",
            Local::now().format("%Y-%m-%d %H:%M:%S"),
            level,
            msg
        );
        let path = self.log_file_path();
        if let Some(parent) = path.parent() {
            let _ = fs::create_dir_all(parent);
        }
        if let Ok(mut file) = OpenOptions::new().create(true).append(true).open(&path) {
            let _ = file.write_all(line.as_bytes());
        }
    }
}

struct ReleaseCandidate {
    version: String,
    release_notes: String,
    sha512: String,
    file_name: String,
    download_url: String,
}

struct LatestYmlInfo {
    version: String,
    file_name: String,
    sha512: String,
}

fn parse_latest_yml(text: &str) -> Result<LatestYmlInfo, String> {
    let mut version = String::new();
    let mut file_name = String::new();
    let mut sha512 = String::new();

    for raw_line in text.lines() {
        let line = raw_line.trim();
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        if version.is_empty() {
            if let Some(rest) = line.strip_prefix("version:") {
                version = strip_yaml_quotes(rest.trim());
                continue;
            }
        }
        if file_name.is_empty() {
            if let Some(rest) = line.strip_prefix("- url:").or_else(|| line.strip_prefix("path:")) {
                file_name = strip_yaml_quotes(rest.trim());
                continue;
            }
        }
        if sha512.is_empty() {
            if let Some(rest) = line.strip_prefix("sha512:") {
                sha512 = strip_yaml_quotes(rest.trim());
                continue;
            }
        }
    }

    if sha512.is_empty() {
        return Err("latest.yml 缺少 sha512 字段".to_string());
    }
    if file_name.is_empty() {
        return Err("latest.yml 缺少安装包文件名".to_string());
    }
    Ok(LatestYmlInfo {
        version,
        file_name,
        sha512,
    })
}

fn strip_yaml_quotes(s: &str) -> String {
    let trimmed = s.trim();
    if (trimmed.starts_with('"') && trimmed.ends_with('"'))
        || (trimmed.starts_with('\'') && trimmed.ends_with('\''))
    {
        if trimmed.len() >= 2 {
            return trimmed[1..trimmed.len() - 1].to_string();
        }
    }
    trimmed.to_string()
}

fn sanitize_file_name(name: &str) -> String {
    let base = Path::new(name)
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("LX-Setup.exe");
    let cleaned: String = base
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_') {
                c
            } else {
                '_'
            }
        })
        .collect();
    if cleaned.is_empty() {
        "LX-Setup.exe".to_string()
    } else {
        cleaned
    }
}

fn validate_download_url(raw: &str) -> Result<(), String> {
    let parsed = Url::parse(raw).map_err(|_| "URL 格式非法".to_string())?;
    if parsed.scheme() != "https" {
        return Err(format!("不允许的协议: {}", parsed.scheme()));
    }
    if !parsed.username().is_empty() || parsed.password().is_some() {
        return Err("URL 包含非法认证信息".to_string());
    }
    if let Some(port) = parsed.port() {
        if port != 443 {
            return Err(format!("不允许的非标准端口: {port}"));
        }
    }
    let host = parsed
        .host_str()
        .ok_or_else(|| "URL 缺少主机名".to_string())?
        .to_ascii_lowercase();
    if !ALLOWED_DOWNLOAD_HOSTS.iter().any(|allowed| *allowed == host) {
        return Err(format!("主机不在白名单内: {host}"));
    }
    Ok(())
}

fn build_api_client() -> Result<reqwest::Client, String> {
    reqwest::Client::builder()
        .timeout(Duration::from_secs(20))
        .redirect(Policy::limited(5))
        .build()
        .map_err(|e| format!("初始化 HTTP 客户端失败: {e}"))
}

fn build_guarded_client() -> Result<reqwest::Client, String> {
    let policy = Policy::custom(|attempt| {
        if attempt.previous().len() >= 10 {
            return attempt.error("重定向次数过多");
        }
        let next_url = attempt.url().as_str();
        match validate_download_url(next_url) {
            Ok(()) => attempt.follow(),
            Err(reason) => attempt.error(format!("重定向目标不在白名单内（{reason}）")),
        }
    });
    reqwest::Client::builder()
        .connect_timeout(Duration::from_secs(20))
        .redirect(policy)
        .build()
        .map_err(|e| format!("初始化下载客户端失败: {e}"))
}

#[derive(Debug, Clone, PartialEq, Eq)]
struct SemVer {
    major: u64,
    minor: u64,
    patch: u64,
    pre: Vec<String>,
}

fn parse_semver(raw: &str) -> Option<SemVer> {
    let trimmed = raw.trim().trim_start_matches(['v', 'V']);
    let without_build = trimmed.split('+').next()?;
    let (core, pre_part) = match without_build.split_once('-') {
        Some((c, p)) => (c, Some(p)),
        None => (without_build, None),
    };
    let mut parts = core.split('.');
    let major = parts.next()?.parse::<u64>().ok()?;
    let minor = parts.next()?.parse::<u64>().ok()?;
    let patch = parts.next()?.parse::<u64>().ok()?;
    if parts.next().is_some() {
        return None;
    }
    let pre = pre_part
        .map(|p| p.split('.').map(ToString::to_string).collect())
        .unwrap_or_default();
    Some(SemVer {
        major,
        minor,
        patch,
        pre,
    })
}

fn compare_semver(a: &SemVer, b: &SemVer) -> std::cmp::Ordering {
    use std::cmp::Ordering;
    match a
        .major
        .cmp(&b.major)
        .then(a.minor.cmp(&b.minor))
        .then(a.patch.cmp(&b.patch))
    {
        Ordering::Equal => match (a.pre.is_empty(), b.pre.is_empty()) {
            (true, true) => Ordering::Equal,
            (true, false) => Ordering::Greater,
            (false, true) => Ordering::Less,
            (false, false) => {
                for (la, lb) in a.pre.iter().zip(b.pre.iter()) {
                    let ord = match (la.parse::<u64>(), lb.parse::<u64>()) {
                        (Ok(na), Ok(nb)) => na.cmp(&nb),
                        (Ok(_), Err(_)) => Ordering::Less,
                        (Err(_), Ok(_)) => Ordering::Greater,
                        (Err(_), Err(_)) => la.cmp(lb),
                    };
                    if ord != Ordering::Equal {
                        return ord;
                    }
                }
                a.pre.len().cmp(&b.pre.len())
            }
        },
        other => other,
    }
}

enum VersionGate {
    Allowed { mandatory: bool },
    Rejected { reason: String, is_same: bool },
}

fn is_update_allowed(
    current_version: &str,
    target_version: &str,
    min_supported: Option<&str>,
) -> VersionGate {
    let Some(cur) = parse_semver(current_version) else {
        return VersionGate::Rejected {
            reason: format!("当前版本号格式非法: {current_version}"),
            is_same: false,
        };
    };
    let Some(target) = parse_semver(target_version) else {
        return VersionGate::Rejected {
            reason: format!("远端版本号格式非法: {target_version}"),
            is_same: false,
        };
    };

    match compare_semver(&target, &cur) {
        std::cmp::Ordering::Equal => VersionGate::Rejected {
            reason: "已是最新版本".to_string(),
            is_same: true,
        },
        std::cmp::Ordering::Less => VersionGate::Rejected {
            reason: format!("禁止降级更新（{current_version} → {target_version}）"),
            is_same: false,
        },
        std::cmp::Ordering::Greater => {
            let mandatory = min_supported
                .and_then(parse_semver)
                .map(|min_v| compare_semver(&cur, &min_v) == std::cmp::Ordering::Less)
                .unwrap_or(false);
            VersionGate::Allowed { mandatory }
        }
    }
}

fn parse_update_claim(release_notes: &str) -> HashMap<String, String> {
    let mut out = HashMap::new();
    if release_notes.is_empty() {
        return out;
    }

    let body = extract_markdown_claim(release_notes)
        .or_else(|| extract_html_claim(release_notes).map(|s| decode_html_entities(&s)));

    let Some(body) = body else {
        return out;
    };

    for raw_line in body.lines() {
        let trimmed = raw_line.trim();
        if trimmed.is_empty() || trimmed.starts_with('#') {
            continue;
        }
        if let Some((k, v)) = trimmed.split_once('=') {
            let key = k.trim();
            if !key.is_empty() {
                out.insert(key.to_string(), v.trim().to_string());
            }
        }
    }
    out
}

fn extract_markdown_claim(text: &str) -> Option<String> {
    let lower = text.to_ascii_lowercase();
    let start_marker = "```lx-update";
    let idx = lower.find(start_marker)?;
    let after_marker = &text[idx + start_marker.len()..];
    let newline_pos = after_marker.find('\n')?;
    let body_start = &after_marker[newline_pos + 1..];
    let end_idx = body_start.find("```")?;
    Some(body_start[..end_idx].to_string())
}

fn extract_html_claim(text: &str) -> Option<String> {
    let lower = text.to_ascii_lowercase();
    let needle = "language-lx-update";
    let idx = lower.find(needle)?;
    let after_attr = &text[idx + needle.len()..];
    let open_end = after_attr.find('>')?;
    let body_start = &after_attr[open_end + 1..];
    let close_idx = body_start.to_ascii_lowercase().find("</code>")?;
    Some(body_start[..close_idx].to_string())
}

fn decode_html_entities(text: &str) -> String {
    text.replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&amp;", "&")
}

fn build_signature_payload(
    version: &str,
    sha512: &str,
    forceupdate: bool,
    min_supported: Option<&str>,
) -> String {
    format!(
        "version={version}\nsha512={sha512}\nforceupdate={}\nminSupportedVersion={}",
        if forceupdate { "true" } else { "false" },
        min_supported.unwrap_or("")
    )
}

fn verify_claim(
    version: &str,
    sha512: &str,
    release_notes: &str,
) -> Result<(bool, Option<String>), String> {
    let claim = parse_update_claim(release_notes);
    let Some(sig_b64) = claim.get("signature").filter(|s| !s.is_empty()) else {
        // 默认 fail-closed：缺少签名即拒绝更新；仅非打包开发态显式设置环境变量时允许跳过
        let allow_dev_unsigned = !crate::user_data::is_packaged()
            && std::env::var("LINGXI_ALLOW_UNSIGNED_UPDATE").as_deref() == Ok("1");
        if allow_dev_unsigned {
            return Ok((false, None));
        }
        return Err("更新声明缺少 Ed25519 签名，已拒绝更新".to_string());
    };

    let force_raw = claim.get("forceupdate").map(|s| s.as_str()).unwrap_or("false");
    let forceupdate = force_raw == "true" || force_raw == "1";
    let min_supported = claim
        .get("minSupportedVersion")
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty());

    let payload = build_signature_payload(version, sha512, forceupdate, min_supported.as_deref());
    verify_ed25519_signature(&payload, sig_b64)?;
    Ok((forceupdate, min_supported))
}

fn verify_ed25519_signature(payload: &str, signature_b64: &str) -> Result<(), String> {
    let pem_body: String = UPDATE_PUBLIC_KEY_PEM
        .lines()
        .map(str::trim)
        .filter(|line| !line.is_empty() && !line.starts_with("-----"))
        .collect();
    let der = BASE64_STD
        .decode(&pem_body)
        .map_err(|e| format!("内置更新公钥 Base64 解码失败: {e}"))?;
    // Ed25519 SubjectPublicKeyInfo DER 固定 12 字节前缀 + 32 字节公钥
    const ED25519_SPKI_PREFIX: &[u8] = &[0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00];
    if der.len() != ED25519_SPKI_PREFIX.len() + 32 || !der.starts_with(ED25519_SPKI_PREFIX) {
        return Err("内置更新公钥不是合法的 Ed25519 SPKI 格式".to_string());
    }
    let key_bytes: [u8; 32] = der[ED25519_SPKI_PREFIX.len()..]
        .try_into()
        .map_err(|_| "内置更新公钥长度非法".to_string())?;
    let verifying_key = VerifyingKey::from_bytes(&key_bytes)
        .map_err(|e| format!("内置更新公钥解析失败: {e}"))?;
    let sig_bytes = BASE64_STD
        .decode(signature_b64.trim())
        .map_err(|_| "签名不是合法 base64".to_string())?;
    let sig_arr: [u8; 64] = sig_bytes
        .try_into()
        .map_err(|v: Vec<u8>| format!("签名长度非法（Ed25519 应为 64 字节，实际 {}）", v.len()))?;
    let sig = Signature::from_bytes(&sig_arr);
    verifying_key
        .verify_strict(payload.as_bytes(), &sig)
        .map_err(|_| "更新声明签名不匹配，已拒绝更新".to_string())
}

fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff: u8 = 0;
    for (&x, &y) in a.iter().zip(b.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

#[cfg(test)]
mod tests {
    use super::*;
    use ed25519_dalek::{Signer, SigningKey};

    fn make_url(scheme: &str, authority: &str, path: &str) -> String {
        format!("{scheme}://{authority}{path}")
    }

    /// 当前包版本的下一个补丁号：供「待安装更新」类用例当作目标版本。
    ///
    /// <p>写死版本号会随发版自爆：发到那个版本时 `current_version` 与目标版相等，
    /// `is_update_allowed` 判「已是最新」，`restore_pending` 按设计丢弃记录。</p>
    fn next_patch_release() -> String {
        let current = parse_semver(env!("CARGO_PKG_VERSION"))
            .expect("CARGO_PKG_VERSION 必须能解析为三段版本号");
        format!("{}.{}.{}", current.major, current.minor, current.patch + 1)
    }

    fn temp_updates_dir(tag: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("lx-updater-{}-{tag}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(dir.join("updates")).unwrap();
        dir
    }

    #[test]
    fn validate_download_url_enforces_https_default_port_and_host_whitelist() {
        for host in ALLOWED_DOWNLOAD_HOSTS {
            let valid = make_url("https", host, "/yesnonononononi/LingXi/releases/download/v0.0.35/LX.Setup.0.0.35.exe");
            assert!(validate_download_url(&valid).is_ok(), "host {host} should be allowed");
        }

        assert!(validate_download_url(&make_url("http", "github.com", "/a/b")).is_err());
        assert!(validate_download_url(&make_url("https", "github.com:8443", "/a/b")).is_err());
        assert!(validate_download_url(&make_url("https", "user:pass@github.com", "/a/b")).is_err());
        assert!(validate_download_url(&make_url("https", "untrusted.local", "/LX.Setup.exe")).is_err());
        assert!(validate_download_url(&make_url("https", "github.com.untrusted.local", "/LX.Setup.exe")).is_err());
        assert!(validate_download_url("not-a-url").is_err());
    }

    #[test]
    fn semver_parsing_ordering_and_downgrade_gate() {
        let v1 = parse_semver("v0.0.34").unwrap();
        let v2 = parse_semver("0.0.35").unwrap();
        let v2_rc = parse_semver("0.0.35-rc.1").unwrap();
        assert_eq!(compare_semver(&v1, &v2), std::cmp::Ordering::Less);
        assert_eq!(compare_semver(&v2_rc, &v2), std::cmp::Ordering::Less);
        assert_eq!(compare_semver(&v1, &v2_rc), std::cmp::Ordering::Less);
        assert!(parse_semver("0.0").is_none());
        assert!(parse_semver("0.0.34.1").is_none());

        assert!(matches!(
            is_update_allowed("0.0.34", "0.0.35", None),
            VersionGate::Allowed { mandatory: false }
        ));
        assert!(matches!(
            is_update_allowed("0.0.34", "0.0.35", Some("0.0.35")),
            VersionGate::Allowed { mandatory: true }
        ));
        assert!(matches!(
            is_update_allowed("0.0.34", "0.0.34", None),
            VersionGate::Rejected { is_same: true, .. }
        ));
        assert!(matches!(
            is_update_allowed("0.0.35", "0.0.34", None),
            VersionGate::Rejected { is_same: false, .. }
        ));
    }

    #[test]
    fn parse_update_claim_supports_markdown_and_html_blocks() {
        let md = "更新说明\n```lx-update\nforceupdate=true\nminSupportedVersion=0.0.30\nsignature=abc==\n```\n";
        let claim = parse_update_claim(md);
        assert_eq!(claim.get("forceupdate").map(String::as_str), Some("true"));
        assert_eq!(
            claim.get("minSupportedVersion").map(String::as_str),
            Some("0.0.30")
        );
        assert_eq!(claim.get("signature").map(String::as_str), Some("abc=="));

        let html = r#"<pre><code class="language-lx-update">forceupdate=false
minSupportedVersion=0.0.31
signature=xyz&amp;123</code></pre>"#;
        let claim_html = parse_update_claim(html);
        assert_eq!(
            claim_html.get("minSupportedVersion").map(String::as_str),
            Some("0.0.31")
        );
        assert_eq!(
            claim_html.get("signature").map(String::as_str),
            Some("xyz&123")
        );

        assert!(parse_update_claim("普通发布说明，无声明块").is_empty());
    }

    #[test]
    fn signature_payload_contract_and_claim_verification() {
        let payload = build_signature_payload("0.0.35", "SHA512B64==", true, Some("0.0.30"));
        assert_eq!(
            payload,
            "version=0.0.35\nsha512=SHA512B64==\nforceupdate=true\nminSupportedVersion=0.0.30"
        );

        // 未签名正文默认必须 fail-closed 拒绝
        let unsigned = "```lx-update\nforceupdate=true\nminSupportedVersion=0.0.35\n```";
        assert!(verify_claim("0.0.35", "SHA512B64==", unsigned).is_err());

        // 非法签名必须 fail-closed 拒绝
        let forged_sig = BASE64_STD.encode([0u8; 64]);
        let forged = format!("```lx-update\nforceupdate=true\nsignature={forged_sig}\n```");
        assert!(verify_claim("0.0.35", "SHA512B64==", &forged).is_err());

        // Ed25519 验签对篡改敏感
        let signing_key = SigningKey::from_bytes(&[42u8; 32]);
        let verifying_key = signing_key.verifying_key();
        let sig = signing_key.sign(payload.as_bytes());
        assert!(verifying_key.verify_strict(payload.as_bytes(), &sig).is_ok());
        assert!(verifying_key.verify_strict(b"tampered", &sig).is_err());
    }

    #[test]
    fn parse_latest_yml_and_helpers() {
        let yml = "\
version: 0.0.35
files:
  - url: LX.Setup.0.0.35.exe
    sha512: dGVzdHNoYTUxMg==
    size: 112560000
path: LX.Setup.0.0.35.exe
sha512: dGVzdHNoYTUxMg==
releaseDate: '2026-12-19T00:00:00.000Z'
";
        let info = parse_latest_yml(yml).unwrap();
        assert_eq!(info.version, "0.0.35");
        assert_eq!(info.file_name, "LX.Setup.0.0.35.exe");
        assert_eq!(info.sha512, "dGVzdHNoYTUxMg==");

        assert!(parse_latest_yml("version: 0.0.35\npath: a.exe\n").is_err());
        assert!(parse_latest_yml("version: 0.0.35\nsha512: abc\n").is_err());

        assert!(constant_time_eq(b"abc", b"abc"));
        assert!(!constant_time_eq(b"abc", b"abd"));
        assert!(!constant_time_eq(b"abc", b"ab"));

        assert_eq!(sanitize_file_name("../../evil setup?.exe"), "evil_setup_.exe");
    }

    #[test]
    fn downloaded_pending_survives_restart_until_installed() {
        let target = next_patch_release();
        let file_name = format!("LX.Setup.{target}.exe");
        let sha512 = format!("sha512-of-{target}");
        let dir = temp_updates_dir("persist");
        let installer = dir.join("updates").join(&file_name);
        fs::write(&installer, b"installer").unwrap();

        let manager = UpdaterManager::new(dir.clone());
        {
            let mut inner = manager.inner.lock().unwrap();
            inner.pending = Some(PendingUpdate {
                version: target.clone(),
                release_notes: "说明".to_string(),
                forceupdate: false,
                mandatory: false,
                installable: true,
                reject_reason: None,
                download_url: make_url("https", "github.com", &format!("/{file_name}")),
                expected_sha512: sha512.clone(),
                file_name: file_name.clone(),
                downloaded_file: Some(installer.clone()),
            });
            inner.phase = "downloaded".to_string();
        }
        manager.persist_pending();
        assert!(manager.pending_state_path().is_file());

        // 重启应用：接回同一份已下载更新，用户选过「稍后」也能接着装上
        let restarted = UpdaterManager::new(dir.clone());
        restarted.restore_pending();
        let state = restarted.get_state();
        assert_eq!(state.phase, "downloaded");
        assert_eq!(
            state.pending.as_ref().map(|p| p.version.as_str()),
            Some(target.as_str())
        );
        assert!(restarted.has_downloaded_pending());
        assert_eq!(
            restarted.reusable_downloaded_file(&target, &sha512),
            Some(installer.clone())
        );
        assert!(
            restarted
                .reusable_downloaded_file(&target, "sha512-of-another-build")
                .is_none(),
            "安装包 sha512 变了不得复用旧包"
        );

        // 安装包不在：记录作废，绝不指向不存在的文件
        fs::remove_file(&installer).unwrap();
        let stale = UpdaterManager::new(dir.clone());
        stale.restore_pending();
        assert_eq!(stale.get_state().phase, "idle");
        assert!(!stale.pending_state_path().is_file());
        let _ = fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn downloading_phase_rejects_reentrant_download_and_check_overwrite() {
        let target = next_patch_release();
        let file_name = format!("LX.Setup.{target}.exe");
        let sha512 = format!("sha512-of-{target}");
        let dir = temp_updates_dir("singleflight");
        let manager = Arc::new(UpdaterManager::new(dir.clone()));

        {
            let mut inner = manager.inner.lock().unwrap();
            inner.enabled = true;
            inner.phase = "downloading".to_string();
            inner.progress = UpdateProgress {
                percent: 42,
                bytes_per_second: 3_600_000,
                transferred: 42_000_000,
                total: 100_000_000,
            };
            inner.pending = Some(PendingUpdate {
                version: target.clone(),
                release_notes: "说明".to_string(),
                forceupdate: false,
                mandatory: false,
                installable: true,
                reject_reason: None,
                download_url: make_url("https", "github.com", &format!("/{file_name}")),
                expected_sha512: sha512.clone(),
                file_name: file_name.clone(),
                downloaded_file: None,
            });
        }

        // 下载中再次调用 download() 必须幂等复用，不重置进度、不起并发下载
        let dl_res = manager.download().await;
        assert!(dl_res.ok);
        let state = manager.get_state();
        assert_eq!(state.phase, "downloading");
        assert_eq!(state.progress.percent, 42);
        assert_eq!(state.progress.transferred, 42_000_000);

        // 下载中触发 check() 与 handle_candidate() 不得覆盖阶段与进度
        let check_res = manager.check(true).await;
        assert!(check_res.ok);
        manager
            .handle_candidate(ReleaseCandidate {
                version: target.clone(),
                release_notes: "说明".to_string(),
                sha512: sha512.clone(),
                file_name: file_name.clone(),
                download_url: make_url("https", "github.com", &format!("/{file_name}")),
            })
            .await;
        let state_after = manager.get_state();
        assert_eq!(state_after.phase, "downloading");
        assert_eq!(state_after.progress.percent, 42);

        // 已下载完成且安装包仍在时，重复调用 download() 不得退回 downloading
        let installer = dir.join("updates").join(&file_name);
        fs::write(&installer, b"installer").unwrap();
        {
            let mut inner = manager.inner.lock().unwrap();
            inner.phase = "downloaded".to_string();
            inner.progress.percent = 100;
            inner.pending.as_mut().unwrap().downloaded_file = Some(installer);
        }
        let dl_done = manager.download().await;
        assert!(dl_done.ok);
        assert_eq!(manager.get_state().phase, "downloaded");
        assert_eq!(manager.get_state().progress.percent, 100);

        let _ = fs::remove_dir_all(&dir);
    }
}
