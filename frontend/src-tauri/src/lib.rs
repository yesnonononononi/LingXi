//! LingXi Tauri v2 桌面壳入口。
//!
//! 安全模型说明：Tauri capabilities 仅约束内置 core/plugin 权限，不拦截自定义 `#[tauri::command]`；
//! 派生窗口与通知窗口具备 IPC 访问资格，所有自定义命令必须以 `ensure_*` 守卫裁定调用窗口身份。

mod backend;
mod browser_mcp;
mod browser_settings;
mod design_mcp;
mod desktop_behavior;
#[cfg(windows)]
mod embedded_jvm;
mod file_preview;
mod identity;
mod mcp_server;
mod media;
mod notification;
mod path_safety;
mod plugin_host_fs;
mod plugin_mcp;
mod plugin_shortcuts;
mod plugin_windows;
mod plugins_manager;
mod project_page;
mod protocols;
mod tray;
mod updater;
mod user_data;
mod webview2_cdp;

use std::fs;
use std::path::PathBuf;
use std::sync::{Arc, OnceLock};

use serde::Serialize;
use tauri::{AppHandle, Emitter, Manager, RunEvent, State, Theme, Webview, WebviewWindow};
use tauri_plugin_dialog::DialogExt;
use tauri_plugin_opener::OpenerExt;

use crate::backend::{BackendManager, BootReport};
use crate::browser_mcp::BrowserMcpManager;
use crate::browser_settings::{BrowserDataInfo, BrowserSettings, BrowserSettingsStore};
use crate::design_mcp::{DesignMcpBridge, DesignMcpRespondPayload};
use crate::desktop_behavior::{DesktopBehavior, DesktopBehaviorStore};
use crate::file_preview::{
    DesignDocumentWriteRequest, DesignWriteResult, FilePreviewIpcRequest, FilePreviewManager,
    FilePreviewPayload, MaterializedAttachment, MentionFileReadRequest, NativeFileResult,
    RevealFileRequest, SessionAttachmentOpenRequest, SessionAttachmentOpenResult,
    WorkspaceAttachmentReadResult, WorkspaceDirListing, WorkspaceDirRequest,
    WorkspaceImageReadResult, WorkspaceSearchRequest, WorkspaceSearchResult,
};
use crate::identity::{
    HostIdentity, RemoteAuthRenewal, RemoteBackendEntry, RemoteBootstrapRequest, RemoteIdentity,
};
use crate::mcp_server::{LoopbackMcpStatus, McpToolDefinition};
use crate::media::{
    BackgroundClearResult, BackgroundLoadResult, BackgroundPickResult, ImageActionResult,
};
use crate::notification::{NotificationManager, NotifyRequest};
use crate::plugin_host_fs::{
    DeleteDataFileRequest, DeleteDataFileResult, ImportFileRequest, ImportFileResult,
    ListDataFilesResult, ListGrantsResult, PickDirectoryRequest, PickDirectoryResult,
    PluginHostFs, PluginOnlyRequest, ReadDirRequest, ReadDirResult, ReadSubdirTextBatchRequest,
    ReadSubdirTextBatchResult, ReadTextRequest, ReadTextResult,
};
use crate::plugin_mcp::{PluginMcpGateway, PluginMcpRespondPayload, PluginMcpSyncResult};
use crate::plugin_shortcuts::{PluginShortcutsManager, SyncShortcutsResult, SystemShortcutEntry};
use crate::plugin_windows::{
    AnimateToOptions, AnimateToTarget, ContextMenuItemInput, PluginWindowSimpleResult,
    PluginWindowsManager, RegisterPluginManifest, WindowBounds,
};
use crate::plugins_manager::{
    PluginInspectResponse, PluginInstallResponse, PluginPickZipResponse, PluginReadAssetRequest,
    PluginReadAssetResponse, PluginReadEntryResponse, PluginSimpleResponse, PluginsListResponse,
    PluginsManager,
};
use crate::project_page::{
    ProjectPageCommandRequest, ProjectPageIpcResult, ProjectPageLayoutRequest,
    ProjectPageManager, ProjectPageMenuLabels,
};
use crate::protocols::ProtocolContext;
use crate::tray::TrayManager;
use crate::updater::{UpdateActionResult, UpdateLookupResult, UpdaterManager};

struct AppState {
    user_data_dir: PathBuf,
    backend: Arc<BackendManager>,
    remote_identity: Arc<RemoteIdentity>,
    host_identity: Arc<HostIdentity>,
    file_preview: Arc<FilePreviewManager>,
    notifications: Arc<NotificationManager>,
    host_fs: Arc<PluginHostFs>,
    plugins: Arc<PluginsManager>,
    shortcuts: Arc<PluginShortcutsManager>,
    plugin_windows: Arc<PluginWindowsManager>,
    tray: Arc<TrayManager>,
    plugin_mcp: Arc<PluginMcpGateway>,
    design_mcp: Arc<DesignMcpBridge>,
    browser_settings: Arc<BrowserSettingsStore>,
    desktop_behavior: Arc<DesktopBehaviorStore>,
    project_page: Arc<ProjectPageManager>,
    browser_mcp: Arc<OnceLock<Arc<BrowserMcpManager>>>,
    updater: Arc<UpdaterManager>,
}

impl AppState {
    /// 应用退出、重启与更新安装前的唯一收尾入口，保证所有宿主能力按固定顺序幂等回收。
    fn shutdown(&self, app: &AppHandle) {
        self.updater.stop();
        if let Some(m) = self.browser_mcp.get() {
            let _ = m.stop();
        }
        self.project_page.close_all(app);
        self.plugin_mcp.stop_all();
        self.design_mcp.close();
        self.plugin_windows.close_everything(app);
        self.shortcuts.unregister_all(app);
        self.desktop_behavior.stop();
        self.backend.stop();
    }
}

#[derive(Serialize)]
struct OpenDirResult {
    ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

// ── 窗口调用权限边界守卫（隔离主窗口 / 通知窗口 / 插件悬浮窗口） ──

fn is_main_label(label: &str) -> bool {
    label == "main"
}

fn is_notification_label(label: &str) -> bool {
    label.starts_with("notification-")
}

fn is_plugin_window_label(label: &str) -> bool {
    label.starts_with("plugin-win-")
}

fn ensure_main(webview: &Webview) -> Result<(), String> {
    if is_main_label(webview.label()) {
        Ok(())
    } else {
        Err(format!("权限拒绝：窗口 '{}' 无权调用主窗口命令", webview.label()))
    }
}


fn ensure_notification_window(window: &WebviewWindow) -> Result<(), String> {
    if is_notification_label(window.label()) {
        Ok(())
    } else {
        Err(format!("权限拒绝：窗口 '{}' 无权调用通知窗口命令", window.label()))
    }
}

fn ensure_plugin_window(window: &WebviewWindow) -> Result<(), String> {
    if is_plugin_window_label(window.label()) {
        Ok(())
    } else {
        Err(format!("权限拒绝：窗口 '{}' 无权调用插件悬浮窗命令", window.label()))
    }
}

#[cfg(windows)]
fn apply_webview2_color_scheme(webview: &Webview, mode: &str) {
    use webview2_com::Microsoft::Web::WebView2::Win32::{
        ICoreWebView2_13, COREWEBVIEW2_PREFERRED_COLOR_SCHEME_AUTO,
        COREWEBVIEW2_PREFERRED_COLOR_SCHEME_DARK, COREWEBVIEW2_PREFERRED_COLOR_SCHEME_LIGHT,
    };
    use windows::core::Interface;

    let scheme = match mode {
        "dark" => COREWEBVIEW2_PREFERRED_COLOR_SCHEME_DARK,
        "light" => COREWEBVIEW2_PREFERRED_COLOR_SCHEME_LIGHT,
        _ => COREWEBVIEW2_PREFERRED_COLOR_SCHEME_AUTO,
    };
    let _ = webview.with_webview(move |platform_wv| {
        let outcome = unsafe { platform_wv.controller().CoreWebView2() }
            .and_then(|core| core.cast::<ICoreWebView2_13>())
            .and_then(|wv13| unsafe { wv13.Profile() })
            .and_then(|profile| unsafe { profile.SetPreferredColorScheme(scheme) });
        if let Err(err) = outcome {
            eprintln!("[theme] 同步 WebView2 配色方案失败：{err}");
        }
    });
}

#[cfg(not(windows))]
fn apply_webview2_color_scheme(_webview: &Webview, _mode: &str) {}

/// 禁用主窗口 WebView2 内置刷新快捷键（Ctrl+R / Ctrl+Shift+R / F5），
/// 保留 DevTools（F12 / Ctrl+Shift+I）与编辑快捷键；页面重载统一走菜单栏「视图 → 重载页面」。
#[cfg(windows)]
fn disable_webview2_reload_accelerators(webview: &Webview) {
    use webview2_com::Microsoft::Web::WebView2::Win32::{
        COREWEBVIEW2_KEY_EVENT_KIND_KEY_DOWN, COREWEBVIEW2_KEY_EVENT_KIND_SYSTEM_KEY_DOWN,
    };
    use webview2_com::AcceleratorKeyPressedEventHandler;

    const VK_CONTROL: i32 = 0x11;
    const VK_MENU: i32 = 0x12;
    const VK_R: u32 = 0x52;
    const VK_F5: u32 = 0x74;

    #[link(name = "user32")]
    extern "system" {
        fn GetKeyState(n_virt_key: i32) -> i16;
    }

    let _ = webview.with_webview(|platform_wv| {
        let controller = platform_wv.controller();
        let handler = AcceleratorKeyPressedEventHandler::create(Box::new(|_sender, args| {
            let Some(args) = args else {
                return Ok(());
            };
            let mut kind = Default::default();
            let mut vk = 0u32;
            unsafe {
                args.KeyEventKind(&mut kind)?;
                args.VirtualKey(&mut vk)?;
            }
            if kind == COREWEBVIEW2_KEY_EVENT_KIND_KEY_DOWN
                || kind == COREWEBVIEW2_KEY_EVENT_KIND_SYSTEM_KEY_DOWN
            {
                let ctrl_down = unsafe { GetKeyState(VK_CONTROL) } < 0;
                let alt_down = unsafe { GetKeyState(VK_MENU) } < 0;
                let is_reload = (vk == VK_F5 && !alt_down)
                    || (vk == VK_R && ctrl_down && !alt_down);
                if is_reload {
                    unsafe {
                        args.SetHandled(true)?;
                    }
                }
            }
            Ok(())
        }));
        let mut token = 0i64;
        if let Err(err) = unsafe { controller.add_AcceleratorKeyPressed(&handler, &mut token) } {
            eprintln!("[shortcut] 注册 WebView2 刷新快捷键拦截失败：{err}");
        }
    });
}

#[cfg(not(windows))]
fn disable_webview2_reload_accelerators(_webview: &Webview) {}

/// 判断主窗口新窗口请求是否属于允许交给系统默认程序打开的外部协议。
#[cfg(any(windows, test))]
fn is_allowed_main_external_url(raw: &str) -> bool {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return false;
    }
    let lower = trimmed.to_ascii_lowercase();
    lower.starts_with("http://")
        || lower.starts_with("https://")
        || lower.starts_with("mailto:")
        || lower.starts_with("tel:")
}

/// 为主窗口注册独立的 `NewWindowRequested` 处理器，拦截 `target="_blank"` 与 `window.open`
/// 并交给系统默认浏览器打开，替代会污染内置浏览器子视图的 opener 全局 click 劫持脚本。
#[cfg(windows)]
fn attach_main_webview_external_link_handler(webview: &Webview, app: AppHandle) {
    use webview2_com::{take_pwstr, NewWindowRequestedEventHandler};
    use windows::core::PWSTR;

    let _ = webview.with_webview(move |platform_wv| {
        let core = match unsafe { platform_wv.controller().CoreWebView2() } {
            Ok(core) => core,
            Err(err) => {
                eprintln!("[opener] 获取主窗口 CoreWebView2 失败：{err}");
                return;
            }
        };
        let handler = NewWindowRequestedEventHandler::create(Box::new(move |_sender, args| {
            let Some(args) = args else {
                return Ok(());
            };
            let _ = unsafe { args.SetHandled(true) };
            let mut raw = PWSTR::null();
            if unsafe { args.Uri(&mut raw) }.is_ok() {
                let uri = take_pwstr(raw);
                if is_allowed_main_external_url(&uri) {
                    let app_for_open = app.clone();
                    tauri::async_runtime::spawn_blocking(move || {
                        let _ = app_for_open.opener().open_url(&uri, None::<&str>);
                    });
                }
            }
            Ok(())
        }));
        let mut token = 0i64;
        if let Err(err) = unsafe { core.add_NewWindowRequested(&handler, &mut token) } {
            eprintln!("[opener] 注册主窗口外链拦截失败：{err}");
        }
    });
}

#[cfg(not(windows))]
fn attach_main_webview_external_link_handler(_webview: &Webview, _app: AppHandle) {}

#[tauri::command]
async fn window_set_titlebar_theme(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    mode: String,
) -> Result<bool, String> {
    ensure_main(&webview)?;
    let project_page = Arc::clone(&state.project_page);
    tauri::async_runtime::spawn_blocking(move || {
        let window = webview.window();
        let target = match mode.as_str() {
            "dark" => Some(Theme::Dark),
            "light" => Some(Theme::Light),
            _ => None,
        };
        window.set_theme(target).map_err(|e| e.to_string())?;
        apply_webview2_color_scheme(&webview, &mode);
        let current = window.theme().map_err(|e| e.to_string())?;
        let is_dark = match mode.as_str() {
            "dark" => true,
            "light" => false,
            _ => matches!(current, Theme::Dark),
        };
        project_page.set_theme(&app, &mode, is_dark);
        Ok::<bool, String>(is_dark)
    })
    .await
    .map_err(|e| format!("切换窗口主题任务异常：{e}"))?
}

#[tauri::command]
fn window_set_title(webview: Webview, title: String) -> Result<bool, String> {
    ensure_main(&webview)?;
    let trimmed = title.trim();
    if trimmed.is_empty() {
        return Ok(false);
    }
    webview.window().set_title(trimmed).map_err(|e| e.to_string())?;
    Ok(true)
}

#[tauri::command]
fn app_quit(webview: Webview, app: AppHandle, state: State<'_, AppState>) -> Result<bool, String> {
    ensure_main(&webview)?;
    state.shutdown(&app);
    app.exit(0);
    Ok(true)
}

#[tauri::command]
fn app_relaunch(webview: Webview, app: AppHandle, state: State<'_, AppState>) -> Result<bool, String> {
    ensure_main(&webview)?;
    state.shutdown(&app);
    app.restart();
}

#[tauri::command]
fn app_reload(webview: Webview) -> Result<bool, String> {
    ensure_main(&webview)?;
    webview
        .eval("window.location.reload()")
        .map_err(|e| e.to_string())?;
    Ok(true)
}

// ── 后端启动状态（首屏门控只问失败归因，就绪判据是 /startup/ready 探针） ──

#[tauri::command]
fn backend_boot_report(webview: Webview, state: State<'_, AppState>) -> Result<BootReport, String> {
    ensure_main(&webview)?;
    Ok(state.backend.report())
}

#[tauri::command]
fn backend_retry(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
) -> Result<bool, String> {
    ensure_main(&webview)?;
    if !state.backend.begin_retry() {
        return Ok(false);
    }
    let backend = Arc::clone(&state.backend);
    let resources_dir = app.path().resource_dir().ok();
    let data_dir = state.user_data_dir.clone();
    tauri::async_runtime::spawn(async move {
        backend.start_if_needed(resources_dir, data_dir).await;
    });
    Ok(true)
}

#[tauri::command]
fn backend_open_log_dir(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
) -> Result<OpenDirResult, String> {
    ensure_main(&webview)?;
    let log_dir = state.user_data_dir.join("logs");
    if let Err(err) = fs::create_dir_all(&log_dir) {
        return Ok(OpenDirResult {
            ok: false,
            error: Some(err.to_string()),
        });
    }
    Ok(match app
        .opener()
        .open_path(log_dir.to_string_lossy().as_ref(), None::<&str>)
    {
        Ok(()) => OpenDirResult {
            ok: true,
            error: None,
        },
        Err(err) => OpenDirResult {
            ok: false,
            error: Some(err.to_string()),
        },
    })
}

#[tauri::command]
async fn remote_auth_token(
    webview: Webview,
    state: State<'_, AppState>,
    base_url: String,
) -> Result<Option<String>, String> {
    ensure_main(&webview)?;
    Ok(state.remote_identity.auth_token(&base_url).await)
}

#[tauri::command]
async fn remote_auth_renew(
    webview: Webview,
    state: State<'_, AppState>,
    base_url: String,
) -> Result<RemoteAuthRenewal, String> {
    ensure_main(&webview)?;
    Ok(state.remote_identity.renew_token(&base_url).await)
}

#[tauri::command]
fn remote_backends(
    webview: Webview,
    state: State<'_, AppState>,
) -> Result<Vec<RemoteBackendEntry>, String> {
    ensure_main(&webview)?;
    Ok(state.remote_identity.list())
}

#[tauri::command]
async fn remote_bootstrap(
    webview: Webview,
    state: State<'_, AppState>,
    request: RemoteBootstrapRequest,
) -> Result<RemoteBackendEntry, String> {
    ensure_main(&webview)?;
    state
        .remote_identity
        .bootstrap(request)
        .await
        .map_err(|e| e.message)
}

#[tauri::command]
fn remote_backends_remove(
    webview: Webview,
    state: State<'_, AppState>,
    instance_id: String,
) -> Result<usize, String> {
    ensure_main(&webview)?;
    state
        .remote_identity
        .remove(&instance_id)
        .map_err(|e| e.message)
}

#[tauri::command]
async fn host_identity_is_local_backend(
    webview: Webview,
    state: State<'_, AppState>,
    base_url: String,
) -> Result<bool, String> {
    ensure_main(&webview)?;
    Ok(state.host_identity.is_local_backend(&base_url).await)
}

#[tauri::command]
async fn dialog_select_directory(webview: Webview, app: AppHandle) -> Result<Option<String>, String> {
    ensure_main(&webview)?;
    let picked =
        tauri::async_runtime::spawn_blocking(move || app.dialog().file().blocking_pick_folder())
            .await
            .map_err(|e| e.to_string())?;
    Ok(picked.map(|p| p.to_string()))
}

#[tauri::command]
async fn dialog_select_file(webview: Webview, app: AppHandle) -> Result<Option<String>, String> {
    ensure_main(&webview)?;
    let picked =
        tauri::async_runtime::spawn_blocking(move || app.dialog().file().blocking_pick_file())
            .await
            .map_err(|e| e.to_string())?;
    Ok(picked.map(|p| p.to_string()))
}

#[tauri::command]
fn memory_open_dir(webview: Webview, app: AppHandle) -> Result<OpenDirResult, String> {
    ensure_main(&webview)?;
    let memory_dir = user_data::home_dir().join(".lingxi").join("memory");
    if let Err(err) = fs::create_dir_all(&memory_dir) {
        return Ok(OpenDirResult {
            ok: false,
            error: Some(err.to_string()),
        });
    }
    Ok(match app
        .opener()
        .open_path(memory_dir.to_string_lossy().as_ref(), None::<&str>)
    {
        Ok(()) => OpenDirResult {
            ok: true,
            error: None,
        },
        Err(err) => OpenDirResult {
            ok: false,
            error: Some(err.to_string()),
        },
    })
}

// ── 文件预览与工作区目录树 ──

#[tauri::command]
async fn file_preview_read(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    request: FilePreviewIpcRequest,
) -> Result<NativeFileResult<FilePreviewPayload>, String> {
    ensure_main(&webview)?;
    Ok(state.file_preview.read_preview(&app, request).await)
}

#[tauri::command]
async fn file_preview_unwatch(
    webview: Webview,
    state: State<'_, AppState>,
    watch_id: String,
) -> Result<NativeFileResult<()>, String> {
    ensure_main(&webview)?;
    let file_preview = Arc::clone(&state.file_preview);
    tauri::async_runtime::spawn_blocking(move || file_preview.unwatch(&watch_id))
        .await
        .map_err(|e| format!("取消文件监听任务异常：{e}"))
}

#[tauri::command]
async fn file_preview_open(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    request: FilePreviewIpcRequest,
) -> Result<NativeFileResult<()>, String> {
    ensure_main(&webview)?;
    Ok(state.file_preview.open_file(&app, request).await)
}

#[tauri::command]
async fn file_preview_reveal(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    request: RevealFileRequest,
) -> Result<NativeFileResult<()>, String> {
    ensure_main(&webview)?;
    Ok(state.file_preview.reveal_file(&app, request).await)
}

#[tauri::command]
async fn file_preview_list_dir(
    webview: Webview,
    state: State<'_, AppState>,
    request: WorkspaceDirRequest,
) -> Result<NativeFileResult<WorkspaceDirListing>, String> {
    ensure_main(&webview)?;
    Ok(state.file_preview.list_dir(request).await)
}

#[tauri::command]
async fn file_preview_search(
    webview: Webview,
    state: State<'_, AppState>,
    request: WorkspaceSearchRequest,
) -> Result<NativeFileResult<WorkspaceSearchResult>, String> {
    ensure_main(&webview)?;
    Ok(state.file_preview.search_files(request).await)
}

#[tauri::command]
async fn file_preview_read_attachment(
    webview: Webview,
    state: State<'_, AppState>,
    request: MentionFileReadRequest,
) -> Result<NativeFileResult<WorkspaceAttachmentReadResult>, String> {
    ensure_main(&webview)?;
    Ok(state.file_preview.read_workspace_attachment(request).await)
}

#[tauri::command]
async fn file_preview_read_image(
    webview: Webview,
    state: State<'_, AppState>,
    request: MentionFileReadRequest,
) -> Result<NativeFileResult<WorkspaceImageReadResult>, String> {
    ensure_main(&webview)?;
    Ok(state.file_preview.read_workspace_image(request).await)
}

#[tauri::command]
async fn file_preview_open_session_attachment(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    request: SessionAttachmentOpenRequest,
) -> Result<NativeFileResult<SessionAttachmentOpenResult>, String> {
    ensure_main(&webview)?;
    Ok(state
        .file_preview
        .open_session_attachment(&app, request)
        .await)
}

#[tauri::command]
async fn file_preview_materialize_session_attachment(
    webview: Webview,
    state: State<'_, AppState>,
    request: SessionAttachmentOpenRequest,
) -> Result<NativeFileResult<MaterializedAttachment>, String> {
    ensure_main(&webview)?;
    Ok(state
        .file_preview
        .materialize_session_attachment(request)
        .await)
}

#[tauri::command]
async fn design_doc_write(
    webview: Webview,
    state: State<'_, AppState>,
    request: DesignDocumentWriteRequest,
) -> Result<NativeFileResult<DesignWriteResult>, String> {
    ensure_main(&webview)?;
    Ok(state.file_preview.write_design_document(request).await)
}

// ── 背景图 / 剪贴板 / 图片动作 / 右键编辑 ──

#[tauri::command]
async fn background_pick(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
) -> Result<BackgroundPickResult, String> {
    ensure_main(&webview)?;
    Ok(media::pick_background(app, state.user_data_dir.clone()).await)
}

#[tauri::command]
fn background_load(
    webview: Webview,
    state: State<'_, AppState>,
    file_name: String,
) -> Result<BackgroundLoadResult, String> {
    ensure_main(&webview)?;
    Ok(media::load_background(&state.user_data_dir, &file_name))
}

#[tauri::command]
fn background_clear(
    webview: Webview,
    state: State<'_, AppState>,
) -> Result<BackgroundClearResult, String> {
    ensure_main(&webview)?;
    Ok(media::clear_background(&state.user_data_dir))
}

#[tauri::command]
fn image_copy(
    webview: Webview,
    app: AppHandle,
    bytes: Vec<u8>,
) -> Result<ImageActionResult, String> {
    ensure_main(&webview)?;
    Ok(media::copy_image(&app, bytes))
}

#[tauri::command]
async fn image_save(
    webview: Webview,
    app: AppHandle,
    bytes: Vec<u8>,
    suggested_name: Option<String>,
) -> Result<ImageActionResult, String> {
    ensure_main(&webview)?;
    Ok(media::save_image(app, bytes, suggested_name).await)
}

const PROFILE_MAGIC: &[u8] = b"LXPROFILE2";
const PROFILE_HEADER_MIN_LEN: usize = 10 + 4 + 16 + 12;
const PROFILE_MAX_BYTES: usize = 64 * 1024 * 1024;

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ProfileSaveResult {
    ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    canceled: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    path: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

fn sanitize_profile_file_name(raw: Option<&str>) -> String {
    let base = raw
        .unwrap_or("")
        .split(['/', '\\'])
        .last()
        .unwrap_or("")
        .chars()
        .map(|c| {
            if matches!(c, '<' | '>' | ':' | '"' | '/' | '\\' | '|' | '?' | '*') || (c as u32) < 32
            {
                '_'
            } else {
                c
            }
        })
        .collect::<String>();
    let cleaned = base.trim().to_string();
    if cleaned.is_empty() {
        return "lingxi-profile.lxprofile".to_string();
    }
    if cleaned.to_ascii_lowercase().ends_with(".lxprofile") {
        cleaned
    } else {
        format!("{cleaned}.lxprofile")
    }
}

#[tauri::command]
async fn profile_save(
    webview: Webview,
    app: AppHandle,
    bytes: Vec<u8>,
    suggested_name: Option<String>,
) -> Result<ProfileSaveResult, String> {
    ensure_main(&webview)?;
    if bytes.len() <= PROFILE_HEADER_MIN_LEN
        || bytes.len() > PROFILE_MAX_BYTES
        || !bytes.starts_with(PROFILE_MAGIC)
    {
        return Ok(ProfileSaveResult {
            ok: false,
            canceled: None,
            path: None,
            error: Some("配置包内容无效，无法保存".to_string()),
        });
    }
    let safe_name = sanitize_profile_file_name(suggested_name.as_deref());
    let picked = tauri::async_runtime::spawn_blocking(move || {
        app.dialog()
            .file()
            .set_file_name(&safe_name)
            .add_filter("LingXi 配置包", &["lxprofile"])
            .blocking_save_file()
    })
    .await
    .map_err(|e| e.to_string())?;

    let Some(target) = picked else {
        return Ok(ProfileSaveResult {
            ok: false,
            canceled: Some(true),
            path: None,
            error: None,
        });
    };

    let Ok(path) = target.into_path() else {
        return Ok(ProfileSaveResult {
            ok: false,
            canceled: None,
            path: None,
            error: Some("保存路径无效".to_string()),
        });
    };

    Ok(match fs::write(&path, &bytes) {
        Ok(()) => ProfileSaveResult {
            ok: true,
            canceled: None,
            path: Some(path.to_string_lossy().to_string()),
            error: None,
        },
        Err(e) => ProfileSaveResult {
            ok: false,
            canceled: None,
            path: None,
            error: Some(format!("保存配置包失败: {e}")),
        },
    })
}

#[tauri::command]
fn edit_command(webview: Webview, command: String) -> Result<bool, String> {
    ensure_main(&webview)?;
    Ok(media::exec_edit_command(&webview, &command))
}

// ── 自绘无焦点通知窗口 ──

#[tauri::command]
async fn notify_show(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    options: NotifyRequest,
) -> Result<bool, String> {
    ensure_main(&webview)?;
    let notifications = Arc::clone(&state.notifications);
    tauri::async_runtime::spawn_blocking(move || notifications.show(&app, options))
        .await
        .map_err(|e| format!("通知窗口任务异常：{e}"))
}

#[tauri::command]
fn notification_set_hover(
    app: AppHandle,
    window: WebviewWindow,
    state: State<'_, AppState>,
    hovered: bool,
) -> Result<bool, String> {
    ensure_notification_window(&window)?;
    Ok(state.notifications.set_hover(&app, window.label(), hovered))
}

#[tauri::command]
async fn notification_activate(
    app: AppHandle,
    window: WebviewWindow,
    state: State<'_, AppState>,
) -> Result<bool, String> {
    ensure_notification_window(&window)?;
    let notifications = Arc::clone(&state.notifications);
    let label = window.label().to_string();
    tauri::async_runtime::spawn_blocking(move || notifications.activate(&app, &label))
        .await
        .map_err(|e| format!("激活通知窗口任务异常：{e}"))
}

#[tauri::command]
async fn notification_dismiss(
    app: AppHandle,
    window: WebviewWindow,
    state: State<'_, AppState>,
) -> Result<bool, String> {
    ensure_notification_window(&window)?;
    let notifications = Arc::clone(&state.notifications);
    let label = window.label().to_string();
    tauri::async_runtime::spawn_blocking(move || notifications.dismiss(&app, &label))
        .await
        .map_err(|e| format!("关闭通知窗口任务异常：{e}"))
}

// ── 插件受控本地文件系统（host-fs） ──

#[tauri::command]
async fn host_fs_pick_directory(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    request: PickDirectoryRequest,
) -> Result<PickDirectoryResult, String> {
    ensure_main(&webview)?;
    Ok(state.host_fs.pick_directory(app, request).await)
}

#[tauri::command]
fn host_fs_list_grants(
    webview: Webview,
    state: State<'_, AppState>,
    request: PluginOnlyRequest,
) -> Result<ListGrantsResult, String> {
    ensure_main(&webview)?;
    Ok(state.host_fs.list_grants(&request.plugin_id))
}

#[tauri::command]
fn host_fs_read_dir(
    webview: Webview,
    state: State<'_, AppState>,
    request: ReadDirRequest,
) -> Result<ReadDirResult, String> {
    ensure_main(&webview)?;
    Ok(state.host_fs.read_dir(request))
}

#[tauri::command]
fn host_fs_read_text(
    webview: Webview,
    state: State<'_, AppState>,
    request: ReadTextRequest,
) -> Result<ReadTextResult, String> {
    ensure_main(&webview)?;
    Ok(state.host_fs.read_text(request))
}

#[tauri::command]
fn host_fs_read_subdir_text_batch(
    webview: Webview,
    state: State<'_, AppState>,
    request: ReadSubdirTextBatchRequest,
) -> Result<ReadSubdirTextBatchResult, String> {
    ensure_main(&webview)?;
    Ok(state.host_fs.read_subdir_text_batch(request))
}

#[tauri::command]
fn host_fs_import_file(
    webview: Webview,
    state: State<'_, AppState>,
    request: ImportFileRequest,
) -> Result<ImportFileResult, String> {
    ensure_main(&webview)?;
    Ok(state.host_fs.import_file(request))
}

#[tauri::command]
fn host_fs_list_data_files(
    webview: Webview,
    state: State<'_, AppState>,
    request: PluginOnlyRequest,
) -> Result<ListDataFilesResult, String> {
    ensure_main(&webview)?;
    Ok(state.host_fs.list_data_files(&request.plugin_id))
}

#[tauri::command]
fn host_fs_delete_data_file(
    webview: Webview,
    state: State<'_, AppState>,
    request: DeleteDataFileRequest,
) -> Result<DeleteDataFileResult, String> {
    ensure_main(&webview)?;
    Ok(state.host_fs.delete_data_file(request))
}

// ── 前端插件管理器与系统级快捷键 ──

#[tauri::command]
fn plugins_list(webview: Webview, state: State<'_, AppState>) -> Result<PluginsListResponse, String> {
    ensure_main(&webview)?;
    Ok(state.plugins.list())
}

#[tauri::command]
fn plugins_inspect(
    webview: Webview,
    state: State<'_, AppState>,
    plugin_id: String,
) -> Result<PluginInspectResponse, String> {
    ensure_main(&webview)?;
    Ok(state.plugins.inspect(&plugin_id))
}

#[tauri::command]
fn plugins_read_entry(
    webview: Webview,
    state: State<'_, AppState>,
    plugin_id: String,
) -> Result<PluginReadEntryResponse, String> {
    ensure_main(&webview)?;
    Ok(state.plugins.read_entry(&plugin_id))
}

#[tauri::command]
fn plugins_read_asset(
    webview: Webview,
    state: State<'_, AppState>,
    request: PluginReadAssetRequest,
) -> Result<PluginReadAssetResponse, String> {
    ensure_main(&webview)?;
    Ok(state.plugins.read_asset(request))
}

#[tauri::command]
async fn plugins_install_from_dir(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
) -> Result<PluginInstallResponse, String> {
    ensure_main(&webview)?;
    Ok(state.plugins.install_from_dir(app).await)
}

#[tauri::command]
async fn plugins_pick_zip(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
) -> Result<PluginPickZipResponse, String> {
    ensure_main(&webview)?;
    Ok(state.plugins.pick_zip(app).await)
}

#[tauri::command]
async fn plugins_install_from_zip(
    webview: Webview,
    state: State<'_, AppState>,
    permissions: Vec<String>,
) -> Result<PluginInstallResponse, String> {
    ensure_main(&webview)?;
    let plugins = Arc::clone(&state.plugins);
    tauri::async_runtime::spawn_blocking(move || plugins.install_from_zip(permissions))
        .await
        .map_err(|e| format!("插件安装任务异常：{e}"))
}

#[tauri::command]
async fn plugins_refresh(
    webview: Webview,
    state: State<'_, AppState>,
    plugin_id: String,
) -> Result<PluginInstallResponse, String> {
    ensure_main(&webview)?;
    let plugins = Arc::clone(&state.plugins);
    tauri::async_runtime::spawn_blocking(move || plugins.refresh(&plugin_id))
        .await
        .map_err(|e| format!("插件刷新任务异常：{e}"))
}

#[tauri::command]
async fn plugins_uninstall(
    webview: Webview,
    state: State<'_, AppState>,
    plugin_id: String,
) -> Result<PluginSimpleResponse, String> {
    ensure_main(&webview)?;
    let plugins = Arc::clone(&state.plugins);
    tauri::async_runtime::spawn_blocking(move || plugins.uninstall(&plugin_id))
        .await
        .map_err(|e| format!("插件卸载任务异常：{e}"))
}

#[tauri::command]
fn plugins_open_dir(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
) -> Result<PluginSimpleResponse, String> {
    ensure_main(&webview)?;
    Ok(state.plugins.open_dir(&app))
}

#[tauri::command]
fn plugin_shortcuts_sync(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    entries: Vec<SystemShortcutEntry>,
) -> Result<SyncShortcutsResult, String> {
    ensure_main(&webview)?;
    Ok(state.shortcuts.sync_system(&app, entries))
}

// ── 插件悬浮窗口（主窗口管理命令） ──

#[tauri::command]
async fn plugin_windows_register_plugin(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    manifest: RegisterPluginManifest,
) -> Result<PluginWindowSimpleResult, String> {
    ensure_main(&webview)?;
    let plugin_windows = Arc::clone(&state.plugin_windows);
    let tray = Arc::clone(&state.tray);
    tauri::async_runtime::spawn_blocking(move || {
        let plugin_id = manifest.id.clone();
        let (res, tray_items) = plugin_windows.register_plugin(&app, manifest);
        tray.set_plugin_items(&app, &plugin_id, tray_items);
        res
    })
    .await
    .map_err(|e| format!("注册插件窗口任务异常：{e}"))
}

#[tauri::command]
async fn plugin_windows_unregister_plugin(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    plugin_id: String,
) -> Result<PluginWindowSimpleResult, String> {
    ensure_main(&webview)?;
    let plugin_windows = Arc::clone(&state.plugin_windows);
    let tray = Arc::clone(&state.tray);
    tauri::async_runtime::spawn_blocking(move || {
        let res = plugin_windows.unregister_plugin(&app, &plugin_id);
        tray.remove_plugin_items(&app, &plugin_id);
        res
    })
    .await
    .map_err(|e| format!("注销插件窗口任务异常：{e}"))
}

#[tauri::command]
async fn plugin_windows_open(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    plugin_id: String,
    win_id: String,
) -> Result<PluginWindowSimpleResult, String> {
    ensure_main(&webview)?;
    let plugin_windows = Arc::clone(&state.plugin_windows);
    let tray = Arc::clone(&state.tray);
    tauri::async_runtime::spawn_blocking(move || {
        let res = plugin_windows.open(&app, &plugin_id, &win_id);
        tray.refresh(&app);
        res
    })
    .await
    .map_err(|e| format!("打开插件窗口任务异常：{e}"))
}

#[tauri::command]
async fn plugin_windows_close(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    plugin_id: String,
    win_id: String,
) -> Result<PluginWindowSimpleResult, String> {
    ensure_main(&webview)?;
    let plugin_windows = Arc::clone(&state.plugin_windows);
    let tray = Arc::clone(&state.tray);
    tauri::async_runtime::spawn_blocking(move || {
        let res = plugin_windows.close(&app, &plugin_id, &win_id);
        tray.refresh(&app);
        res
    })
    .await
    .map_err(|e| format!("关闭插件窗口任务异常：{e}"))
}

#[tauri::command]
async fn plugin_windows_close_all(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    plugin_id: String,
) -> Result<PluginWindowSimpleResult, String> {
    ensure_main(&webview)?;
    let plugin_windows = Arc::clone(&state.plugin_windows);
    let tray = Arc::clone(&state.tray);
    tauri::async_runtime::spawn_blocking(move || {
        let res = plugin_windows.close_all(&app, &plugin_id);
        tray.refresh(&app);
        res
    })
    .await
    .map_err(|e| format!("关闭全部插件窗口任务异常：{e}"))
}

#[tauri::command]
fn plugin_windows_show(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    plugin_id: String,
    win_id: String,
) -> Result<PluginWindowSimpleResult, String> {
    ensure_main(&webview)?;
    let res = state.plugin_windows.show(&app, &plugin_id, &win_id);
    state.tray.refresh(&app);
    Ok(res)
}

#[tauri::command]
fn plugin_windows_hide(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    plugin_id: String,
    win_id: String,
) -> Result<PluginWindowSimpleResult, String> {
    ensure_main(&webview)?;
    let res = state.plugin_windows.hide(&app, &plugin_id, &win_id);
    state.tray.refresh(&app);
    Ok(res)
}

#[tauri::command]
async fn plugin_windows_toggle(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    plugin_id: String,
    win_id: String,
) -> Result<PluginWindowSimpleResult, String> {
    ensure_main(&webview)?;
    let plugin_windows = Arc::clone(&state.plugin_windows);
    let tray = Arc::clone(&state.tray);
    tauri::async_runtime::spawn_blocking(move || {
        let res = plugin_windows.toggle(&app, &plugin_id, &win_id);
        tray.refresh(&app);
        res
    })
    .await
    .map_err(|e| format!("切换插件窗口任务异常：{e}"))
}

#[tauri::command]
fn plugin_windows_list(
    webview: Webview,
    state: State<'_, AppState>,
    plugin_id: String,
) -> Result<PluginWindowSimpleResult, String> {
    ensure_main(&webview)?;
    Ok(state.plugin_windows.list(&plugin_id))
}

#[tauri::command]
fn plugin_windows_send_command(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    plugin_id: String,
    win_id: String,
    command: String,
    payload: Option<serde_json::Value>,
) -> Result<PluginWindowSimpleResult, String> {
    ensure_main(&webview)?;
    Ok(state
        .plugin_windows
        .send_command(&app, &plugin_id, &win_id, &command, payload))
}

#[tauri::command]
fn plugin_windows_prefers_reduced_motion(
    webview: Webview,
    state: State<'_, AppState>,
) -> Result<bool, String> {
    ensure_main(&webview)?;
    Ok(state.plugin_windows.prefers_reduced_motion())
}

// ── 插件悬浮窗口（窗口页内原语，仅限 plugin-win-* 调用） ──

#[tauri::command]
fn plugin_window_show(
    app: AppHandle,
    window: WebviewWindow,
    state: State<'_, AppState>,
) -> Result<bool, String> {
    ensure_plugin_window(&window)?;
    let ok = state
        .plugin_windows
        .self_set_visible(&app, window.label(), true);
    state.tray.refresh(&app);
    Ok(ok)
}

#[tauri::command]
fn plugin_window_hide(
    app: AppHandle,
    window: WebviewWindow,
    state: State<'_, AppState>,
) -> Result<bool, String> {
    ensure_plugin_window(&window)?;
    let ok = state
        .plugin_windows
        .self_set_visible(&app, window.label(), false);
    state.tray.refresh(&app);
    Ok(ok)
}

#[tauri::command]
fn plugin_window_toggle(
    app: AppHandle,
    window: WebviewWindow,
    state: State<'_, AppState>,
) -> Result<bool, String> {
    ensure_plugin_window(&window)?;
    let ok = state.plugin_windows.self_toggle(&app, window.label());
    state.tray.refresh(&app);
    Ok(ok)
}

#[tauri::command]
fn plugin_window_is_visible(
    window: WebviewWindow,
    state: State<'_, AppState>,
) -> Result<bool, String> {
    ensure_plugin_window(&window)?;
    Ok(state.plugin_windows.self_is_visible(window.label()))
}

#[tauri::command]
fn plugin_window_set_click_through(
    window: WebviewWindow,
    state: State<'_, AppState>,
    ignore: bool,
) -> Result<bool, String> {
    ensure_plugin_window(&window)?;
    Ok(state.plugin_windows.self_set_click_through(&window, ignore))
}

#[tauri::command]
fn plugin_window_set_position(
    app: AppHandle,
    window: WebviewWindow,
    state: State<'_, AppState>,
    x: f64,
    y: f64,
) -> Result<WindowBounds, String> {
    ensure_plugin_window(&window)?;
    Ok(state.plugin_windows.self_set_position(&app, &window, x, y))
}

#[tauri::command]
fn plugin_window_get_bounds(
    window: WebviewWindow,
    state: State<'_, AppState>,
) -> Result<WindowBounds, String> {
    ensure_plugin_window(&window)?;
    Ok(state.plugin_windows.self_get_bounds(&window))
}

#[tauri::command]
fn plugin_window_begin_drag(
    window: WebviewWindow,
    state: State<'_, AppState>,
) -> Result<bool, String> {
    ensure_plugin_window(&window)?;
    Ok(state.plugin_windows.self_begin_drag(&window))
}

#[tauri::command]
fn plugin_window_end_drag(
    app: AppHandle,
    window: WebviewWindow,
    state: State<'_, AppState>,
) -> Result<WindowBounds, String> {
    ensure_plugin_window(&window)?;
    Ok(state.plugin_windows.self_end_drag(&app, &window))
}

#[tauri::command]
async fn plugin_window_animate_to(
    app: AppHandle,
    window: WebviewWindow,
    state: State<'_, AppState>,
    target: AnimateToTarget,
    options: Option<AnimateToOptions>,
) -> Result<WindowBounds, String> {
    ensure_plugin_window(&window)?;
    Ok(state
        .plugin_windows
        .self_animate_to(app, window, target, options)
        .await)
}

#[tauri::command]
fn plugin_window_cursor_subscribe(
    app: AppHandle,
    window: WebviewWindow,
    state: State<'_, AppState>,
    interval_ms: Option<u64>,
) -> Result<bool, String> {
    ensure_plugin_window(&window)?;
    Ok(state
        .plugin_windows
        .self_cursor_subscribe(&app, window.label(), interval_ms))
}

#[tauri::command]
fn plugin_window_cursor_unsubscribe(
    window: WebviewWindow,
    state: State<'_, AppState>,
) -> Result<bool, String> {
    ensure_plugin_window(&window)?;
    Ok(state.plugin_windows.self_cursor_unsubscribe(window.label()))
}

#[tauri::command]
fn plugin_window_open_context_menu(
    app: AppHandle,
    window: WebviewWindow,
    state: State<'_, AppState>,
    items: Vec<ContextMenuItemInput>,
) -> Result<bool, String> {
    ensure_plugin_window(&window)?;
    Ok(state
        .plugin_windows
        .self_open_context_menu(&app, &window, items))
}

#[tauri::command]
fn plugin_window_prefers_reduced_motion(
    window: WebviewWindow,
    state: State<'_, AppState>,
) -> Result<bool, String> {
    ensure_plugin_window(&window)?;
    Ok(state.plugin_windows.prefers_reduced_motion())
}

// ── 插件 MCP 网关与 Design 画布 MCP 桥 ──

#[tauri::command]
async fn plugin_mcp_sync(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    plugin_id: String,
    tools: Vec<McpToolDefinition>,
) -> Result<PluginMcpSyncResult, String> {
    ensure_main(&webview)?;
    Ok(state.plugin_mcp.sync(app, plugin_id, tools).await)
}

#[tauri::command]
fn plugin_mcp_respond(
    webview: Webview,
    state: State<'_, AppState>,
    payload: PluginMcpRespondPayload,
) -> Result<(), String> {
    ensure_main(&webview)?;
    state.plugin_mcp.respond(payload);
    Ok(())
}

#[tauri::command]
fn design_mcp_respond(
    webview: Webview,
    state: State<'_, AppState>,
    payload: DesignMcpRespondPayload,
) -> Result<(), String> {
    ensure_main(&webview)?;
    state.design_mcp.respond(payload);
    Ok(())
}

// ── 内置多标签网页视图（project-page） ──

#[tauri::command]
async fn project_page_command(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    request: ProjectPageCommandRequest,
) -> Result<ProjectPageIpcResult<serde_json::Value>, String> {
    ensure_main(&webview)?;
    Ok(state.project_page.handle_command(&app, request).await)
}

#[tauri::command]
async fn project_page_layout(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    request: ProjectPageLayoutRequest,
) -> Result<ProjectPageIpcResult<serde_json::Value>, String> {
    ensure_main(&webview)?;
    Ok(state.project_page.update_layout(&app, request))
}

#[tauri::command]
fn project_page_set_labels(
    webview: Webview,
    state: State<'_, AppState>,
    labels: ProjectPageMenuLabels,
) -> Result<ProjectPageIpcResult<serde_json::Value>, String> {
    ensure_main(&webview)?;
    Ok(state.project_page.set_labels(labels))
}

#[tauri::command]
fn project_page_update_agent_hud(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    request: project_page::ProjectPageAgentHudRequest,
) -> Result<ProjectPageIpcResult<serde_json::Value>, String> {
    ensure_main(&webview)?;
    Ok(state.project_page.update_agent_hud(&app, request))
}

#[tauri::command]
fn project_page_set_ua_sanitization(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    enabled: bool,
) -> Result<bool, String> {
    ensure_main(&webview)?;
    state.project_page.set_ua_sanitization(&app, enabled);
    Ok(true)
}

#[tauri::command]
fn browser_settings_sync(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
    settings: BrowserSettings,
) -> Result<ProjectPageIpcResult<BrowserSettings>, String> {
    ensure_main(&webview)?;
    let applied = state.browser_settings.replace(settings);
    state.project_page.apply_browser_settings(&app, &applied);
    Ok(ProjectPageIpcResult::ok(applied))
}

#[tauri::command]
fn desktop_behavior_sync(
    webview: Webview,
    state: State<'_, AppState>,
    behavior: DesktopBehavior,
) -> Result<DesktopBehavior, String> {
    ensure_main(&webview)?;
    Ok(state.desktop_behavior.replace(behavior))
}

#[tauri::command]
async fn browser_data_get_info(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
) -> Result<ProjectPageIpcResult<BrowserDataInfo>, String> {
    ensure_main(&webview)?;
    let data_dir = browser_settings::resolve_webview_data_dir(&app, &state.user_data_dir);
    let dir_for_size = data_dir.clone();
    let data_size_bytes = tauri::async_runtime::spawn_blocking(move || {
        browser_settings::compute_dir_size(&dir_for_size)
    })
    .await
    .unwrap_or(0);
    Ok(ProjectPageIpcResult::ok(BrowserDataInfo {
        data_dir: data_dir.to_string_lossy().to_string(),
        data_size_bytes,
    }))
}

#[tauri::command]
async fn browser_data_clear(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
) -> Result<ProjectPageIpcResult<serde_json::Value>, String> {
    ensure_main(&webview)?;
    if let Err(err) = state.project_page.clear_browser_data(&app).await {
        return Ok(ProjectPageIpcResult::err(err));
    }
    let data_dir = browser_settings::resolve_webview_data_dir(&app, &state.user_data_dir);
    let dir_for_size = data_dir.clone();
    let data_size_bytes = tauri::async_runtime::spawn_blocking(move || {
        browser_settings::compute_dir_size(&dir_for_size)
    })
    .await
    .unwrap_or(0);
    Ok(ProjectPageIpcResult::ok(serde_json::json!({
        "dataDir": data_dir.to_string_lossy().to_string(),
        "dataSizeBytes": data_size_bytes,
    })))
}

#[tauri::command]
fn browser_data_open_dir(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
) -> Result<ProjectPageIpcResult<bool>, String> {
    ensure_main(&webview)?;
    let data_dir = browser_settings::resolve_webview_data_dir(&app, &state.user_data_dir);
    if !data_dir.exists() {
        let _ = fs::create_dir_all(&data_dir);
    }
    match app.opener().open_path(data_dir.to_string_lossy().as_ref(), None::<&str>) {
        Ok(()) => Ok(ProjectPageIpcResult::ok(true)),
        Err(err) => Ok(ProjectPageIpcResult::err(format!("打开浏览器数据目录失败：{err}"))),
    }
}

// ── 内置浏览器 MCP 服务 ──

#[tauri::command]
fn browser_mcp_get_status(
    webview: Webview,
    state: State<'_, AppState>,
) -> Result<ProjectPageIpcResult<LoopbackMcpStatus>, String> {
    ensure_main(&webview)?;
    Ok(match state.browser_mcp.get() {
        Some(mgr) => ProjectPageIpcResult::ok(mgr.get_status()),
        None => ProjectPageIpcResult::ok(LoopbackMcpStatus {
            running: false,
            port: 0,
            url: String::new(),
            token: String::new(),
        }),
    })
}

#[tauri::command]
async fn browser_mcp_start(
    webview: Webview,
    state: State<'_, AppState>,
) -> Result<ProjectPageIpcResult<LoopbackMcpStatus>, String> {
    ensure_main(&webview)?;
    let Some(mgr) = state.browser_mcp.get().cloned() else {
        return Ok(ProjectPageIpcResult::err("内置浏览器 MCP 服务尚未初始化"));
    };
    match mgr.start().await {
        Ok(status) => Ok(ProjectPageIpcResult::ok(status)),
        Err(err) => Ok(ProjectPageIpcResult::err(err)),
    }
}

#[tauri::command]
fn browser_mcp_stop(
    webview: Webview,
    state: State<'_, AppState>,
) -> Result<ProjectPageIpcResult<LoopbackMcpStatus>, String> {
    ensure_main(&webview)?;
    Ok(match state.browser_mcp.get() {
        Some(mgr) => ProjectPageIpcResult::ok(mgr.stop()),
        None => ProjectPageIpcResult::ok(LoopbackMcpStatus {
            running: false,
            port: 0,
            url: String::new(),
            token: String::new(),
        }),
    })
}

#[tauri::command]
fn updater_get_state(
    webview: Webview,
    state: State<'_, AppState>,
) -> Result<UpdateLookupResult, String> {
    ensure_main(&webview)?;
    Ok(state.updater.get_state())
}

#[tauri::command]
async fn updater_check(
    webview: Webview,
    state: State<'_, AppState>,
) -> Result<UpdateActionResult, String> {
    ensure_main(&webview)?;
    Ok(state.updater.check(true).await)
}

#[tauri::command]
async fn updater_download(
    webview: Webview,
    state: State<'_, AppState>,
) -> Result<UpdateActionResult, String> {
    ensure_main(&webview)?;
    Ok(state.updater.download().await)
}

#[tauri::command]
fn updater_install(
    webview: Webview,
    state: State<'_, AppState>,
) -> Result<UpdateActionResult, String> {
    ensure_main(&webview)?;
    Ok(state.updater.install())
}

#[tauri::command]
fn updater_open_log(
    webview: Webview,
    app: AppHandle,
    state: State<'_, AppState>,
) -> Result<bool, String> {
    ensure_main(&webview)?;
    Ok(state.updater.open_log(&app))
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let user_data_dir = user_data::resolve_user_data_dir();
    let bootstrap_code_path = user_data::resolve_local_bootstrap_code_path();
    let default_origin = backend::default_backend_origin();

    let backend_manager = Arc::new(BackendManager::new());
    let remote_identity = Arc::new(RemoteIdentity::new(
        user_data_dir.join("remote-identity"),
        bootstrap_code_path,
    ));
    let host_identity = Arc::new(HostIdentity::new());
    let file_preview = Arc::new(FilePreviewManager::new(
        Arc::clone(&host_identity),
        Arc::clone(&remote_identity),
    ));
    let notifications = Arc::new(NotificationManager::new());
    let host_fs = Arc::new(PluginHostFs::new(user_data_dir.clone()));

    let exe_dir = std::env::current_exe()
        .ok()
        .and_then(|p| p.parent().map(PathBuf::from));
    let builtin_source_root = protocols::resolve_builtin_plugins_source_root(exe_dir.as_deref());
    let builtin_plugins_root = plugins_manager::prepare_builtin_plugins_root(
        &user_data_dir,
        builtin_source_root.as_deref(),
    );
    let plugins = Arc::new(PluginsManager::new(
        user_data_dir.clone(),
        builtin_plugins_root.clone(),
    ));
    let shortcuts = Arc::new(PluginShortcutsManager::new());
    let plugin_windows = Arc::new(PluginWindowsManager::new(user_data_dir.clone()));
    let tray = Arc::new(TrayManager::new(Arc::clone(&plugin_windows)));
    let plugin_mcp = Arc::new(PluginMcpGateway::new());
    let design_mcp = Arc::new(DesignMcpBridge::new());
    let browser_settings = Arc::new(BrowserSettingsStore::new());
    let desktop_behavior = Arc::new(DesktopBehaviorStore::new());
    let project_page = Arc::new(ProjectPageManager::new(Arc::clone(&browser_settings)));
    let browser_mcp: Arc<OnceLock<Arc<BrowserMcpManager>>> = Arc::new(OnceLock::new());
    let updater = Arc::new(UpdaterManager::new(user_data_dir.clone()));

    let protocol_ctx = Arc::new(ProtocolContext {
        user_data_dir: user_data_dir.clone(),
        builtin_plugins_root,
        host_fs: Arc::clone(&host_fs),
    });
    let plugin_ctx = Arc::clone(&protocol_ctx);
    let media_ctx = Arc::clone(&protocol_ctx);
    let bookmarks_project_page = Arc::clone(&project_page);

    let state = AppState {
        user_data_dir: user_data_dir.clone(),
        backend: Arc::clone(&backend_manager),
        remote_identity,
        host_identity,
        file_preview,
        notifications,
        host_fs,
        plugins,
        shortcuts,
        plugin_windows,
        tray,
        plugin_mcp,
        design_mcp,
        browser_settings,
        desktop_behavior,
        project_page,
        browser_mcp,
        updater,
    };

    let app = tauri::Builder::default()
        .register_uri_scheme_protocol("lx-plugin", move |_ctx, request| {
            protocols::handle_lx_plugin(&plugin_ctx, &request)
        })
        .register_uri_scheme_protocol("lx-bookmarks", move |_ctx, request| {
            bookmarks_project_page.handle_bookmarks_protocol(&request)
        })
        .register_asynchronous_uri_scheme_protocol("lx-media", move |_ctx, request, responder| {
            let ctx = Arc::clone(&media_ctx);
            tauri::async_runtime::spawn_blocking(move || {
                let response = protocols::handle_lx_media(&ctx, &request);
                responder.respond(response);
            });
        })
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| {
            if let Some(win) = app.get_window("main") {
                if win.is_minimized().unwrap_or(false) {
                    let _ = win.unminimize();
                }
                let _ = win.show();
                let _ = win.set_focus();
            }
        }))
        .plugin(tauri_plugin_dialog::init())
        // 禁用 opener 全局 click 劫持脚本，避免注入到内置浏览器子视图（proj-page-*）抢占
        // target="_blank" 点击并阻断 on_new_window；主窗口外链由独立 NewWindowRequested 处理器接管。
        .plugin(
            tauri_plugin_opener::Builder::new()
                .open_js_links_on_click(false)
                .build(),
        )
        .plugin(tauri_plugin_clipboard_manager::init())
        .plugin(tauri_plugin_global_shortcut::Builder::new().build())
        .manage(state)
        .on_menu_event(|app, event| {
            let state = app.state::<AppState>();
            let id = event.id().as_ref();
            state.plugin_windows.handle_context_menu_event(app, id);
            state.project_page.handle_context_menu_event(app, id);
        })
        .on_window_event(|window, event| {
            if window.label() == "main" {
                match event {
                    tauri::WindowEvent::CloseRequested { api, .. } => {
                        let app_state = window.app_handle().state::<AppState>();
                        if app_state.desktop_behavior.hide_on_close() {
                            api.prevent_close();
                            let _ = window.hide();
                        } else {
                            // 关闭即退出：与托盘「彻底退出」同一条收尾路径，后端进程一并回收。
                            app_state.shutdown(window.app_handle());
                            window.app_handle().exit(0);
                        }
                    }
                    tauri::WindowEvent::DragDrop(tauri::DragDropEvent::Drop { paths, position }) => {
                        let str_paths: Vec<String> = paths
                            .iter()
                            .map(|p| p.to_string_lossy().to_string())
                            .collect();
                        let _ = window.app_handle().emit_to(
                            "main",
                            "file-drop",
                            serde_json::json!({
                                "paths": str_paths,
                                "position": { "x": position.x, "y": position.y },
                            }),
                        );
                    }
                    _ => {}
                }
            }
        })
        .setup(move |app| {
            if let Some(main_wv) = app.get_webview("main") {
                disable_webview2_reload_accelerators(&main_wv);
                attach_main_webview_external_link_handler(&main_wv, app.handle().clone());
                let script = format!(
                    "window.__LINGXI_DEFAULT_ORIGIN__ = {};",
                    serde_json::to_string(&default_origin).unwrap_or_else(|_| "\"\"".to_string())
                );
                let _ = main_wv.eval(&script);
            }

            let app_state = app.state::<AppState>();

            // 后端冷启动与本进程其余能力互不依赖：先把它放出去，不等托盘与浏览器 MCP 就位。
            let resources_dir = app.path().resource_dir().ok();
            let backend_handle = Arc::clone(&app_state.backend);
            let data_dir = app_state.user_data_dir.clone();
            tauri::async_runtime::spawn(async move {
                backend_handle.start_if_needed(resources_dir, data_dir).await;
            });

            let bm = Arc::new(BrowserMcpManager::new(
                app.handle().clone(),
                Arc::clone(&app_state.project_page),
                Arc::clone(&app_state.design_mcp),
            ));
            let _ = app_state.browser_mcp.set(bm);

            if let Err(err) = app_state.tray.setup(app.handle(), |handle| {
                handle.state::<AppState>().shutdown(handle);
                handle.exit(0);
            }) {
                let msg = format!("系统托盘初始化失败：{err}");
                path_safety::host_log(&app_state.user_data_dir, "ERROR", "tray", &msg);
                let _ = app.handle().emit_to("main", "host:warning", serde_json::json!({ "scope": "tray", "message": msg }));
            }

            app_state.updater.start(app.handle().clone(), |handle| {
                handle.state::<AppState>().shutdown(handle);
            });

            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            window_set_titlebar_theme,
            window_set_title,
            app_quit,
            app_relaunch,
            app_reload,
            backend_boot_report,
            backend_retry,
            backend_open_log_dir,
            remote_auth_token,
            remote_auth_renew,
            remote_backends,
            remote_bootstrap,
            remote_backends_remove,
            host_identity_is_local_backend,
            dialog_select_directory,
            dialog_select_file,
            memory_open_dir,
            file_preview_read,
            file_preview_unwatch,
            file_preview_open,
            file_preview_reveal,
            file_preview_list_dir,
            file_preview_search,
            file_preview_read_attachment,
            file_preview_read_image,
            file_preview_open_session_attachment,
            file_preview_materialize_session_attachment,
            design_doc_write,
            background_pick,
            background_load,
            background_clear,
            image_copy,
            image_save,
            profile_save,
            edit_command,
            notify_show,
            notification_set_hover,
            notification_activate,
            notification_dismiss,
            host_fs_pick_directory,
            host_fs_list_grants,
            host_fs_read_dir,
            host_fs_read_text,
            host_fs_read_subdir_text_batch,
            host_fs_import_file,
            host_fs_list_data_files,
            host_fs_delete_data_file,
            plugins_list,
            plugins_inspect,
            plugins_read_entry,
            plugins_read_asset,
            plugins_install_from_dir,
            plugins_pick_zip,
            plugins_install_from_zip,
            plugins_refresh,
            plugins_uninstall,
            plugins_open_dir,
            plugin_shortcuts_sync,
            plugin_windows_register_plugin,
            plugin_windows_unregister_plugin,
            plugin_windows_open,
            plugin_windows_close,
            plugin_windows_close_all,
            plugin_windows_show,
            plugin_windows_hide,
            plugin_windows_toggle,
            plugin_windows_list,
            plugin_windows_send_command,
            plugin_windows_prefers_reduced_motion,
            plugin_window_show,
            plugin_window_hide,
            plugin_window_toggle,
            plugin_window_is_visible,
            plugin_window_set_click_through,
            plugin_window_set_position,
            plugin_window_get_bounds,
            plugin_window_begin_drag,
            plugin_window_end_drag,
            plugin_window_animate_to,
            plugin_window_cursor_subscribe,
            plugin_window_cursor_unsubscribe,
            plugin_window_open_context_menu,
            plugin_window_prefers_reduced_motion,
            plugin_mcp_sync,
            plugin_mcp_respond,
            design_mcp_respond,
            project_page_command,
            project_page_layout,
            project_page_set_labels,
            project_page_update_agent_hud,
            project_page_set_ua_sanitization,
            browser_settings_sync,
            desktop_behavior_sync,
            browser_data_get_info,
            browser_data_clear,
            browser_data_open_dir,
            browser_mcp_get_status,
            browser_mcp_start,
            browser_mcp_stop,
            updater_get_state,
            updater_check,
            updater_download,
            updater_install,
            updater_open_log,
        ])
        .build(tauri::generate_context!())
        .expect("构建 LingXi Tauri 应用失败");

    app.run(move |app_handle, event| {
        if let RunEvent::Exit = event {
            app_handle.state::<AppState>().shutdown(app_handle);
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn window_label_guards_isolate_main_notification_and_plugin_windows() {
        assert!(is_main_label("main"));
        assert!(!is_main_label(""));
        assert!(!is_main_label("main-2"));
        assert!(!is_main_label("plugin-win-demo-widget"));
        assert!(!is_main_label("notification-1"));
        assert!(!is_main_label("project-page-0"));

        assert!(is_notification_label("notification-1"));
        assert!(is_notification_label("notification-abc"));
        assert!(!is_notification_label("main"));
        assert!(!is_notification_label("plugin-win-1"));

        assert!(is_plugin_window_label("plugin-win-demo-widget"));
        assert!(is_plugin_window_label("plugin-win-0"));
        assert!(!is_plugin_window_label("main"));
        assert!(!is_plugin_window_label("notification-1"));
        assert!(!is_plugin_window_label("project-page-1"));
    }

    #[test]
    fn main_external_url_scheme_guard_only_allows_safe_external_schemes() {
        assert!(is_allowed_main_external_url("http://example.com"));
        assert!(is_allowed_main_external_url("https://example.com/path?a=1"));
        assert!(is_allowed_main_external_url("HTTPS://EXAMPLE.COM"));
        assert!(is_allowed_main_external_url("mailto:test@example.com"));
        assert!(is_allowed_main_external_url("tel:+8613800138000"));
        assert!(!is_allowed_main_external_url(""));
        assert!(!is_allowed_main_external_url("about:blank"));
        assert!(!is_allowed_main_external_url("javascript:alert(1)"));
        assert!(!is_allowed_main_external_url("file:///C:/Windows/win.ini"));
        assert!(!is_allowed_main_external_url("tauri://localhost"));
    }

    #[test]
    fn sanitize_profile_file_name_guards_path_and_extension() {
        assert_eq!(sanitize_profile_file_name(None), "lingxi-profile.lxprofile");
        assert_eq!(sanitize_profile_file_name(Some("   ")), "lingxi-profile.lxprofile");
        assert_eq!(
            sanitize_profile_file_name(Some("dir/sub\\my:profile*.lxprofile")),
            "my_profile_.lxprofile"
        );
        assert_eq!(
            sanitize_profile_file_name(Some("backup-2026")),
            "backup-2026.lxprofile"
        );
        assert_eq!(
            sanitize_profile_file_name(Some("backup.LXPROFILE")),
            "backup.LXPROFILE"
        );
    }
}
