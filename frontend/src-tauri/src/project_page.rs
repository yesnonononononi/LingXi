//! 内置多标签网页视图宿主。
//!
//! 基于 Tauri v2 `Window::add_child` 在主窗口内挂载子 WebView2，按前端 `layout` 矩形精确对齐，
//! 空白标签惰性创建子 WebView2，隐藏态移出视口避免拦截主窗口鼠标命中；
//! 同时为内置 `browser-mcp` 自动化提供标签调度、CDP 日志采集、人工接管挂起与页面截图分析能力。

use std::collections::VecDeque;
use std::sync::atomic::AtomicU64;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use tauri::menu::{Menu, MenuItem, PredefinedMenuItem};
use tauri::webview::{NewWindowResponse, PageLoadEvent, WebviewBuilder};
use tauri::{AppHandle, Emitter, LogicalPosition, LogicalSize, Manager, Url, WebviewUrl};
use tokio::sync::Notify;
use uuid::Uuid;

use tauri_plugin_opener::OpenerExt;

use crate::browser_settings::{BrowserSettings, BrowserSettingsStore};
use crate::webview2_cdp::{
    self, CdpScreenshotOptions, ConsoleLogEntry, DialogLogEntry, DialogPolicy, NetworkLogEntry,
};

const SCRIPT_AGENT_HUD: &str = include_str!("../page-scripts/agent-hud.js");
const BOOKMARKS_OVERLAY_LABEL: &str = "project-page-bookmarks";

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ProjectPageTabDto {
    pub id: String,
    pub url: String,
    pub title: String,
    pub favicon: String,
    pub load_state: String,
    pub is_loading: bool,
    pub error_code: i32,
    pub error_description: String,
    pub can_go_back: bool,
    pub can_go_forward: bool,
    pub agent_glow_active: bool,
    pub agent_busy: bool,
    pub agent_paused: bool,
    pub agent_waiting_user: bool,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ProjectPageStateDto {
    pub generation: u64,
    pub revision: u64,
    pub active_tab_id: String,
    pub tabs: Vec<ProjectPageTabDto>,
}

#[derive(Debug, Clone)]
pub struct TabMeta {
    pub id: String,
    pub label: String,
    pub url: String,
    pub title: String,
    pub load_state: String,
    pub is_loading: bool,
    #[allow(dead_code)]
    pub error_code: i32,
    pub error_description: String,
    pub console_logs: Arc<Mutex<VecDeque<ConsoleLogEntry>>>,
    pub network_logs: Arc<Mutex<VecDeque<NetworkLogEntry>>>,
    pub dialog_policy: Arc<Mutex<DialogPolicy>>,
    pub dialog_logs: Arc<Mutex<VecDeque<DialogLogEntry>>>,
    pub load_notify: Arc<Notify>,
    pub resume_notify: Arc<Notify>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProjectPageBounds {
    pub x: f64,
    pub y: f64,
    pub width: f64,
    pub height: f64,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProjectPageLayoutRequest {
    pub generation: u64,
    pub visible: bool,
    pub bounds: ProjectPageBounds,
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct ProjectPageMenuLabels {
    #[serde(default)]
    pub show_with_agent: String,
    #[serde(default)]
    pub show_with_agent_with_selection: String,
    #[serde(default)]
    pub back: String,
    #[serde(default)]
    pub forward: String,
    #[serde(default)]
    pub reload: String,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BookmarksAnchorDto {
    pub right: f64,
    pub top: f64,
}

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct BookmarkItemDto {
    pub url: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub favicon: String,
}

#[derive(Debug, Clone, Deserialize, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct BookmarksLabelsDto {
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub empty_text: String,
    #[serde(default)]
    pub remove_label: String,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProjectPageCommandRequest {
    pub generation: u64,
    pub action: String,
    pub tab_id: Option<String>,
    pub url: Option<String>,
    pub selection_text: Option<String>,
    #[serde(default)]
    pub anchor: Option<BookmarksAnchorDto>,
    #[serde(default)]
    pub bookmarks: Option<Vec<BookmarkItemDto>>,
    #[serde(default)]
    pub labels: Option<BookmarksLabelsDto>,
    #[serde(default)]
    pub is_dark: Option<bool>,
}

#[derive(Debug, Clone, Default)]
struct AgentHudState {
    active: bool,
    x: Option<f64>,
    y: Option<f64>,
    phase: String,
    label: String,
    overlay: Option<Value>,
    is_dark: Option<bool>,
}

impl AgentHudState {
    fn to_payload(&self, pulse: bool, instant: bool) -> Value {
        let mut obj = json!({
            "active": self.active,
            "phase": self.phase,
            "label": self.label,
            "pulse": pulse,
            "instant": instant,
            "overlay": self.overlay.clone().unwrap_or(Value::Null),
        });
        if let (Some(x), Some(y)) = (self.x, self.y) {
            obj["x"] = json!(x);
            obj["y"] = json!(y);
        }
        if let Some(is_dark) = self.is_dark {
            obj["isDark"] = json!(is_dark);
        }
        obj
    }
}

/// `browser_mcp` 同步驱动虚拟指针到位的目标参数。
pub struct AgentCursorMove<'a> {
    pub tab_id: &'a str,
    pub x: f64,
    pub y: f64,
    pub phase: &'a str,
    pub label: &'a str,
    pub pulse: bool,
}

/// 悬浮互动卡的显式三态补丁：区分「未传字段（不动）」「显式 null（清空）」「非空对象（写入）」。
///
/// 不能直接用 `Option<Value>`：`serde_json` 会把 JSON `null` 与字段省略同样反序列化为 `None`，
/// 导致前端下发 `{ overlay: null }` 清卡永远无法命中清除分支。
#[derive(Debug, Clone, Default, PartialEq)]
pub enum OverlayPatch {
    #[default]
    Unchanged,
    Clear,
    Set(Value),
}

fn deserialize_overlay_patch<'de, D>(deserializer: D) -> Result<OverlayPatch, D::Error>
where
    D: serde::Deserializer<'de>,
{
    let val = Value::deserialize(deserializer)?;
    Ok(if val.is_null() {
        OverlayPatch::Clear
    } else {
        OverlayPatch::Set(val)
    })
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProjectPageAgentHudRequest {
    #[serde(default)]
    pub tab_id: String,
    pub active: Option<bool>,
    pub x: Option<f64>,
    pub y: Option<f64>,
    pub phase: Option<String>,
    pub label: Option<String>,
    #[serde(default)]
    pub pulse: bool,
    #[serde(default)]
    pub instant: bool,
    #[serde(default)]
    pub release_control: bool,
    /// 浏览器内可拖动悬浮互动卡载荷；传 null 清空浮卡，缺省不改动。
    #[serde(default, deserialize_with = "deserialize_overlay_patch")]
    pub overlay: OverlayPatch,
    /// 同步宿主明暗主题给悬浮互动卡。
    #[serde(default)]
    pub is_dark: Option<bool>,
    /// 提交失败时复位悬浮卡的 submitting 锁定态，允许用户重试。
    #[serde(default)]
    pub reset_submitting: bool,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ProjectPageIpcResult<T: Serialize> {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub data: Option<T>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

impl<T: Serialize> ProjectPageIpcResult<T> {
    pub fn ok(data: T) -> Self {
        Self {
            ok: true,
            data: Some(data),
            error: None,
        }
    }

    pub fn err(msg: impl Into<String>) -> Self {
        let text = msg.into();
        eprintln!("[project-page] 命令失败：{text}");
        Self {
            ok: false,
            data: None,
            error: Some(text),
        }
    }
}

#[derive(Clone)]
struct TabRecord {
    id: String,
    label: String,
    webview_created: bool,
    first_paint_ready: bool,
    applied_visible: Option<bool>,
    applied_bounds: Option<(f64, f64, f64, f64)>,
    /// 子 WebView2 当前是否包含 HTML5 全屏元素（会由 `tauri-runtime-wry` 带动主窗口切入无边框全屏）。
    ///
    /// - 置位：子 WebView2 `ContainsFullScreenElementChanged` 回调在 `contains == true` 且标签可见时置 `true`。
    /// - 清除：同回调在 `contains == false` 时置 `false`；`apply_layout` 隐藏该标签时主动退出页面全屏并清零；
    ///   标签关闭或批量销毁时随记录移除并复原主窗口全屏态。
    /// - 清不掉的影响：标签关闭时记录直接移除；隐藏时同步清零并调用幂等的 `set_fullscreen(false)` 复位主窗口。
    is_fullscreen: bool,
    url: String,
    title: String,
    favicon: String,
    load_state: String,
    is_loading: bool,
    error_code: i32,
    error_description: String,
    history: Vec<String>,
    history_index: isize,
    owner_session_id: String,
    /// 最近一次自动化归属会话 ID（软亲和记忆，不参与跨会话隔离拦截）。
    ///
    /// - 置位：创建归属标签、认领标签，以及 `release_tab_control` 释放独占锁时保留原 `owner_session_id`。
    /// - 清除：关闭标签随记录销毁；被其他会话认领时覆盖为新会话 ID。
    /// - 清不掉的影响：仅当该标签当前无主时为原会话提供导航复用亲和，不阻止其他会话操作或关闭。
    last_session_id: String,
    opened_by_agent: bool,
    agent_glow_dismissed: bool,
    agent_busy: bool,
    agent_paused: bool,
    agent_control_depth: u32,
    agent_hud: AgentHudState,
    console_logs: Arc<Mutex<VecDeque<ConsoleLogEntry>>>,
    network_logs: Arc<Mutex<VecDeque<NetworkLogEntry>>>,
    dialog_policy: Arc<Mutex<DialogPolicy>>,
    dialog_logs: Arc<Mutex<VecDeque<DialogLogEntry>>>,
    req_seq: Arc<AtomicU64>,
    load_notify: Arc<Notify>,
    resume_notify: Arc<Notify>,
}

impl TabRecord {
    /// 将标签页绑定到指定会话（独占归属 + 同步记录亲和会话 ID）。
    fn bind_session(&mut self, session_id: &str) {
        let sid = session_id.trim();
        if !sid.is_empty() {
            self.owner_session_id = sid.to_string();
            self.last_session_id = sid.to_string();
        }
        self.opened_by_agent = true;
    }

    fn to_dto(&self) -> ProjectPageTabDto {
        let can_go_back = self.history_index > 0;
        let can_go_forward =
            self.history_index >= 0 && (self.history_index as usize) + 1 < self.history.len();
        ProjectPageTabDto {
            id: self.id.clone(),
            url: self.url.clone(),
            title: self.title.clone(),
            favicon: self.favicon.clone(),
            load_state: self.load_state.clone(),
            is_loading: self.is_loading,
            error_code: self.error_code,
            error_description: self.error_description.clone(),
            can_go_back,
            can_go_forward,
            agent_glow_active: self.opened_by_agent && !self.agent_glow_dismissed,
            agent_busy: self.agent_busy,
            agent_paused: self.agent_paused,
            agent_waiting_user: self.agent_hud.overlay.is_some(),
        }
    }

    fn to_meta(&self) -> TabMeta {
        TabMeta {
            id: self.id.clone(),
            label: self.label.clone(),
            url: self.url.clone(),
            title: self.title.clone(),
            load_state: self.load_state.clone(),
            is_loading: self.is_loading,
            error_code: self.error_code,
            error_description: self.error_description.clone(),
            console_logs: Arc::clone(&self.console_logs),
            network_logs: Arc::clone(&self.network_logs),
            dialog_policy: Arc::clone(&self.dialog_policy),
            dialog_logs: Arc::clone(&self.dialog_logs),
            load_notify: Arc::clone(&self.load_notify),
            resume_notify: Arc::clone(&self.resume_notify),
        }
    }

    fn record_navigation(&mut self, url: &str) {
        if url.is_empty() || url == "about:blank" {
            return;
        }
        if let Some(pos) = self.history.iter().position(|u| u == url) {
            if self.history_index >= 0 && (self.history_index as usize) == pos {
                return;
            }
            if self.history_index > 0 && pos == (self.history_index as usize - 1) {
                self.history_index -= 1;
                return;
            }
            if self.history_index >= 0 && pos == (self.history_index as usize + 1) {
                self.history_index += 1;
                return;
            }
        }
        if self.history_index >= 0 && ((self.history_index as usize) + 1) < self.history.len() {
            self.history.truncate((self.history_index as usize) + 1);
        }
        self.history.push(url.to_string());
        const MAX_TAB_HISTORY: usize = 100;
        if self.history.len() > MAX_TAB_HISTORY {
            let excess = self.history.len() - MAX_TAB_HISTORY;
            self.history.drain(0..excess);
        }
        self.history_index = (self.history.len() as isize) - 1;
    }

    /// 同步同文档 SPA URL（`replaceState` / 仅 query 或 hash 变动如 `modal_id` 轮播时原地更新当前历史项，避免历史栈膨胀与后退失真）。
    fn sync_spa_url(&mut self, url: &str) -> bool {
        if url.is_empty() || url == "about:blank" || self.url == url {
            return false;
        }
        let same_path = same_origin_and_path(&self.url, url);
        self.url = url.to_string();
        if same_path
            && self.history_index >= 0
            && (self.history_index as usize) < self.history.len()
        {
            self.history[self.history_index as usize] = url.to_string();
        } else {
            self.record_navigation(url);
        }
        true
    }
}

fn same_origin_and_path(a: &str, b: &str) -> bool {
    fn strip(u: &str) -> &str {
        u.split(['?', '#']).next().unwrap_or(u)
    }
    !a.is_empty() && strip(a) == strip(b)
}

#[derive(Debug, Clone)]
struct LayoutState {
    visible: bool,
    x: f64,
    y: f64,
    width: f64,
    height: f64,
}

struct SessionState {
    generation: u64,
    revision: u64,
    closed: bool,
    ensure_open_sent: bool,
    active_tab_id: String,
    tabs: Vec<TabRecord>,
    layout: Option<LayoutState>,
    menu_labels: ProjectPageMenuLabels,
    pending_ctx_selection: String,
    theme_mode: String,
    dark_theme: bool,
    ua_sanitization: bool,
    default_ua: Arc<Mutex<Option<String>>>,
    bookmarks_open: bool,
    bookmarks_html: String,
    bookmarks_rev: u64,
}

pub struct ProjectPageManager {
    inner: Arc<Mutex<SessionState>>,
    browser_settings: Arc<BrowserSettingsStore>,
}

impl ProjectPageManager {
    pub fn new(browser_settings: Arc<BrowserSettingsStore>) -> Self {
        Self {
            inner: Arc::new(Mutex::new(SessionState {
                generation: 0,
                revision: 0,
                closed: true,
                ensure_open_sent: false,
                active_tab_id: String::new(),
                tabs: Vec::new(),
                layout: None,
                menu_labels: ProjectPageMenuLabels::default(),
                pending_ctx_selection: String::new(),
                theme_mode: "system".to_string(),
                dark_theme: false,
                ua_sanitization: false,
                default_ua: Arc::new(Mutex::new(None)),
                bookmarks_open: false,
                bookmarks_html: String::new(),
                bookmarks_rev: 0,
            })),
            browser_settings,
        }
    }

    pub fn browser_settings(&self) -> BrowserSettings {
        self.browser_settings.get()
    }

    pub fn handle_bookmarks_protocol(
        &self,
        _request: &tauri::http::Request<Vec<u8>>,
    ) -> tauri::http::Response<Vec<u8>> {
        let html = self
            .inner
            .lock()
            .map(|g| g.bookmarks_html.clone())
            .unwrap_or_default();
        tauri::http::Response::builder()
            .status(tauri::http::StatusCode::OK)
            .header(tauri::http::header::CONTENT_TYPE, "text/html; charset=utf-8")
            .header(tauri::http::header::CACHE_CONTROL, "no-store")
            .body(html.into_bytes())
            .unwrap_or_else(|_| tauri::http::Response::new(Vec::new()))
    }

    pub fn set_theme(&self, app: &AppHandle, mode: &str, is_dark: bool) {
        let labels: Vec<String> = {
            let Ok(mut guard) = self.inner.lock() else {
                return;
            };
            guard.theme_mode = mode.to_string();
            guard.dark_theme = is_dark;
            guard
                .tabs
                .iter()
                .filter(|t| t.webview_created)
                .map(|t| t.label.clone())
                .collect()
        };
        let bg = tab_bg_color(is_dark);
        for label in labels {
            if let Some(wv) = app.get_webview(&label) {
                let _ = wv.set_background_color(Some(bg));
                apply_webview2_color_scheme_to_webview(&wv, mode);
                dispatch_emulated_color_scheme_async(app, label, mode.to_string());
            }
        }
    }

    pub fn set_ua_sanitization(&self, app: &AppHandle, enabled: bool) {
        let (labels, cached_base): (Vec<String>, Option<String>) = {
            let Ok(mut guard) = self.inner.lock() else {
                return;
            };
            guard.ua_sanitization = enabled;
            let labels = guard
                .tabs
                .iter()
                .filter(|t| t.webview_created)
                .map(|t| t.label.clone())
                .collect();
            let base = guard.default_ua.lock().ok().and_then(|g| g.clone());
            (labels, base)
        };
        let target_ua = resolve_target_user_agent(cached_base.as_deref(), enabled);
        for label in labels {
            if let Some(wv) = app.get_webview(&label) {
                apply_webview2_user_agent_to_webview(&wv, &target_ua);
            }
        }
    }

    pub fn handle_context_menu_event(&self, app: &AppHandle, menu_id: &str) {
        let Some(rest) = menu_id.strip_prefix("projpage-ctx:") else {
            return;
        };
        let Some((tab_id, action)) = rest.split_once('|') else {
            return;
        };
        match action {
            "show-with-agent" => {
                let (meta, selection_text) = {
                    let Ok(mut guard) = self.inner.lock() else {
                        return;
                    };
                    let sel = std::mem::take(&mut guard.pending_ctx_selection);
                    let Some(tab) = guard.tabs.iter().find(|t| t.id == tab_id) else {
                        return;
                    };
                    (tab.to_meta(), sel)
                };
                let app_clone = app.clone();
                tauri::async_runtime::spawn(async move {
                    let Some(wv) = app_clone.get_webview(&meta.label) else {
                        return;
                    };
                    let Ok(shot) = webview2_cdp::capture_screenshot(
                        &wv,
                        CdpScreenshotOptions {
                            viewport_width: 0,
                            viewport_height: 0,
                            max_width: 0,
                            full_page: false,
                            format: "png".to_string(),
                            quality: 100,
                        },
                    )
                    .await
                    else {
                        return;
                    };
                    let html = webview2_cdp::eval_js_isolated(
                        &wv,
                        "document.documentElement ? document.documentElement.outerHTML : ''",
                        5000,
                    )
                    .await
                    .ok()
                    .and_then(|v| v.as_str().map(str::to_string))
                    .unwrap_or_default();
                    let payload = json!({
                        "tabId": meta.id,
                        "url": meta.url,
                        "title": meta.title,
                        "selectionText": selection_text.trim(),
                        "imageBuffer": shot.bytes,
                        "html": html,
                    });
                    let _ = app_clone.emit_to("main", "project-page:show-with-agent", &payload);
                });
            }
            "back" | "forward" | "reload" => {
                let label = self
                    .inner
                    .lock()
                    .ok()
                    .and_then(|g| g.tabs.iter().find(|t| t.id == tab_id).map(|t| t.label.clone()));
                if let Some(lbl) = label {
                    if let Some(wv) = app.get_webview(&lbl) {
                        match action {
                            "back" => { let _ = wv.eval("window.history.back()"); }
                            "forward" => { let _ = wv.eval("window.history.forward()"); }
                            "reload" => { let _ = wv.reload(); }
                            _ => {}
                        }
                    }
                }
            }
            _ => {}
        }
    }

    pub fn set_labels(&self, labels: ProjectPageMenuLabels) -> ProjectPageIpcResult<Value> {
        if let Ok(mut guard) = self.inner.lock() {
            guard.menu_labels = labels;
        }
        ProjectPageIpcResult::ok(json!({ "applied": true }))
    }

    pub fn update_layout(
        &self,
        app: &AppHandle,
        request: ProjectPageLayoutRequest,
    ) -> ProjectPageIpcResult<Value> {
        let mut stale = StaleTabsCleanup::default();
        {
            let Ok(mut guard) = self.inner.lock() else {
                return ProjectPageIpcResult::err("页面预览状态锁异常");
            };
            if let Err(msg) = check_generation(&mut guard, request.generation, &mut stale) {
                return ProjectPageIpcResult::err(msg);
            }
            guard.layout = Some(LayoutState {
                visible: request.visible,
                x: request.bounds.x.max(0.0),
                y: request.bounds.y.max(0.0),
                width: request.bounds.width.max(0.0),
                height: request.bounds.height.max(0.0),
            });
        }
        destroy_webviews(app, stale.labels, stale.exit_fullscreen);
        if !request.visible {
            self.hide_bookmarks_overlay(app);
        }
        self.apply_layout(app);
        ProjectPageIpcResult::ok(json!({ "applied": true }))
    }

    pub async fn handle_command(
        &self,
        app: &AppHandle,
        request: ProjectPageCommandRequest,
    ) -> ProjectPageIpcResult<Value> {
        let mut stale = StaleTabsCleanup::default();
        {
            let Ok(mut guard) = self.inner.lock() else {
                return ProjectPageIpcResult::err("页面预览状态锁异常");
            };
            if let Err(msg) = check_generation(&mut guard, request.generation, &mut stale) {
                return ProjectPageIpcResult::err(msg);
            }
        }
        destroy_webviews(app, stale.labels, stale.exit_fullscreen);

        match request.action.as_str() {
            "sync" => {
                let need_create = self
                    .inner
                    .lock()
                    .map(|g| g.tabs.is_empty())
                    .unwrap_or(false);
                if need_create {
                    if let Err(err) = self.create_tab(app, None, false, false, "") {
                        return ProjectPageIpcResult::err(err);
                    }
                }
            }
            "create" => {
                let target_url = match request.url {
                    Some(raw) if !raw.trim().is_empty() => match normalize_target_url(&raw) {
                        Ok(u) => Some(u),
                        Err(e) => return ProjectPageIpcResult::err(e),
                    },
                    _ => None,
                };
                if let Err(err) = self.create_tab(app, target_url.as_deref(), false, false, "") {
                    return ProjectPageIpcResult::err(err);
                }
            }
            "activate" => {
                let Some(tab_id) = request.tab_id.as_deref().filter(|s| !s.is_empty()) else {
                    return ProjectPageIpcResult::err("网页标签已关闭，请重新打开");
                };
                let Ok(mut guard) = self.inner.lock() else {
                    return ProjectPageIpcResult::err("页面预览状态锁异常");
                };
                if !guard.tabs.iter().any(|t| t.id == tab_id) {
                    return ProjectPageIpcResult::err("网页标签已关闭，请重新打开");
                }
                guard.active_tab_id = tab_id.to_string();
            }
            "close-tab" => {
                let Some(tab_id) = request.tab_id.as_deref().filter(|s| !s.is_empty()) else {
                    return ProjectPageIpcResult::err("网页标签已关闭，请重新打开");
                };
                let (removed, exit_fullscreen) = {
                    let Ok(mut guard) = self.inner.lock() else {
                        return ProjectPageIpcResult::err("页面预览状态锁异常");
                    };
                    let Some(idx) = guard.tabs.iter().position(|t| t.id == tab_id) else {
                        return ProjectPageIpcResult::err("网页标签已关闭，请重新打开");
                    };
                    let removed = guard.tabs.remove(idx);
                    if guard.active_tab_id == removed.id {
                        guard.active_tab_id = guard
                            .tabs
                            .get(idx)
                            .or_else(|| idx.checked_sub(1).and_then(|i| guard.tabs.get(i)))
                            .map(|t| t.id.clone())
                            .unwrap_or_default();
                    }
                    let exit_fullscreen =
                        exit_fullscreen_after_removal(std::slice::from_ref(&removed), &guard);
                    (removed, exit_fullscreen)
                };
                destroy_webviews(app, take_removed_labels(vec![removed]), exit_fullscreen);
            }
            "navigate" => {
                let raw_url = request.url.as_deref().unwrap_or("");
                let normalized = match normalize_target_url(raw_url) {
                    Ok(u) => u,
                    Err(e) => return ProjectPageIpcResult::err(e),
                };
                if let Some(tab_id) = request.tab_id.as_deref().filter(|s| !s.is_empty()) {
                    if let Err(err) = self.navigate_tab(app, tab_id, &normalized) {
                        return ProjectPageIpcResult::err(err);
                    }
                } else {
                    let (existing_id, already_loaded) = {
                        let Ok(mut guard) = self.inner.lock() else {
                            return ProjectPageIpcResult::err("页面预览状态锁异常");
                        };
                        if let Some(t) = guard.tabs.iter().find(|t| t.url == normalized) {
                            let id = t.id.clone();
                            let loaded = t.load_state == "loaded";
                            guard.active_tab_id = id.clone();
                            (Some(id), loaded)
                        } else if let Some(t) = guard
                            .tabs
                            .iter()
                            .find(|t| t.url.is_empty() && t.load_state == "idle")
                        {
                            let id = t.id.clone();
                            guard.active_tab_id = id.clone();
                            (Some(id), false)
                        } else {
                            (None, false)
                        }
                    };
                    match existing_id {
                        Some(id) if !already_loaded => {
                            if let Err(err) = self.navigate_tab(app, &id, &normalized) {
                                return ProjectPageIpcResult::err(err);
                            }
                        }
                        Some(_) => {}
                        None => {
                            if let Err(err) =
                                self.create_tab(app, Some(&normalized), false, false, "")
                            {
                                return ProjectPageIpcResult::err(err);
                            }
                        }
                    }
                }
            }
            "back" | "forward" | "reload" | "stop" => {
                let Some(tab_id) = request.tab_id.as_deref().filter(|s| !s.is_empty()) else {
                    return ProjectPageIpcResult::err("网页标签已关闭，请重新打开");
                };
                let (label, has_url) = {
                    let Ok(mut guard) = self.inner.lock() else {
                        return ProjectPageIpcResult::err("页面预览状态锁异常");
                    };
                    let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == tab_id) else {
                        return ProjectPageIpcResult::err("网页标签已关闭，请重新打开");
                    };
                    if request.action == "stop" {
                        tab.is_loading = false;
                        tab.load_state = "stopped".to_string();
                    }
                    (tab.label.clone(), !tab.url.is_empty())
                };
                if let Some(wv) = app.get_webview(&label) {
                    match request.action.as_str() {
                        "back" => {
                            let _ = wv.eval("window.history.back()");
                        }
                        "forward" => {
                            let _ = wv.eval("window.history.forward()");
                        }
                        "reload" if has_url => {
                            let _ = wv.reload();
                        }
                        "stop" => {
                            let _ = wv.eval("window.stop()");
                        }
                        _ => {}
                    }
                }
            }
            "dismiss-agent-glow" => {
                let Ok(mut guard) = self.inner.lock() else {
                    return ProjectPageIpcResult::err("页面预览状态锁异常");
                };
                let target_id = request
                    .tab_id
                    .as_deref()
                    .filter(|s| !s.is_empty())
                    .map(str::to_string)
                    .unwrap_or_else(|| guard.active_tab_id.clone());
                let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == target_id) else {
                    return ProjectPageIpcResult::err("网页标签已关闭，请重新打开");
                };
                tab.agent_glow_dismissed = true;
                if tab.agent_hud.active {
                    tab.agent_hud.active = false;
                    tab.agent_hud.phase.clear();
                    tab.agent_hud.label.clear();
                    if tab.webview_created {
                        dispatch_agent_hud_async(
                            app,
                            tab.label.clone(),
                            json!({ "active": false }),
                        );
                    }
                }
            }
            "pause-agent" => {
                let hud_update = {
                    let Ok(mut guard) = self.inner.lock() else {
                        return ProjectPageIpcResult::err("页面预览状态锁异常");
                    };
                    let target_id = request
                        .tab_id
                        .as_deref()
                        .filter(|s| !s.is_empty())
                        .map(str::to_string)
                        .unwrap_or_else(|| guard.active_tab_id.clone());
                    let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == target_id) else {
                        return ProjectPageIpcResult::err("网页标签已关闭，请重新打开");
                    };
                    tab.agent_paused = true;
                    if tab.agent_hud.active && tab.webview_created {
                        tab.agent_hud.phase = "paused".to_string();
                        tab.agent_hud.label = "已暂停 · 人工接管".to_string();
                        Some((tab.label.clone(), tab.agent_hud.to_payload(false, false)))
                    } else {
                        None
                    }
                };
                if let Some((label, payload)) = hud_update {
                    dispatch_agent_hud_async(app, label, payload);
                }
            }
            "resume-agent" => {
                let (notify, hud_update) = {
                    let Ok(mut guard) = self.inner.lock() else {
                        return ProjectPageIpcResult::err("页面预览状态锁异常");
                    };
                    let target_id = request
                        .tab_id
                        .as_deref()
                        .filter(|s| !s.is_empty())
                        .map(str::to_string)
                        .unwrap_or_else(|| guard.active_tab_id.clone());
                    let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == target_id) else {
                        return ProjectPageIpcResult::err("网页标签已关闭，请重新打开");
                    };
                    tab.agent_paused = false;
                    let hud = if tab.agent_hud.active && tab.webview_created {
                        tab.agent_hud.phase = "thinking".to_string();
                        tab.agent_hud.label = "继续执行".to_string();
                        Some((tab.label.clone(), tab.agent_hud.to_payload(false, false)))
                    } else {
                        None
                    };
                    (Arc::clone(&tab.resume_notify), hud)
                };
                if let Some((label, payload)) = hud_update {
                    dispatch_agent_hud_async(app, label, payload);
                }
                notify.notify_waiters();
            }
            "open-bookmarks" => {
                if let Err(err) = self.open_bookmarks_overlay(
                    app,
                    request.anchor.as_ref(),
                    request.bookmarks.unwrap_or_default(),
                    request.labels.unwrap_or_default(),
                    request.is_dark.unwrap_or(false),
                ) {
                    return ProjectPageIpcResult::err(err);
                }
                return ProjectPageIpcResult::ok(json!({ "opened": true }));
            }
            "close-bookmarks" => {
                self.hide_bookmarks_overlay(app);
                return ProjectPageIpcResult::ok(json!({ "closed": true }));
            }
            "show-with-agent" => {
                let meta = {
                    let Ok(guard) = self.inner.lock() else {
                        return ProjectPageIpcResult::err("页面预览状态锁异常");
                    };
                    let target_id = request
                        .tab_id
                        .as_deref()
                        .filter(|s| !s.is_empty())
                        .map(str::to_string)
                        .unwrap_or_else(|| guard.active_tab_id.clone());
                    let Some(tab) = guard.tabs.iter().find(|t| t.id == target_id) else {
                        return ProjectPageIpcResult::err("网页标签已关闭，请重新打开");
                    };
                    tab.to_meta()
                };
                let Some(wv) = app.get_webview(&meta.label) else {
                    return ProjectPageIpcResult::err("当前空白标签尚未打开网页，无法分析");
                };
                let shot = match webview2_cdp::capture_screenshot(
                    &wv,
                    CdpScreenshotOptions {
                        viewport_width: 0,
                        viewport_height: 0,
                        max_width: 0,
                        full_page: false,
                        format: "png".to_string(),
                        quality: 100,
                    },
                )
                .await
                {
                    Ok(s) => s,
                    Err(e) => return ProjectPageIpcResult::err(format!("页面截图失败：{e}")),
                };
                let html = webview2_cdp::eval_js_isolated(
                    &wv,
                    "document.documentElement ? document.documentElement.outerHTML : ''",
                    5000,
                )
                .await
                .ok()
                .and_then(|v| v.as_str().map(str::to_string))
                .unwrap_or_default();

                let payload = json!({
                    "tabId": meta.id,
                    "url": meta.url,
                    "title": meta.title,
                    "selectionText": request.selection_text.unwrap_or_default().trim().to_string(),
                    "imageBuffer": shot.bytes,
                    "html": html,
                });
                let _ = app.emit_to("main", "project-page:show-with-agent", &payload);
                return ProjectPageIpcResult::ok(payload);
            }
            "close" => {
                let (removed_tabs, exit_fullscreen) = {
                    let Ok(mut guard) = self.inner.lock() else {
                        return ProjectPageIpcResult::err("页面预览状态锁异常");
                    };
                    let drained: Vec<TabRecord> = guard.tabs.drain(..).collect();
                    guard.active_tab_id.clear();
                    guard.closed = true;
                    guard.layout = None;
                    let exit_fullscreen = exit_fullscreen_after_removal(&drained, &guard);
                    (drained, exit_fullscreen)
                };
                self.destroy_bookmarks_overlay(app);
                destroy_webviews(app, take_removed_labels(removed_tabs), exit_fullscreen);
            }
            _ => return ProjectPageIpcResult::err("不支持此网页标签操作"),
        }

        self.apply_layout(app);
        let snapshot = self.publish(app);
        ProjectPageIpcResult::ok(serde_json::to_value(snapshot).unwrap_or(Value::Null))
    }

    pub fn close_all(&self, app: &AppHandle) {
        let (removed_tabs, exit_fullscreen) = {
            let Ok(mut guard) = self.inner.lock() else {
                return;
            };
            let drained: Vec<TabRecord> = guard.tabs.drain(..).collect();
            guard.active_tab_id.clear();
            guard.closed = true;
            guard.layout = None;
            let exit_fullscreen = exit_fullscreen_after_removal(&drained, &guard);
            (drained, exit_fullscreen)
        };
        self.destroy_bookmarks_overlay(app);
        destroy_webviews(app, take_removed_labels(removed_tabs), exit_fullscreen);
    }

    // =========================================================================
    // 自动化门面（供 browser_mcp.rs 调用）
    // =========================================================================

    pub async fn ensure_automation_ready(&self, app: &AppHandle) -> Result<(), String> {
        if app.get_window("main").is_none() {
            return Err("主窗口未就绪或已关闭".to_string());
        }
        let auto_open = self.browser_settings.get().auto_open_panel;
        let should_send_open = if auto_open {
            let Ok(mut guard) = self.inner.lock() else {
                return Err("页面预览状态锁异常".to_string());
            };
            if guard.generation == 0 && !guard.ensure_open_sent {
                guard.ensure_open_sent = true;
                true
            } else {
                false
            }
        } else {
            false
        };
        if should_send_open {
            let _ = app.emit_to("main", "project-page:ensure-open", json!({}));
            for _ in 0..20 {
                let ready = self
                    .inner
                    .lock()
                    .map(|g| !g.closed && g.generation > 0)
                    .unwrap_or(false);
                if ready {
                    break;
                }
                tokio::time::sleep(Duration::from_millis(40)).await;
            }
        }
        let need_tab = {
            let Ok(mut guard) = self.inner.lock() else {
                return Err("页面预览状态锁异常".to_string());
            };
            if guard.closed {
                guard.closed = false;
                if guard.generation == 0 {
                    guard.generation = 1;
                }
            }
            guard.tabs.is_empty()
        };
        if need_tab {
            self.create_tab(app, None, false, false, "")?;
        }
        self.apply_layout(app);
        Ok(())
    }

    pub fn list_tabs_for_session(&self, session_id: &str) -> ProjectPageStateDto {
        let Ok(guard) = self.inner.lock() else {
            return ProjectPageStateDto {
                generation: 0,
                revision: 0,
                active_tab_id: String::new(),
                tabs: Vec::new(),
            };
        };
        let tabs = guard
            .tabs
            .iter()
            .filter(|t| session_id.is_empty() || t.owner_session_id.is_empty() || t.owner_session_id == session_id)
            .map(TabRecord::to_dto)
            .collect();
        ProjectPageStateDto {
            generation: guard.generation,
            revision: guard.revision,
            active_tab_id: guard.active_tab_id.clone(),
            tabs,
        }
    }

    /// 读出会话默认标签页判定，并在判为「认领」时就地写下归属。
    ///
    /// 纯函数 `decide_session_default_tab` 只做选择，写归属是这里的职责；
    /// `CreateNew` 的 `background` 由调用方照用，不另行判一次。
    fn apply_session_default_tab(&self, session_id: &str) -> Result<DefaultTabDecision, String> {
        let Ok(mut guard) = self.inner.lock() else {
            return Err("页面预览状态锁异常".to_string());
        };
        let decision = {
            let candidates: Vec<TabSelectCandidate<'_>> = guard
                .tabs
                .iter()
                .map(|t| TabSelectCandidate {
                    id: t.id.as_str(),
                    owner_session_id: t.owner_session_id.as_str(),
                })
                .collect();
            decide_session_default_tab(&candidates, &guard.active_tab_id, session_id)
        };
        if let DefaultTabDecision::ClaimUnowned(id) = &decision {
            if let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == *id) {
                tab.bind_session(session_id);
            }
        }
        Ok(decision)
    }

    pub fn resolve_automation_tab(
        &self,
        app: &AppHandle,
        tab_id: Option<&str>,
        session_id: &str,
    ) -> Result<TabMeta, String> {
        let requested_id = tab_id.unwrap_or("").trim();
        if !requested_id.is_empty() {
            let Ok(mut guard) = self.inner.lock() else {
                return Err("页面预览状态锁异常".to_string());
            };
            let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == requested_id) else {
                return Err("网页标签已关闭，请重新打开".to_string());
            };
            assert_tab_session(tab, session_id)?;
            if !session_id.is_empty() && tab.owner_session_id.is_empty() && tab.url.is_empty() {
                tab.bind_session(session_id);
            }
            return Ok(tab.to_meta());
        }

        if !session_id.is_empty() {
            return match self.apply_session_default_tab(session_id)? {
                DefaultTabDecision::ReuseOwned(id) | DefaultTabDecision::ClaimUnowned(id) => {
                    self.get_tab_meta(&id)
                }
                DefaultTabDecision::CreateNew { background } => {
                    let new_id = self.create_tab(app, None, background, true, session_id)?;
                    self.get_tab_meta(&new_id)
                }
            };
        }

        // 未带 sessionId 的外部调用保留原有回退顺序（优先 active，否则首个标签页），不并入会话默认决策纯函数。
        let found = {
            let Ok(mut guard) = self.inner.lock() else {
                return Err("页面预览状态锁异常".to_string());
            };
            let active_id = guard.active_tab_id.clone();
            if let Some(t) = guard.tabs.iter().find(|t| t.id == active_id) {
                assert_tab_session(t, "")?;
                Some(t.to_meta())
            } else if let Some(t) = guard.tabs.first() {
                assert_tab_session(t, "")?;
                let meta = t.to_meta();
                guard.active_tab_id = meta.id.clone();
                Some(meta)
            } else {
                None
            }
        };
        if let Some(meta) = found {
            return Ok(meta);
        }
        let new_id = self.create_tab(app, None, false, true, "")?;
        self.get_tab_meta(&new_id)
    }

    pub fn resolve_open_target_for_automation(
        &self,
        app: &AppHandle,
        url: &str,
        session_id: &str,
    ) -> Result<TabMeta, String> {
        let (existing, activated) = {
            let Ok(mut guard) = self.inner.lock() else {
                return Err("页面预览状态锁异常".to_string());
            };
            let candidates: Vec<NavigateTabCandidate<'_>> = guard
                .tabs
                .iter()
                .map(|t| NavigateTabCandidate {
                    id: t.id.as_str(),
                    owner_session_id: t.owner_session_id.as_str(),
                    last_session_id: t.last_session_id.as_str(),
                    url: t.url.as_str(),
                    load_state: t.load_state.as_str(),
                })
                .collect();
            let decision = decide_navigate_target_tab(&candidates, &guard.active_tab_id, url, session_id);
            match decision {
                NavigateTabDecision::ReuseOwned { id, activate } => {
                    let activated = activate && guard.active_tab_id != id;
                    if activated {
                        guard.active_tab_id = id.clone();
                    }
                    let meta = guard.tabs.iter().find(|t| t.id == id).map(TabRecord::to_meta);
                    (meta, activated)
                }
                NavigateTabDecision::ClaimUnowned { id, activate } => {
                    let activated = activate && guard.active_tab_id != id;
                    if activated {
                        guard.active_tab_id = id.clone();
                    }
                    let meta = guard.tabs.iter_mut().find(|t| t.id == id).map(|t| {
                        t.bind_session(session_id);
                        t.to_meta()
                    });
                    (meta, activated)
                }
                NavigateTabDecision::CreateNew => (None, false),
            }
        };
        if let Some(meta) = existing {
            if activated {
                self.apply_layout(app);
                self.publish(app);
            }
            return Ok(meta);
        }
        let new_id = self.create_tab(app, None, false, true, session_id)?;
        self.get_tab_meta(&new_id)
    }

    pub fn create_automation_tab(
        &self,
        app: &AppHandle,
        session_id: &str,
    ) -> Result<TabMeta, String> {
        let new_id = self.create_tab(app, None, false, true, session_id)?;
        self.get_tab_meta(&new_id)
    }

    pub fn activate_tab_for_session(
        &self,
        app: &AppHandle,
        tab_id: &str,
        session_id: &str,
    ) -> Result<ProjectPageStateDto, String> {
        {
            let Ok(mut guard) = self.inner.lock() else {
                return Err("页面预览状态锁异常".to_string());
            };
            let Some(tab) = guard.tabs.iter().find(|t| t.id == tab_id) else {
                return Err("网页标签已关闭，请重新打开".to_string());
            };
            assert_tab_session(tab, session_id)?;
            guard.active_tab_id = tab_id.to_string();
        }
        self.apply_layout(app);
        Ok(self.publish(app))
    }

    pub fn close_tab_for_session(
        &self,
        app: &AppHandle,
        tab_id: &str,
        session_id: &str,
    ) -> Result<ProjectPageStateDto, String> {
        let (removed, exit_fullscreen) = {
            let Ok(mut guard) = self.inner.lock() else {
                return Err("页面预览状态锁异常".to_string());
            };
            let Some(idx) = guard.tabs.iter().position(|t| t.id == tab_id) else {
                return Err("网页标签已关闭，请重新打开".to_string());
            };
            assert_tab_session(&guard.tabs[idx], session_id)?;
            let removed = guard.tabs.remove(idx);
            if guard.active_tab_id == removed.id {
                guard.active_tab_id = guard
                    .tabs
                    .get(idx)
                    .or_else(|| idx.checked_sub(1).and_then(|i| guard.tabs.get(i)))
                    .map(|t| t.id.clone())
                    .unwrap_or_default();
            }
            let exit_fullscreen =
                exit_fullscreen_after_removal(std::slice::from_ref(&removed), &guard);
            (removed, exit_fullscreen)
        };
        destroy_webviews(app, take_removed_labels(vec![removed]), exit_fullscreen);
        self.apply_layout(app);
        Ok(self.publish(app))
    }

    pub fn navigate_tab_for_automation(
        &self,
        app: &AppHandle,
        tab_id: &str,
        url: &str,
    ) -> Result<(), String> {
        {
            if let Ok(mut guard) = self.inner.lock() {
                guard.active_tab_id = tab_id.to_string();
            }
        }
        self.navigate_tab(app, tab_id, url)?;
        self.apply_layout(app);
        self.publish(app);
        Ok(())
    }

    pub fn navigate_history_for_automation(
        &self,
        app: &AppHandle,
        tab_id: &str,
        action: &str,
    ) -> Result<(), String> {
        let (label, can_back, can_forward, has_url) = {
            let Ok(mut guard) = self.inner.lock() else {
                return Err("页面预览状态锁异常".to_string());
            };
            guard.active_tab_id = tab_id.to_string();
            let Some(tab) = guard.tabs.iter().find(|t| t.id == tab_id) else {
                return Err("网页标签已关闭，请重新打开".to_string());
            };
            let dto = tab.to_dto();
            (
                tab.label.clone(),
                dto.can_go_back,
                dto.can_go_forward,
                !tab.url.is_empty(),
            )
        };
        let Some(wv) = app.get_webview(&label) else {
            return Err("当前标签尚未打开任何网页".to_string());
        };
        match action {
            "back" => {
                if !can_back {
                    return Err("当前标签页无法后退".to_string());
                }
                let _ = wv.eval("window.history.back()");
            }
            "forward" => {
                if !can_forward {
                    return Err("当前标签页无法前进".to_string());
                }
                let _ = wv.eval("window.history.forward()");
            }
            "reload" => {
                if !has_url {
                    return Err("当前标签页尚未打开任何地址".to_string());
                }
                let _ = wv.reload();
            }
            _ => return Err("不支持的导航动作".to_string()),
        }
        self.apply_layout(app);
        self.publish(app);
        Ok(())
    }

    pub async fn wait_for_tab_load(&self, tab_id: &str, timeout_ms: u64) -> String {
        let Ok(meta) = self.get_tab_meta(tab_id) else {
            return "failed".to_string();
        };
        if !meta.is_loading && meta.load_state == "loaded" {
            return "loaded".to_string();
        }
        let deadline = tokio::time::Instant::now() + Duration::from_millis(timeout_ms.clamp(100, 120_000));
        loop {
            let state = self
                .inner
                .lock()
                .ok()
                .and_then(|g| g.tabs.iter().find(|t| t.id == tab_id).map(|t| (t.is_loading, t.load_state.clone())));
            match state {
                Some((false, ls)) if ls == "loaded" || ls == "failed" || ls == "stopped" => {
                    return ls;
                }
                None => return "failed".to_string(),
                _ => {}
            }
            let remaining = deadline.saturating_duration_since(tokio::time::Instant::now());
            if remaining.is_zero() {
                return "timeout".to_string();
            }
            let _ = tokio::time::timeout(
                remaining.min(Duration::from_millis(250)),
                meta.load_notify.notified(),
            )
            .await;
        }
    }

    pub fn get_tab_meta(&self, tab_id: &str) -> Result<TabMeta, String> {
        let Ok(guard) = self.inner.lock() else {
            return Err("页面预览状态锁异常".to_string());
        };
        guard
            .tabs
            .iter()
            .find(|t| t.id == tab_id)
            .map(TabRecord::to_meta)
            .ok_or_else(|| "网页标签已关闭，请重新打开".to_string())
    }

    /// 同步标签页当前 URL（供 SPA `pushState`/`replaceState` 与自动化工具实时校准共用）。
    pub fn sync_tab_url(&self, app: &AppHandle, tab_id: &str, url: &str) -> bool {
        let trimmed = url.trim();
        if !(trimmed.starts_with("http://") || trimmed.starts_with("https://")) {
            return false;
        }
        let changed = {
            let Ok(mut guard) = self.inner.lock() else {
                return false;
            };
            let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == tab_id) else {
                return false;
            };
            tab.sync_spa_url(trimmed)
        };
        if changed {
            publish_state(&self.inner, app);
        }
        changed
    }

    pub fn get_tab_webview(
        &self,
        app: &AppHandle,
        tab_id: &str,
    ) -> Result<(tauri::Webview, TabMeta), String> {
        let meta = self.get_tab_meta(tab_id)?;
        if let Some(wv) = app.get_webview(&meta.label) {
            return Ok((wv, meta));
        }
        // 空白标签尚未创建子 WebView2 时，先用 about:blank 初始化以便执行脚本/输入
        let blank = Url::parse("about:blank").map_err(|e| e.to_string())?;
        self.spawn_child_webview(app, &meta.id, &meta.label, blank)?;
        let wv = app
            .get_webview(&meta.label)
            .ok_or_else(|| "内置网页视图初始化失败".to_string())?;
        Ok((wv, meta))
    }

    pub async fn begin_agent_control(&self, app: &AppHandle, tab_id: &str) -> Result<(), String> {
        loop {
            let (paused, notify) = {
                let Ok(mut guard) = self.inner.lock() else {
                    return Err("页面预览状态锁异常".to_string());
                };
                let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == tab_id) else {
                    return Err("网页标签已关闭，请重新打开".to_string());
                };
                if tab.agent_paused && tab.agent_control_depth == 0 {
                    (true, Arc::clone(&tab.resume_notify))
                } else {
                    tab.opened_by_agent = true;
                    tab.agent_glow_dismissed = false;
                    tab.agent_control_depth += 1;
                    tab.agent_busy = true;
                    (false, Arc::clone(&tab.resume_notify))
                }
            };
            if !paused {
                self.publish(app);
                return Ok(());
            }
            notify.notified().await;
        }
    }

    pub fn end_agent_control(&self, app: &AppHandle, tab_id: &str) {
        let changed = {
            let Ok(mut guard) = self.inner.lock() else {
                return;
            };
            if let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == tab_id) {
                tab.agent_control_depth = tab.agent_control_depth.saturating_sub(1);
                if tab.agent_control_depth == 0 {
                    tab.agent_busy = false;
                    true
                } else {
                    false
                }
            } else {
                false
            }
        };
        if changed {
            self.publish(app);
        }
    }

    pub fn get_panel_viewport(&self) -> Option<(u32, u32)> {
        self.inner.lock().ok().and_then(|g| {
            g.layout.as_ref().and_then(|l| {
                if l.width > 1.0 && l.height > 1.0 {
                    Some((l.width.round() as u32, l.height.round() as u32))
                } else {
                    None
                }
            })
        })
    }

    /// 返回指定标签页当前已应用的真实 CSS 视口尺寸；尚未排版或 1×1 隐藏态初始化时返回 `None`。
    pub fn get_tab_viewport(&self, tab_id: &str) -> Option<(u32, u32)> {
        self.inner.lock().ok().and_then(|g| {
            let tab = g.tabs.iter().find(|t| t.id == tab_id)?;
            let (_, _, w, h) = tab.applied_bounds?;
            if w > 1.0 && h > 1.0 {
                Some((w.round() as u32, h.round() as u32))
            } else {
                None
            }
        })
    }

    /// 更新标签的虚拟鼠标与动作状态气泡，或在 `release_control=true` 时完整结束本轮操控生命周期。
    pub fn update_agent_hud(
        &self,
        app: &AppHandle,
        req: ProjectPageAgentHudRequest,
    ) -> ProjectPageIpcResult<Value> {
        if req.release_control {
            let (hide_dispatches, notifies, state_changed) = {
                let Ok(mut guard) = self.inner.lock() else {
                    return ProjectPageIpcResult::err("页面预览状态锁异常");
                };
                let filter_id = req.tab_id.trim().to_string();
                let mut hide_dispatches = Vec::new();
                let mut notifies = Vec::new();
                let mut state_changed = false;
                for tab in guard.tabs.iter_mut() {
                    if !filter_id.is_empty() && tab.id != filter_id {
                        continue;
                    }
                    let (released, notify, hud_payload) = apply_release_control_to_tab(tab);
                    if released {
                        state_changed = true;
                    }
                    if let Some(n) = notify {
                        notifies.push(n);
                    }
                    if let Some(payload) = hud_payload {
                        hide_dispatches.push((tab.label.clone(), payload));
                    }
                }
                (hide_dispatches, notifies, state_changed)
            };
            for notify in notifies {
                notify.notify_waiters();
            }
            let applied = state_changed || !hide_dispatches.is_empty();
            for (label, payload) in hide_dispatches {
                dispatch_agent_hud_async(app, label, payload);
            }
            if state_changed {
                self.publish(app);
            }
            return ProjectPageIpcResult::ok(json!({ "applied": applied }));
        }

        let show_agent_hud = self.browser_settings.get().show_agent_hud;
        let touches_overlay = !matches!(req.overlay, OverlayPatch::Unchanged);
        if !show_agent_hud
            && req.active != Some(false)
            && !touches_overlay
            && !req.reset_submitting
        {
            return ProjectPageIpcResult::ok(json!({ "applied": false }));
        }

        let (applied, target, waiting_changed) = {
            let Ok(mut guard) = self.inner.lock() else {
                return ProjectPageIpcResult::err("页面预览状态锁异常");
            };
            let target_id = if req.tab_id.trim().is_empty() {
                guard.active_tab_id.clone()
            } else {
                req.tab_id.trim().to_string()
            };
            let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == target_id) else {
                return ProjectPageIpcResult::ok(json!({ "applied": false }));
            };
            let (applied, waiting_changed, payload) =
                apply_agent_hud_patch(tab, req, show_agent_hud);
            (applied, payload.map(|p| (tab.label.clone(), p)), waiting_changed)
        };
        if waiting_changed {
            self.publish(app);
        }
        if let Some((label, payload)) = target {
            dispatch_agent_hud_async(app, label, payload);
            return ProjectPageIpcResult::ok(json!({ "applied": true }));
        }
        ProjectPageIpcResult::ok(json!({ "applied": applied }))
    }

    /// 供 `browser_mcp` 在点击/输入/滚动/导航时直接驱动虚拟指针平滑过渡与气泡提示。
    pub fn push_agent_cursor(
        &self,
        app: &AppHandle,
        tab_id: &str,
        x: Option<f64>,
        y: Option<f64>,
        phase: &str,
        label: &str,
        pulse: bool,
    ) {
        let _ = self.update_agent_hud(
            app,
            ProjectPageAgentHudRequest {
                tab_id: tab_id.to_string(),
                active: Some(true),
                x,
                y,
                phase: Some(phase.to_string()),
                label: Some(label.to_string()),
                pulse,
                instant: false,
                release_control: false,
                overlay: OverlayPatch::Unchanged,
                is_dark: None,
                reset_submitting: false,
            },
        );
    }

    /// 将虚拟鼠标平滑移动到目标坐标并等待到位（含到达后的按压波纹），再由调用方派发真实 CDP 键鼠事件。
    ///
    /// 仅在已开启虚拟鼠标且标签页当前可见时等待过渡动画完成；关闭 HUD 或后台不可见标签页直接快速返回，
    /// 避免为不可见视图增加无谓延迟。
    pub async fn move_agent_cursor_and_wait(
        &self,
        wv: &tauri::Webview,
        target: AgentCursorMove<'_>,
    ) {
        if !self.browser_settings.get().show_agent_hud
            || !target.x.is_finite()
            || !target.y.is_finite()
        {
            return;
        }
        let payload = {
            let Ok(mut guard) = self.inner.lock() else {
                return;
            };
            let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == target.tab_id) else {
                return;
            };
            tab.agent_hud.active = true;
            tab.agent_hud.x = Some(target.x);
            tab.agent_hud.y = Some(target.y);
            tab.agent_hud.phase = target.phase.to_string();
            tab.agent_hud.label = target.label.to_string();
            if !tab.webview_created {
                return;
            }
            let visible = tab.applied_visible == Some(true);
            let mut p = tab.agent_hud.to_payload(target.pulse, !visible);
            if visible {
                p["waitForArrival"] = json!(true);
            }
            p
        };
        let expr = build_agent_hud_expr(&payload);
        let timeout_ms = if payload.get("waitForArrival").and_then(Value::as_bool) == Some(true) {
            800
        } else {
            250
        };
        let _ = webview2_cdp::eval_js_isolated(wv, &expr, timeout_ms).await;
    }

    /// 截图前立即隐藏 HUD、截完立即恢复，防止虚拟鼠标与思考气泡污染模型截图。
    pub async fn set_agent_hud_screenshot_hidden(&self, wv: &tauri::Webview, hidden: bool) {
        let expr = build_agent_hud_expr(&json!({ "screenshotHidden": hidden }));
        let _ = webview2_cdp::eval_js_isolated(wv, &expr, 300).await;
    }

    /// 将最新的浏览器运行时设置即时同步至所有已创建的内置标签页。
    pub fn apply_browser_settings(&self, app: &AppHandle, settings: &BrowserSettings) {
        let zoom = settings.zoom_factor();
        let allow_devtools = settings.allow_devtools;
        let hide_hud = !settings.show_agent_hud;
        let (labels, hud_hide_labels) = {
            let Ok(mut guard) = self.inner.lock() else {
                return;
            };
            let mut all_labels = Vec::new();
            let mut hide_labels = Vec::new();
            for tab in guard.tabs.iter_mut() {
                if tab.webview_created {
                    all_labels.push(tab.label.clone());
                    if hide_hud && tab.agent_hud.active {
                        tab.agent_hud.active = false;
                        tab.agent_hud.phase.clear();
                        tab.agent_hud.label.clear();
                        hide_labels.push(tab.label.clone());
                    }
                }
            }
            (all_labels, hide_labels)
        };
        for label in labels {
            if let Some(wv) = app.get_webview(&label) {
                let _ = wv.set_zoom(zoom);
                apply_webview2_devtools_to_webview(&wv, allow_devtools);
            }
        }
        for label in hud_hide_labels {
            dispatch_agent_hud_async(app, label, json!({ "active": false }));
        }
    }

    /// 通过 CDP 清理内置浏览器的 Cookie 与缓存（WebView2 共享同一 Profile，任一存活子视图即可）。
    pub async fn clear_browser_data(&self, app: &AppHandle) -> Result<(), String> {
        let label = {
            let Ok(guard) = self.inner.lock() else {
                return Err("页面预览状态锁异常".to_string());
            };
            guard
                .tabs
                .iter()
                .filter(|t| t.webview_created)
                .map(|t| t.label.clone())
                .find(|label| app.get_webview(label).is_some())
        };
        let Some(wv) = label.and_then(|label| app.get_webview(&label)) else {
            return Err("当前没有打开的内置网页标签，无法清理浏览数据".to_string());
        };
        webview2_cdp::call_cdp(&wv, "Network.clearBrowserCookies", json!({}), 3000)
            .await
            .map_err(|e| format!("清理浏览器 Cookie 失败：{e}"))?;
        webview2_cdp::call_cdp(&wv, "Network.clearBrowserCache", json!({}), 3000)
            .await
            .map_err(|e| format!("清理浏览器缓存失败：{e}"))?;
        Ok(())
    }

    // =========================================================================
    // 内部实现
    // =========================================================================

    fn create_tab(
        &self,
        app: &AppHandle,
        initial_url: Option<&str>,
        background: bool,
        opened_by_agent: bool,
        owner_session_id: &str,
    ) -> Result<String, String> {
        let tab_id = Uuid::new_v4().to_string();
        let label = format!("proj-page-{}", tab_id.replace('-', ""));

        let mut tab = TabRecord {
            id: tab_id.clone(),
            label: label.clone(),
            webview_created: false,
            first_paint_ready: false,
            applied_visible: None,
            applied_bounds: None,
            is_fullscreen: false,
            url: initial_url.unwrap_or("").to_string(),
            title: String::new(),
            favicon: String::new(),
            load_state: if initial_url.is_some() {
                "loading".to_string()
            } else {
                "idle".to_string()
            },
            is_loading: initial_url.is_some(),
            error_code: 0,
            error_description: String::new(),
            history: Vec::new(),
            history_index: -1,
            owner_session_id: owner_session_id.trim().to_string(),
            last_session_id: owner_session_id.trim().to_string(),
            opened_by_agent,
            agent_glow_dismissed: false,
            agent_busy: false,
            agent_paused: false,
            agent_control_depth: 0,
            agent_hud: AgentHudState::default(),
            console_logs: Arc::new(Mutex::new(VecDeque::new())),
            network_logs: Arc::new(Mutex::new(VecDeque::new())),
            dialog_policy: Arc::new(Mutex::new(DialogPolicy::Unspecified)),
            dialog_logs: Arc::new(Mutex::new(VecDeque::new())),
            req_seq: Arc::new(AtomicU64::new(0)),
            load_notify: Arc::new(Notify::new()),
            resume_notify: Arc::new(Notify::new()),
        };
        if let Some(u) = initial_url {
            tab.record_navigation(u);
        }

        if let Ok(mut guard) = self.inner.lock() {
            if !background || guard.active_tab_id.is_empty() {
                guard.active_tab_id = tab_id.clone();
            }
            guard.tabs.push(tab);
        }

        // 仅在有真实网址时才创建子 WebView2；空白标签不占 Win32 子窗口，彻底避免拦截主界面点击
        if let Some(url) = initial_url.filter(|u| !u.is_empty()) {
            let parsed = Url::parse(url).map_err(|e| format!("网址格式不正确：{e}"))?;
            self.spawn_child_webview(app, &tab_id, &label, parsed)?;
        }

        Ok(tab_id)
    }

    fn spawn_child_webview(
        &self,
        app: &AppHandle,
        tab_id: &str,
        label: &str,
        initial_url: Url,
    ) -> Result<(), String> {
        let main_window = app
            .get_window("main")
            .ok_or_else(|| "主窗口未就绪或已关闭".to_string())?;

        struct SpawnTabCtx {
            pos_x: f64,
            pos_y: f64,
            width: f64,
            height: f64,
            visible: bool,
            console_logs: Arc<Mutex<VecDeque<ConsoleLogEntry>>>,
            network_logs: Arc<Mutex<VecDeque<NetworkLogEntry>>>,
            dialog_policy: Arc<Mutex<DialogPolicy>>,
            dialog_logs: Arc<Mutex<VecDeque<DialogLogEntry>>>,
            req_seq: Arc<AtomicU64>,
        }

        let spawn_ctx = self
            .inner
            .lock()
            .ok()
            .and_then(|g| {
                let is_active = g.active_tab_id == tab_id;
                let tab = g.tabs.iter().find(|t| t.id == tab_id)?;
                let (x, y, w, h, vis) = g
                    .layout
                    .as_ref()
                    .map(|l| {
                        if is_active && l.visible && l.width > 1.0 && l.height > 1.0 && !tab.url.is_empty() {
                            (l.x, l.y, l.width, l.height, true)
                        } else {
                            (-10000.0, -10000.0, 1.0, 1.0, false)
                        }
                    })
                    .unwrap_or((-10000.0, -10000.0, 1.0, 1.0, false));
                Some(SpawnTabCtx {
                    pos_x: x,
                    pos_y: y,
                    width: w,
                    height: h,
                    visible: vis,
                    console_logs: Arc::clone(&tab.console_logs),
                    network_logs: Arc::clone(&tab.network_logs),
                    dialog_policy: Arc::clone(&tab.dialog_policy),
                    dialog_logs: Arc::clone(&tab.dialog_logs),
                    req_seq: Arc::clone(&tab.req_seq),
                })
            })
            .ok_or_else(|| "网页标签已关闭，请重新打开".to_string())?;
        let SpawnTabCtx {
            pos_x,
            pos_y,
            width,
            height,
            visible,
            console_logs,
            network_logs,
            dialog_policy,
            dialog_logs,
            req_seq,
        } = spawn_ctx;

        let inner_for_load = Arc::clone(&self.inner);
        let settings_for_load = Arc::clone(&self.browser_settings);
        let tab_id_for_load = tab_id.to_string();
        let app_for_load = app.clone();

        let inner_for_title = Arc::clone(&self.inner);
        let tab_id_for_title = tab_id.to_string();
        let app_for_title = app.clone();

        let inner_for_new_win = Arc::clone(&self.inner);
        let settings_for_new_win = Arc::clone(&self.browser_settings);
        let app_for_new_win = app.clone();
        let (theme_mode, dark_theme, ua_sanitization, cached_base) = self
            .inner
            .lock()
            .map(|g| {
                let base = g.default_ua.lock().ok().and_then(|u| u.clone());
                (g.theme_mode.clone(), g.dark_theme, g.ua_sanitization, base)
            })
            .unwrap_or_else(|_| ("system".to_string(), false, false, None));
        let target_ua = resolve_target_user_agent(cached_base.as_deref(), ua_sanitization);
        let runtime_settings = self.browser_settings.get();

        // 首跳请求之前就写入 User-Agent 与代理设置，确保首次导航及 navigator.userAgent 立即命中目标配置。
        let mut builder = WebviewBuilder::new(label, WebviewUrl::External(initial_url))
            .user_agent(&target_ua)
            .background_color(tab_bg_color(dark_theme));
        if let Some(proxy) = runtime_settings.parsed_proxy_url() {
            builder = builder.proxy_url(proxy);
        }
        let inner_for_nav = Arc::clone(&self.inner);
        let settings_for_nav = Arc::clone(&self.browser_settings);
        let tab_id_for_nav = tab_id.to_string();
        let builder = builder
            .on_navigation(move |url| {
                let scheme = url.scheme();
                if matches!(scheme, "about") {
                    return true;
                }
                if !matches!(scheme, "http" | "https") {
                    return false;
                }
                // 自动化操控期间的导航（含重定向、点击跳转、脚本跳转）受安全边界约束；用户手动导航不受限。
                let agent_controlled = inner_for_nav
                    .lock()
                    .map(|g| {
                        g.tabs
                            .iter()
                            .find(|t| t.id == tab_id_for_nav)
                            .map(|t| t.agent_busy)
                            .unwrap_or(false)
                    })
                    .unwrap_or(false);
                if !agent_controlled {
                    return true;
                }
                settings_for_nav
                    .get()
                    .validate_automation_url(url.as_str())
                    .is_ok()
            })
            .on_page_load(move |_wv, payload| {
                let url_str = payload.url().to_string();
                let is_http = url_str.starts_with("http://") || url_str.starts_with("https://");
                let mut notify_load: Option<Arc<Notify>> = None;
                let mut hud_restore: Option<(String, Value)> = None;
                let changed = {
                    let Ok(mut guard) = inner_for_load.lock() else {
                        return;
                    };
                    let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == tab_id_for_load) else {
                        return;
                    };
                    match payload.event() {
                        PageLoadEvent::Started => {
                            if is_http {
                                tab.url = url_str.clone();
                                tab.record_navigation(&url_str);
                                tab.is_loading = true;
                                tab.load_state = "loading".to_string();
                                tab.error_code = 0;
                                tab.error_description.clear();
                                true
                            } else {
                                false
                            }
                        }
                        PageLoadEvent::Finished => {
                            if is_http {
                                tab.url = url_str.clone();
                                tab.record_navigation(&url_str);
                                if tab.favicon.is_empty() {
                                    if let Ok(u) = Url::parse(&url_str) {
                                        if let Some(host) = u.host_str() {
                                            let port_part = u
                                                .port()
                                                .map(|p| format!(":{p}"))
                                                .unwrap_or_default();
                                            tab.favicon = format!(
                                                "{}://{}{}/favicon.ico",
                                                u.scheme(),
                                                host,
                                                port_part
                                            );
                                        }
                                    }
                                }
                                tab.is_loading = false;
                                tab.load_state = "loaded".to_string();
                                tab.first_paint_ready = true;
                                notify_load = Some(Arc::clone(&tab.load_notify));
                                if tab.agent_hud.active || tab.agent_hud.overlay.is_some() {
                                    hud_restore = Some((
                                        tab.label.clone(),
                                        tab.agent_hud.to_payload(false, true),
                                    ));
                                }
                                true
                            } else {
                                false
                            }
                        }
                    }
                };
                if let Some(n) = notify_load {
                    n.notify_waiters();
                }
                if let Some((label, hud_payload)) = hud_restore {
                    dispatch_agent_hud_async(&app_for_load, label, hud_payload);
                }
                if matches!(payload.event(), PageLoadEvent::Finished) {
                    let finished_info = inner_for_load.lock().ok().and_then(|guard| {
                        guard
                            .tabs
                            .iter()
                            .find(|t| t.id == tab_id_for_load)
                            .map(|tab| (tab.label.clone(), guard.theme_mode.clone()))
                    });
                    if let Some((tab_label, mode)) = finished_info {
                        dispatch_emulated_color_scheme_async(
                            &app_for_load,
                            tab_label.clone(),
                            mode,
                        );
                        if is_http {
                            fetch_tab_favicon_async(
                                &app_for_load,
                                &inner_for_load,
                                tab_id_for_load.clone(),
                                tab_label,
                            );
                        }
                    }
                    let mgr = ProjectPageManager {
                        inner: Arc::clone(&inner_for_load),
                        browser_settings: Arc::clone(&settings_for_load),
                    };
                    mgr.apply_layout(&app_for_load);
                }
                if changed {
                    publish_state(&inner_for_load, &app_for_load);
                }
            })
            .on_document_title_changed(move |_wv, title| {
                let changed = {
                    let Ok(mut guard) = inner_for_title.lock() else {
                        return;
                    };
                    let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == tab_id_for_title) else {
                        return;
                    };
                    if tab.url.is_empty() || tab.title == title {
                        false
                    } else {
                        tab.title = title;
                        true
                    }
                };
                if changed {
                    publish_state(&inner_for_title, &app_for_title);
                }
            })
            .on_new_window(move |url, _features| {
                let target = url.to_string();
                if target.starts_with("http://") || target.starts_with("https://") {
                    if settings_for_new_win.get().new_window_behavior == "external" {
                        let _ = app_for_new_win.opener().open_url(&target, None::<&str>);
                    } else {
                        let mgr = ProjectPageManager {
                            inner: Arc::clone(&inner_for_new_win),
                            browser_settings: Arc::clone(&settings_for_new_win),
                        };
                        let app_clone = app_for_new_win.clone();
                        tauri::async_runtime::spawn(async move {
                            if mgr.create_tab(&app_clone, Some(&target), false, false, "").is_ok() {
                                mgr.apply_layout(&app_clone);
                                mgr.publish(&app_clone);
                            }
                        });
                    }
                }
                NewWindowResponse::Deny
            });

        let wv = main_window
            .add_child(
                builder,
                LogicalPosition::new(pos_x, pos_y),
                LogicalSize::new(width, height),
            )
            .map_err(|e| format!("创建内置网页视图失败：{e}"))?;

        // 首次创建先保持隐藏，待首屏文档加载完成（或慢网超时兜底）再显露，避免 WebView2 初始白闪。
        let _ = wv.hide();
        let _ = wv.set_zoom(runtime_settings.zoom_factor());
        apply_webview2_user_agent_to_webview(&wv, &target_ua);
        apply_webview2_devtools_to_webview(&wv, runtime_settings.allow_devtools);
        apply_webview2_color_scheme_to_webview(&wv, &theme_mode);
        dispatch_emulated_color_scheme_async(app, label.to_string(), theme_mode);
        attach_fullscreen_handler(
            &wv,
            Arc::clone(&self.inner),
            tab_id.to_string(),
            label.to_string(),
            app.clone(),
        );
        {
            let inner_timeout = Arc::clone(&self.inner);
            let settings_timeout = Arc::clone(&self.browser_settings);
            let app_timeout = app.clone();
            let tid_timeout = tab_id.to_string();
            tauri::async_runtime::spawn(async move {
                tokio::time::sleep(Duration::from_millis(1200)).await;
                let needs_reveal = inner_timeout
                    .lock()
                    .ok()
                    .and_then(|mut guard| {
                        guard.tabs.iter_mut().find(|t| t.id == tid_timeout).map(|t| {
                            if !t.first_paint_ready {
                                t.first_paint_ready = true;
                                true
                            } else {
                                false
                            }
                        })
                    })
                    .unwrap_or(false);
                if needs_reveal {
                    let mgr = ProjectPageManager {
                        inner: inner_timeout,
                        browser_settings: settings_timeout,
                    };
                    mgr.apply_layout(&app_timeout);
                }
            });
        }

        // 挂载 CDP 控制台与网络监听，供 browser_console / browser_network 实时读取
        webview2_cdp::attach_event_listeners(&wv, console_logs, network_logs, req_seq);

        // 挂载顶层 SourceChanged 监听，实时同步 SPA history.pushState / replaceState 路由变化
        let inner_for_source = Arc::clone(&self.inner);
        let tab_id_for_source = tab_id.to_string();
        let app_for_source = app.clone();
        webview2_cdp::attach_source_changed_listener(&wv, move |url| {
            let changed = {
                let Ok(mut guard) = inner_for_source.lock() else {
                    return;
                };
                let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == tab_id_for_source) else {
                    return;
                };
                tab.sync_spa_url(&url)
            };
            if changed {
                publish_state(&inner_for_source, &app_for_source);
            }
        });

        // 挂载悬浮互动卡 CDP 隔离世界回调：用户点击完成 / 选择 / 批准后透传给宿主前端提交决策
        let inner_for_hud = Arc::clone(&self.inner);
        let tab_id_for_hud = tab_id.to_string();
        let app_for_hud = app.clone();
        webview2_cdp::attach_hud_binding_handler(&wv, move |raw_payload| {
            let Ok(parsed) = serde_json::from_str::<Value>(&raw_payload) else {
                return;
            };
            let generation = inner_for_hud
                .lock()
                .map(|g| g.generation)
                .unwrap_or(0);
            let _ = app_for_hud.emit(
                "project-page:event",
                json!({
                    "type": "hud-action",
                    "generation": generation,
                    "tabId": tab_id_for_hud,
                    "payload": parsed,
                }),
            );
        });

        // 挂载 CDP 页面弹窗监听：仅在 agent 控制期间按策略接管并记录，平时保留默认弹窗
        let inner_for_dialog = Arc::clone(&self.inner);
        let tab_id_for_dialog = tab_id.to_string();
        webview2_cdp::attach_dialog_handler(&wv, dialog_policy, dialog_logs, move || {
            inner_for_dialog
                .lock()
                .ok()
                .and_then(|g| {
                    g.tabs
                        .iter()
                        .find(|t| t.id == tab_id_for_dialog)
                        .map(|t| (t.agent_control_depth, t.agent_busy))
                })
                .unwrap_or((0, false))
        });

        // 拦截默认右键菜单，弹出与 Electron 对齐的「分析 / 后退 / 前进 / 重新加载」原生菜单
        let inner_for_ctx = Arc::clone(&self.inner);
        let tab_id_for_ctx = tab_id.to_string();
        let app_for_ctx = app.clone();
        webview2_cdp::attach_context_menu_handler(&wv, move |selection| {
            let menu_info = {
                let Ok(mut guard) = inner_for_ctx.lock() else {
                    return;
                };
                guard.pending_ctx_selection = selection.clone();
                let Some(tab) = guard.tabs.iter().find(|t| t.id == tab_id_for_ctx) else {
                    return;
                };
                let dto = tab.to_dto();
                let labels = guard.menu_labels.clone();
                (dto.can_go_back, dto.can_go_forward, !tab.url.is_empty(), labels)
            };
            let (can_back, can_forward, has_url, labels) = menu_info;
            let has_sel = !selection.trim().is_empty();
            let analyze_label = if has_sel {
                if labels.show_with_agent_with_selection.is_empty() {
                    "分析选中文本与页面".to_string()
                } else {
                    labels.show_with_agent_with_selection
                }
            } else if labels.show_with_agent.is_empty() {
                "分析".to_string()
            } else {
                labels.show_with_agent
            };
            let back_label = if labels.back.is_empty() { "后退".to_string() } else { labels.back };
            let forward_label = if labels.forward.is_empty() { "前进".to_string() } else { labels.forward };
            let reload_label = if labels.reload.is_empty() { "重新加载".to_string() } else { labels.reload };
            let app_ui = app_for_ctx.clone();
            let tid = tab_id_for_ctx.clone();
            let _ = app_for_ctx.run_on_main_thread(move || {
                let Some(main_win) = app_ui.get_window("main") else {
                    return;
                };
                let Ok(item_analyze) = MenuItem::with_id(
                    &app_ui,
                    format!("projpage-ctx:{tid}|show-with-agent"),
                    &analyze_label,
                    has_url,
                    None::<&str>,
                ) else { return; };
                let Ok(sep) = PredefinedMenuItem::separator(&app_ui) else { return; };
                let Ok(item_back) = MenuItem::with_id(
                    &app_ui,
                    format!("projpage-ctx:{tid}|back"),
                    &back_label,
                    can_back,
                    None::<&str>,
                ) else { return; };
                let Ok(item_forward) = MenuItem::with_id(
                    &app_ui,
                    format!("projpage-ctx:{tid}|forward"),
                    &forward_label,
                    can_forward,
                    None::<&str>,
                ) else { return; };
                let Ok(item_reload) = MenuItem::with_id(
                    &app_ui,
                    format!("projpage-ctx:{tid}|reload"),
                    &reload_label,
                    has_url,
                    None::<&str>,
                ) else { return; };
                let items: Vec<&dyn tauri::menu::IsMenuItem<tauri::Wry>> = vec![
                    &item_analyze,
                    &sep,
                    &item_back,
                    &item_forward,
                    &item_reload,
                ];
                if let Ok(menu) = Menu::with_items(&app_ui, &items) {
                    let _ = main_win.popup_menu(&menu);
                }
            });
        });

        let _ = visible;
        if let Ok(mut guard) = self.inner.lock() {
            if let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == tab_id) {
                tab.webview_created = true;
                tab.applied_visible = Some(false);
                tab.applied_bounds = Some((pos_x, pos_y, width, height));
            }
        }
        Ok(())
    }

    fn navigate_tab(&self, app: &AppHandle, tab_id: &str, url: &str) -> Result<(), String> {
        let parsed = Url::parse(url).map_err(|e| format!("网址格式不正确：{e}"))?;
        let (label, already_created) = {
            let Ok(mut guard) = self.inner.lock() else {
                return Err("页面预览状态锁异常".to_string());
            };
            let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == tab_id) else {
                return Err("网页标签已关闭，请重新打开".to_string());
            };
            tab.url = url.to_string();
            tab.favicon.clear();
            tab.is_loading = true;
            tab.load_state = "loading".to_string();
            tab.error_code = 0;
            tab.error_description.clear();
            tab.record_navigation(url);
            (tab.label.clone(), tab.webview_created)
        };

        if !already_created {
            self.spawn_child_webview(app, tab_id, &label, parsed)?;
        } else if let Some(wv) = app.get_webview(&label) {
            self.apply_layout(app);
            wv.navigate(parsed)
                .map_err(|e| format!("网页导航失败：{e}"))?;
        }
        Ok(())
    }

    fn apply_layout(&self, app: &AppHandle) {
        let (bounds, plan) = {
            let Ok(mut guard) = self.inner.lock() else {
                return;
            };
            let layout = guard.layout.clone().unwrap_or(LayoutState {
                visible: false,
                x: 0.0,
                y: 0.0,
                width: 0.0,
                height: 0.0,
            });
            let bounds = (layout.x, layout.y, layout.width, layout.height);
            let visible_id = resolve_visible_tab_id(&guard).map(str::to_string);
            let plan = plan_tab_layout(&mut guard.tabs, visible_id.as_deref(), bounds);
            (bounds, plan)
        };

        let mut applied: Vec<(String, bool, Option<(f64, f64, f64, f64)>)> = Vec::new();
        for action in plan.actions {
            match action {
                TabLayoutAction::Show {
                    id,
                    label,
                    position,
                    size,
                    already_shown,
                } => {
                    let Some(wv) = app.get_webview(&label) else {
                        continue;
                    };
                    if let Some((x, y)) = position {
                        let _ = wv.set_position(LogicalPosition::new(x, y));
                    }
                    if let Some((w, h)) = size {
                        let _ = wv.set_size(LogicalSize::new(w, h));
                    }
                    if !already_shown {
                        let _ = wv.show();
                    }
                    applied.push((id, true, Some(bounds)));
                }
                TabLayoutAction::Hide {
                    id,
                    label,
                    already_hidden,
                    exit_dom_fullscreen,
                } => {
                    let Some(wv) = app.get_webview(&label) else {
                        continue;
                    };
                    if exit_dom_fullscreen {
                        release_dom_fullscreen(&wv);
                    }
                    // 仅隐藏子 WebView2，不缩到 1x1 也不移出屏外：保留原有合成表面与排版，
                    // 避免恢复显示时重新分配 DirectComposition 表面并重排导致白闪。
                    if !already_hidden {
                        let _ = wv.hide();
                    }
                    applied.push((id, false, None));
                }
            }
        }

        if !applied.is_empty() {
            if let Ok(mut guard) = self.inner.lock() {
                for (tab_id, visible, bounds) in applied {
                    let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == tab_id) else {
                        continue;
                    };
                    tab.applied_visible = Some(visible);
                    if bounds.is_some() {
                        tab.applied_bounds = bounds;
                    }
                }
            }
        }
        if plan.exit_main_fullscreen {
            exit_main_window_fullscreen(app);
        }
    }

    fn open_bookmarks_overlay(
        &self,
        app: &AppHandle,
        anchor: Option<&BookmarksAnchorDto>,
        bookmarks: Vec<BookmarkItemDto>,
        labels: BookmarksLabelsDto,
        is_dark: bool,
    ) -> Result<(), String> {
        let Some(main_window) = app.get_window("main") else {
            return Err("主窗口未就绪或已关闭".to_string());
        };
        let scale = main_window.scale_factor().unwrap_or(1.0).max(0.5);
        let logical_win = main_window
            .inner_size()
            .map(|s| s.to_logical::<f64>(scale))
            .unwrap_or_else(|_| LogicalSize::new(1280.0, 800.0));
        let (x, y, width, height) = compute_bookmarks_overlay_bounds(
            anchor,
            bookmarks.len(),
            logical_win.width,
            logical_win.height,
        );
        let html = render_bookmarks_overlay_html(&bookmarks, &labels, is_dark);
        let rev = {
            let Ok(mut guard) = self.inner.lock() else {
                return Err("页面预览状态锁异常".to_string());
            };
            guard.bookmarks_open = true;
            guard.bookmarks_rev += 1;
            guard.bookmarks_html = html;
            guard.bookmarks_rev
        };
        let panel_url = build_bookmarks_panel_url(rev)?;
        let bg_color = if is_dark {
            tauri::window::Color(30, 30, 34, 255)
        } else {
            tauri::window::Color(255, 255, 255, 255)
        };

        if let Some(existing) = app.get_webview(BOOKMARKS_OVERLAY_LABEL) {
            let _ = existing.set_background_color(Some(bg_color));
            let _ = existing.set_position(LogicalPosition::new(x, y));
            let _ = existing.set_size(LogicalSize::new(width, height));
            if existing.navigate(panel_url.clone()).is_ok() {
                let _ = existing.show();
                return Ok(());
            }
            // 若旧句柄已失效，彻底关闭后重建，避免卡死在半销毁态。
            let _ = existing.close();
        }

        let inner_for_nav = Arc::clone(&self.inner);
        let app_for_nav = app.clone();

        let builder = WebviewBuilder::new(BOOKMARKS_OVERLAY_LABEL, WebviewUrl::External(panel_url))
            .background_color(bg_color)
            .on_navigation(move |url| {
                if let Some((action, target_url)) = parse_bookmarks_navigation(url) {
                    let generation = inner_for_nav
                        .lock()
                        .map(|g| g.generation)
                        .unwrap_or(0);
                    let mut event = json!({
                        "type": "bookmarks-action",
                        "generation": generation,
                        "action": action,
                    });
                    if let Some(u) = target_url {
                        event["url"] = Value::String(u);
                    }
                    let _ = app_for_nav.emit_to("main", "project-page:event", event);
                    return false;
                }
                is_bookmarks_panel_url(url)
            });

        let wv = main_window
            .add_child(
                builder,
                LogicalPosition::new(x, y),
                LogicalSize::new(width, height),
            )
            .map_err(|e| format!("创建书签浮层视图失败：{e}"))?;
        // 背景色已通过 WebviewBuilder::background_color 预置，直接显露即可；
        // 不再 add_child 后 hide 等 PageLoadEvent::Finished，彻底消除竞态卡死与远程图标阻塞。
        let _ = wv.show();
        Ok(())
    }

    fn hide_bookmarks_overlay(&self, app: &AppHandle) {
        if let Ok(mut guard) = self.inner.lock() {
            guard.bookmarks_open = false;
        }
        if let Some(wv) = app.get_webview(BOOKMARKS_OVERLAY_LABEL) {
            let _ = wv.hide();
        }
    }

    fn destroy_bookmarks_overlay(&self, app: &AppHandle) {
        if let Ok(mut guard) = self.inner.lock() {
            guard.bookmarks_open = false;
        }
        if let Some(wv) = app.get_webview(BOOKMARKS_OVERLAY_LABEL) {
            let _ = wv.close();
        }
    }

    fn publish(&self, app: &AppHandle) -> ProjectPageStateDto {
        publish_state(&self.inner, app)
    }
}

fn build_agent_hud_expr(payload: &Value) -> String {
    let serialized = serde_json::to_string(payload)
        .unwrap_or_else(|_| "{}".to_string())
        .replace('\u{2028}', "\\u2028")
        .replace('\u{2029}', "\\u2029");
    // 隐藏、截图切换或复位提交态无需重注入整份脚本（但携带非空悬浮互动卡时必须确保脚本已挂载）。
    let has_overlay = matches!(payload.get("overlay"), Some(v) if !v.is_null());
    let is_lightweight_toggle = (payload.get("active").and_then(Value::as_bool) == Some(false) && !has_overlay)
        || payload.get("screenshotHidden").is_some()
        || payload.get("resetSubmitting").and_then(Value::as_bool) == Some(true);
    if is_lightweight_toggle {
        return format!("if(globalThis.__lx_agent_hud_api__){{globalThis.__lx_agent_hud_api__.update({serialized});}}");
    }
    format!("({SCRIPT_AGENT_HUD})({serialized})")
}

fn dispatch_agent_hud_async(app: &AppHandle, label: String, payload: Value) {
    let Some(wv) = app.get_webview(&label) else {
        return;
    };
    let expr = build_agent_hud_expr(&payload);
    tauri::async_runtime::spawn(async move {
        let _ = webview2_cdp::eval_js_isolated(&wv, &expr, 300).await;
    });
}

/// 将一次非 `release_control` 的 HUD 更新请求应用到单个标签页。
///
/// 返回 `(applied, waiting_changed, payload)`：
/// - `applied`: 是否命中有效变更（被早退短路时为 `false`）；
/// - `waiting_changed`: `overlay` 存在性是否发生翻转（决定是否向前端广播状态变更）；
/// - `payload`: 当 `tab.webview_created` 时待下发到隔离世界的 JSON 载荷。
fn apply_agent_hud_patch(
    tab: &mut TabRecord,
    req: ProjectPageAgentHudRequest,
    show_agent_hud: bool,
) -> (bool, bool, Option<Value>) {
    let touches_overlay = !matches!(req.overlay, OverlayPatch::Unchanged);
    let had_waiting = tab.agent_hud.overlay.is_some();
    if req.active == Some(false)
        && !tab.agent_hud.active
        && !had_waiting
        && !touches_overlay
        && !req.reset_submitting
    {
        return (false, false, None);
    }
    if let Some(active) = req.active {
        tab.agent_hud.active = active;
        if !active {
            tab.agent_hud.phase.clear();
            tab.agent_hud.label.clear();
        }
    }
    if let (Some(x), Some(y)) = (req.x, req.y) {
        if x.is_finite() && y.is_finite() {
            tab.agent_hud.x = Some(x);
            tab.agent_hud.y = Some(y);
        }
    }
    if let Some(phase) = req.phase {
        tab.agent_hud.phase = phase;
    }
    if let Some(label) = req.label {
        tab.agent_hud.label = label;
    }
    match req.overlay {
        OverlayPatch::Unchanged => {}
        OverlayPatch::Clear => {
            tab.agent_hud.overlay = None;
            if tab.agent_hud.phase == "waiting_user" {
                tab.agent_hud.phase.clear();
            }
            if !show_agent_hud && req.active.is_none() {
                tab.agent_hud.active = false;
            }
        }
        OverlayPatch::Set(overlay) => {
            tab.agent_hud.overlay = Some(overlay);
            tab.agent_hud.active = true;
        }
    }
    if let Some(is_dark) = req.is_dark {
        tab.agent_hud.is_dark = Some(is_dark);
    }
    let waiting_changed = had_waiting != tab.agent_hud.overlay.is_some();
    if !tab.webview_created {
        return (waiting_changed, waiting_changed, None);
    }
    let mut payload = if tab.agent_hud.active || tab.agent_hud.overlay.is_some() {
        tab.agent_hud.to_payload(req.pulse, req.instant)
    } else {
        json!({ "active": false, "overlay": null })
    };
    if req.reset_submitting {
        payload["resetSubmitting"] = json!(true);
    }
    (true, waiting_changed, Some(payload))
}

/// 将 `release_control` 应用到单个标签页：释放独占控制锁与非等待态虚拟鼠标，但绝不销毁待决悬浮互动卡。
///
/// 浮卡归属前端权威待决卡片（由 `overlay: null` 唯一置空），因此即使某路 `release_control` 未带 `tabId`，
/// 也不会跨会话或在挂起窗口误清正在等待用户操作的悬浮卡。
fn apply_release_control_to_tab(tab: &mut TabRecord) -> (bool, Option<Arc<Notify>>, Option<Value>) {
    let (released, notify) = release_tab_control(tab);
    if tab.agent_hud.overlay.is_some() {
        // 仍有待决浮卡：保留 overlay 与 waiting 展示，不发隐藏指令，仅清掉多余的光标文案。
        tab.agent_hud.label.clear();
        return (released, notify, None);
    }
    let hud_payload = if tab.agent_hud.active {
        tab.agent_hud.active = false;
        tab.agent_hud.phase.clear();
        tab.agent_hud.label.clear();
        if tab.webview_created {
            Some(json!({ "active": false }))
        } else {
            None
        }
    } else {
        None
    };
    (released, notify, hud_payload)
}

/// 导航目标标签页选择所需的最小只读快照。
#[derive(Debug, Clone, PartialEq, Eq)]
struct NavigateTabCandidate<'a> {
    id: &'a str,
    owner_session_id: &'a str,
    last_session_id: &'a str,
    url: &'a str,
    load_state: &'a str,
}

/// 导航目标标签页决策结果（对应 `browser_navigate(newTab=false)` 且未指定 `tabId`）。
#[derive(Debug, Clone, PartialEq, Eq)]
enum NavigateTabDecision {
    /// 复用本会话已有归属标签页（不再要求 URL 全等），必要时激活。
    ReuseOwned { id: String, activate: bool },
    /// 认领无主标签页（本会话亲和旧页，或空白/同 URL 无主页）并绑定到本会话，必要时激活。
    ClaimUnowned { id: String, activate: bool },
    /// 新建归属当前会话的标签页（保护用户正在浏览的非空无主页不被覆盖）。
    CreateNew,
}

/// 纯函数：为 `browser_navigate(newTab=false)` 且未指定 `tabId` 时决定目标标签页。
///
/// 判据顺序：
/// - 带 `session_id` 时：
///   1. `active` 且属于本会话 → 直接复用（含登录跳转、OAuth 回调页继续导航等 URL 变化场景）；
///   2. 本会话中 URL 相同的标签页 → 复用并激活；
///   3. 本会话任意已归属标签页（按创建时间倒序优先最近一张）→ 复用并激活；
///   4. 本会话尚无独占归属页时，若存在无主且 `last_session_id == session_id` 的亲和旧页（优先 `active` → 同 URL → 最近一张）→ 重新认领复用；
///   5. 若 `active` 无主且为空白页或同 URL → 认领复用；
///   6. 其余 → 新建，避免首次导航覆盖用户正在看的第三方页面。
/// - 无 `session_id`（外部 MCP 客户端直调）时：保留同 URL / 空闲无主页复用，否则新建。
fn decide_navigate_target_tab(
    tabs: &[NavigateTabCandidate<'_>],
    active_id: &str,
    target_url: &str,
    session_id: &str,
) -> NavigateTabDecision {
    if !session_id.is_empty() {
        if let Some(t) = tabs
            .iter()
            .find(|t| t.id == active_id && t.owner_session_id == session_id)
        {
            return NavigateTabDecision::ReuseOwned {
                id: t.id.to_string(),
                activate: false,
            };
        }
        if let Some(t) = tabs
            .iter()
            .rev()
            .find(|t| t.owner_session_id == session_id && t.url == target_url)
        {
            return NavigateTabDecision::ReuseOwned {
                id: t.id.to_string(),
                activate: true,
            };
        }
        if let Some(t) = tabs.iter().rev().find(|t| t.owner_session_id == session_id) {
            return NavigateTabDecision::ReuseOwned {
                id: t.id.to_string(),
                activate: true,
            };
        }
        // 本会话已释放独占锁后（如面板重开或同会话续聊）：若旧页当前仍无主，按亲和记忆优先重新认领。
        if let Some(t) = tabs.iter().find(|t| {
            t.id == active_id && t.owner_session_id.is_empty() && t.last_session_id == session_id
        }) {
            return NavigateTabDecision::ClaimUnowned {
                id: t.id.to_string(),
                activate: false,
            };
        }
        if let Some(t) = tabs.iter().rev().find(|t| {
            t.owner_session_id.is_empty()
                && t.last_session_id == session_id
                && t.url == target_url
        }) {
            return NavigateTabDecision::ClaimUnowned {
                id: t.id.to_string(),
                activate: true,
            };
        }
        if let Some(t) = tabs
            .iter()
            .rev()
            .find(|t| t.owner_session_id.is_empty() && t.last_session_id == session_id)
        {
            return NavigateTabDecision::ClaimUnowned {
                id: t.id.to_string(),
                activate: true,
            };
        }
        if let Some(t) = tabs.iter().find(|t| {
            t.id == active_id
                && t.owner_session_id.is_empty()
                && (t.url.is_empty() || t.url == target_url)
        }) {
            return NavigateTabDecision::ClaimUnowned {
                id: t.id.to_string(),
                activate: false,
            };
        }
        return NavigateTabDecision::CreateNew;
    }

    if let Some(t) = tabs
        .iter()
        .find(|t| t.owner_session_id.is_empty() && t.url == target_url)
    {
        return NavigateTabDecision::ClaimUnowned {
            id: t.id.to_string(),
            activate: t.id != active_id,
        };
    }
    if let Some(t) = tabs
        .iter()
        .find(|t| t.owner_session_id.is_empty() && t.url.is_empty() && t.load_state == "idle")
    {
        return NavigateTabDecision::ClaimUnowned {
            id: t.id.to_string(),
            activate: t.id != active_id,
        };
    }
    NavigateTabDecision::CreateNew
}

/// 默认标签页选择所需的最小只读快照：只看「哪个是 active」与「归属于谁」。
#[derive(Debug, Clone, PartialEq, Eq)]
struct TabSelectCandidate<'a> {
    id: &'a str,
    owner_session_id: &'a str,
}

/// 会话自动化默认标签页决策结果。
#[derive(Debug, Clone, PartialEq, Eq)]
enum DefaultTabDecision {
    ReuseOwned(String),
    ClaimUnowned(String),
    CreateNew { background: bool },
}

/// 纯函数：为带 `session_id` 的工具调用决定默认标签页。
///
/// 判据顺序：
/// 1. `active` 且属于本会话 → 复用；
/// 2. 任意一个属于本会话的标签页 → 复用；
/// 3. `active` 且无主（不要求 url 为空）→ 认领；
/// 4. 其余 → 后台新建，避免抢占用户正在查看的页面。
///
/// 说明：`resolve_open_target_for_automation` 是「打开新网址」语义（要求空白页或同 URL 才复用），
/// 不能照搬到此处「认领正在查看的页面」；空 `session_id` 老分支则保留在调用方独立处理。
fn decide_session_default_tab(
    tabs: &[TabSelectCandidate<'_>],
    active_id: &str,
    session_id: &str,
) -> DefaultTabDecision {
    if let Some(t) = tabs
        .iter()
        .find(|t| t.id == active_id && t.owner_session_id == session_id)
    {
        return DefaultTabDecision::ReuseOwned(t.id.to_string());
    }
    if let Some(t) = tabs.iter().find(|t| t.owner_session_id == session_id) {
        return DefaultTabDecision::ReuseOwned(t.id.to_string());
    }
    if let Some(t) = tabs
        .iter()
        .find(|t| t.id == active_id && t.owner_session_id.is_empty())
    {
        return DefaultTabDecision::ClaimUnowned(t.id.to_string());
    }
    DefaultTabDecision::CreateNew { background: true }
}

/// 释放标签页上的本轮自动化控制状态与会话归属。
///
/// `owner_session_id` 生命周期：
/// - 置位：认领无主标签页，或本会话新建自动化标签页；
/// - 清除：执行终态（`EXECUTION_COMPLETED/FAILED/CANCELLED`）及新执行开始（`EXECUTION_STARTED`）
///   由前端 `browserAgentHud.ts` 的 `releaseControl` 触发 `update_agent_hud(release_control=true)` 统一清零；
/// - 清不掉的影响：若某次终态通知未送达，归属最多残留至下一次执行开始再次触发 `release_control`，
///   或用户关闭该标签页后自然销毁。
fn release_tab_control(tab: &mut TabRecord) -> (bool, Option<Arc<Notify>>) {
    let had_control = tab.opened_by_agent
        || tab.agent_glow_dismissed
        || tab.agent_busy
        || tab.agent_paused
        || tab.agent_control_depth > 0
        || !tab.owner_session_id.is_empty();
    if !had_control {
        return (false, None);
    }
    if !tab.owner_session_id.is_empty() {
        tab.last_session_id = tab.owner_session_id.clone();
    }
    tab.owner_session_id.clear();
    tab.opened_by_agent = false;
    tab.agent_glow_dismissed = false;
    tab.agent_busy = false;
    tab.agent_control_depth = 0;
    let notify = if tab.agent_paused {
        tab.agent_paused = false;
        Some(Arc::clone(&tab.resume_notify))
    } else {
        None
    };
    (true, notify)
}

fn assert_tab_session(tab: &TabRecord, session_id: &str) -> Result<(), String> {
    if !tab.owner_session_id.is_empty() && session_id.is_empty() {
        return Err(format!(
            "会话隔离拒绝：标签页 {} 当前归属会话 {}，未携带 sessionId 的调用无权操作。请移除参数中的 tabId（宿主将自动选择可用标签页），或关闭该标签页后重试。",
            tab.id, tab.owner_session_id
        ));
    }
    if !tab.owner_session_id.is_empty()
        && !session_id.is_empty()
        && tab.owner_session_id != session_id
    {
        return Err(format!(
            "会话隔离拒绝：标签页 {} 当前归属会话 {}，当前会话 {} 无权操作。请改用不带 tabId 的调用（宿主将自动选择可用标签页），或关闭该标签页后重试。",
            tab.id, tab.owner_session_id, session_id
        ));
    }
    Ok(())
}

fn publish_state(inner: &Arc<Mutex<SessionState>>, app: &AppHandle) -> ProjectPageStateDto {
    let dto = {
        let Ok(mut guard) = inner.lock() else {
            return ProjectPageStateDto {
                generation: 0,
                revision: 0,
                active_tab_id: String::new(),
                tabs: Vec::new(),
            };
        };
        guard.revision += 1;
        ProjectPageStateDto {
            generation: guard.generation,
            revision: guard.revision,
            active_tab_id: guard.active_tab_id.clone(),
            tabs: guard.tabs.iter().map(TabRecord::to_dto).collect(),
        }
    };
    let _ = app.emit_to("main", "project-page:event", &dto);
    dto
}

#[derive(Default)]
struct StaleTabsCleanup {
    labels: Vec<String>,
    exit_fullscreen: bool,
}

/// 解析当前应显示的子浏览器标签页：布局可见且区域有效、该标签为活动页且已完成首屏。
///
/// `apply_layout` 的显示/隐藏与全屏事件归属判定共用此唯一判据。
fn resolve_visible_tab_id(state: &SessionState) -> Option<&str> {
    let layout = state.layout.as_ref()?;
    if !layout.visible || layout.width <= 1.0 || layout.height <= 1.0 {
        return None;
    }
    state
        .tabs
        .iter()
        .find(|t| t.id == state.active_tab_id && !t.url.is_empty() && t.first_paint_ready)
        .map(|t| t.id.as_str())
}

/// 处理子 WebView2 上报的 `ContainsFullScreenElementChanged` 状态变化。
///
/// 返回 `true` 表示该全屏请求落在应显示标签之外的页面（已隐藏或已移除），
/// 必须立即撤回 `tauri-runtime-wry` 刚投递的主窗口 `SetFullscreen(true)` 并让页面退出 DOM 全屏。
fn apply_tab_fullscreen_event(
    state: &mut SessionState,
    tab_id: &str,
    contains_fullscreen: bool,
) -> bool {
    let Some(idx) = state.tabs.iter().position(|t| t.id == tab_id) else {
        return contains_fullscreen;
    };
    let owns_main_fullscreen = resolve_visible_tab_id(state) == Some(tab_id);
    state.tabs[idx].is_fullscreen = contains_fullscreen && owns_main_fullscreen;
    contains_fullscreen && !owns_main_fullscreen
}

/// 判断移除一批标签页后是否需要退出主窗口全屏态。
///
/// 被移除的标签页里确有全屏页，且剩余标签里应显示的那一个不在全屏态时才退出。
/// 主窗口全屏态只有一份，主 WebView 自身触发的全屏无法与子浏览器区分，退出时会一并被取消。
fn exit_fullscreen_after_removal(removed: &[TabRecord], state: &SessionState) -> bool {
    if !removed.iter().any(|t| t.is_fullscreen) {
        return false;
    }
    match resolve_visible_tab_id(state) {
        Some(id) => !state.tabs.iter().any(|t| t.id == id && t.is_fullscreen),
        None => true,
    }
}

/// `apply_layout` 对单个子视图的动作。
enum TabLayoutAction {
    /// 显示子视图；`position`/`size` 为 `Some` 时先移动或缩放，`already_shown` 表示当前已显示。
    Show {
        id: String,
        label: String,
        position: Option<(f64, f64)>,
        size: Option<(f64, f64)>,
        already_shown: bool,
    },
    /// 隐藏子视图；`exit_dom_fullscreen` 为真时须在隐藏前让页面退出 DOM 全屏。
    Hide {
        id: String,
        label: String,
        already_hidden: bool,
        exit_dom_fullscreen: bool,
    },
}

/// 一次布局的完整执行计划。
struct TabLayoutPlan {
    actions: Vec<TabLayoutAction>,
    exit_main_fullscreen: bool,
}

/// 计算一次布局的全部动作，并就地结清被隐藏标签页的全屏标记。
fn plan_tab_layout(
    tabs: &mut [TabRecord],
    visible_id: Option<&str>,
    bounds: (f64, f64, f64, f64),
) -> TabLayoutPlan {
    let (x, y, width, height) = bounds;
    let mut actions = Vec::new();
    let mut exit_main_fullscreen = false;
    for tab in tabs.iter_mut() {
        if !tab.webview_created {
            continue;
        }
        if Some(tab.id.as_str()) == visible_id {
            let prev = tab.applied_bounds;
            let position = match prev {
                Some((px, py, _, _)) if (px - x).abs() <= 0.5 && (py - y).abs() <= 0.5 => None,
                _ => Some((x, y)),
            };
            let size = match prev {
                Some((_, _, pw, ph)) if (pw - width).abs() <= 0.5 && (ph - height).abs() <= 0.5 => {
                    None
                }
                _ => Some((width, height)),
            };
            actions.push(TabLayoutAction::Show {
                id: tab.id.clone(),
                label: tab.label.clone(),
                position,
                size,
                already_shown: tab.applied_visible == Some(true),
            });
            continue;
        }
        // 隐藏中的子 WebView2 不会补发退出全屏事件：隐藏前须退出页面 DOM 全屏并结清全屏标记。
        let exit_dom_fullscreen = tab.is_fullscreen;
        tab.is_fullscreen = false;
        exit_main_fullscreen |= exit_dom_fullscreen;
        actions.push(TabLayoutAction::Hide {
            id: tab.id.clone(),
            label: tab.label.clone(),
            already_hidden: tab.applied_visible == Some(false),
            exit_dom_fullscreen,
        });
    }
    let visible_still_fullscreen = visible_id
        .map(|id| tabs.iter().any(|t| t.id == id && t.is_fullscreen))
        .unwrap_or(false);
    TabLayoutPlan {
        actions,
        exit_main_fullscreen: exit_main_fullscreen && !visible_still_fullscreen,
    }
}

/// 结束被移除标签页的等待者并收集待销毁的子视图 label。
fn take_removed_labels(removed: Vec<TabRecord>) -> Vec<String> {
    let mut labels = Vec::new();
    for tab in removed {
        tab.resume_notify.notify_waiters();
        if tab.webview_created {
            labels.push(tab.label);
        }
    }
    labels
}

const SCRIPT_EXIT_FULLSCREEN: &str =
    "if (document.fullscreenElement && typeof document.exitFullscreen === 'function') { document.exitFullscreen().catch(function(){}); }";

fn release_dom_fullscreen(webview: &tauri::Webview) {
    let _ = webview.eval(SCRIPT_EXIT_FULLSCREEN);
}

fn exit_main_window_fullscreen(app: &AppHandle) {
    if let Some(main_win) = app.get_window("main") {
        let _ = main_win.set_fullscreen(false);
    }
}

/// 监听子 WebView2 的 HTML5 全屏状态变化。
///
/// `tauri-runtime-wry` 在创建每个 WebView2 时都会自动订阅 `ContainsFullScreenElementChanged`
/// 并直接切换主窗口全屏态；但子 WebView2 被销毁或隐藏时 WebView2 不会补发 `false`，
/// 因此这里同步记录标签全屏态，供关闭/隐藏路径及时复原主窗口与系统任务栏。
#[cfg(windows)]
fn attach_fullscreen_handler(
    webview: &tauri::Webview,
    inner: Arc<Mutex<SessionState>>,
    tab_id: String,
    label: String,
    app: AppHandle,
) {
    use webview2_com::ContainsFullScreenElementChangedEventHandler;

    let _ = webview.with_webview(move |platform_wv| {
        let core = match unsafe { platform_wv.controller().CoreWebView2() } {
            Ok(core) => core,
            Err(err) => {
                eprintln!("[project_page] 获取子视图 CoreWebView2 失败（全屏监听）：{err}");
                return;
            }
        };
        let handler = ContainsFullScreenElementChangedEventHandler::create(Box::new(
            move |sender, _| {
                let mut contains_fullscreen = windows::core::BOOL::default();
                if let Some(sender) = sender {
                    unsafe {
                        sender.ContainsFullScreenElement(&mut contains_fullscreen)?;
                    }
                }
                let revert = inner
                    .lock()
                    .map(|mut guard| {
                        apply_tab_fullscreen_event(&mut guard, &tab_id, contains_fullscreen.as_bool())
                    })
                    .unwrap_or(false);
                if revert {
                    let app_for_revert = app.clone();
                    let label_for_revert = label.clone();
                    // 通过异步任务跨线程调用 set_fullscreen(false)，保证该消息经由事件循环代理排队在
                    // tauri-runtime-wry 刚刚投递的 SetFullscreen(true) 之后执行。
                    tauri::async_runtime::spawn(async move {
                        if let Some(wv) = app_for_revert.get_webview(&label_for_revert) {
                            release_dom_fullscreen(&wv);
                        }
                        exit_main_window_fullscreen(&app_for_revert);
                    });
                }
                Ok(())
            },
        ));
        let mut token = 0i64;
        if let Err(err) = unsafe { core.add_ContainsFullScreenElementChanged(&handler, &mut token) } {
            eprintln!("[project_page] 注册子视图全屏状态监听失败：{err}");
        }
    });
}

#[cfg(not(windows))]
fn attach_fullscreen_handler(
    _webview: &tauri::Webview,
    _inner: Arc<Mutex<SessionState>>,
    _tab_id: String,
    _label: String,
    _app: AppHandle,
) {
}

fn check_generation(
    guard: &mut SessionState,
    generation: u64,
    stale: &mut StaleTabsCleanup,
) -> Result<(), String> {
    if generation == 0 {
        return Err("页面预览请求代次无效".to_string());
    }
    if generation < guard.generation || (guard.closed && generation <= guard.generation) {
        return Err("页面预览请求已过期".to_string());
    }
    if generation > guard.generation {
        let removed: Vec<TabRecord> = guard.tabs.drain(..).collect();
        let exit_fullscreen = exit_fullscreen_after_removal(&removed, guard);
        stale.labels = take_removed_labels(removed);
        stale.exit_fullscreen = exit_fullscreen;
        guard.active_tab_id.clear();
        guard.generation = generation;
        guard.revision = 0;
        guard.closed = false;
        guard.layout = None;
    }
    Ok(())
}

fn destroy_webviews(app: &AppHandle, labels: Vec<String>, exit_fullscreen: bool) {
    for label in labels {
        webview2_cdp::clear_isolated_world(&label);
        if let Some(wv) = app.get_webview(&label) {
            let _ = wv.close();
        }
    }
    if exit_fullscreen {
        exit_main_window_fullscreen(app);
    }
}

// 书签浮层的隐藏复用与销毁已收敛至 ProjectPageManager::{hide,destroy}_bookmarks_overlay。

fn compute_bookmarks_overlay_bounds(
    anchor: Option<&BookmarksAnchorDto>,
    item_count: usize,
    win_width: f64,
    win_height: f64,
) -> (f64, f64, f64, f64) {
    const MARGIN: f64 = 8.0;
    const HEADER_H: f64 = 38.0;
    const PAD_V: f64 = 12.0;
    const ROW_H: f64 = 48.0;
    const EMPTY_H: f64 = 104.0;
    const MAX_H: f64 = 360.0;

    let safe_win_w = win_width.max(320.0);
    let safe_win_h = win_height.max(240.0);
    let width = 300.0_f64.min((safe_win_w - MARGIN * 2.0).max(200.0));
    let raw_right = anchor.map(|a| a.right).unwrap_or(safe_win_w - 16.0);
    let raw_top = anchor.map(|a| a.top).unwrap_or(84.0);
    let y_min = MARGIN;
    let avail_h = (safe_win_h - raw_top - MARGIN).max(120.0);
    let content_h = if item_count == 0 {
        EMPTY_H
    } else {
        HEADER_H + PAD_V + (item_count as f64) * ROW_H
    };
    let height = content_h.min(MAX_H).min(avail_h);
    let x_max = (safe_win_w - width - MARGIN).max(MARGIN);
    let y_max = (safe_win_h - height - MARGIN).max(y_min);
    let x = (raw_right - width).clamp(MARGIN, x_max);
    let y = raw_top.clamp(y_min, y_max);
    (x, y, width, height)
}

fn tab_bg_color(is_dark: bool) -> tauri::window::Color {
    if is_dark {
        tauri::window::Color(24, 24, 27, 255)
    } else {
        tauri::window::Color(255, 255, 255, 255)
    }
}

#[cfg(windows)]
fn apply_webview2_color_scheme_to_webview(webview: &tauri::Webview, mode: &str) {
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
            eprintln!("[project_page] 同步子视图配色方案失败：{err}");
        }
    });
}

#[cfg(not(windows))]
fn apply_webview2_color_scheme_to_webview(_webview: &tauri::Webview, _mode: &str) {}

const FALLBACK_CHROME_UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36";
const ELECTRON_COMPAT_VERSION: &str = "35.0.0";

/// 清洗 User-Agent：剥离桌面壳 / Edge / WebView2 特征 token，保留标准桌面 Chrome UA。
fn sanitize_user_agent(raw: &str) -> String {
    raw.split_whitespace()
        .filter(|token| {
            let lower = token.to_ascii_lowercase();
            !lower.starts_with("edg/")
                && !lower.starts_with("edge/")
                && !lower.starts_with("electron/")
                && !lower.starts_with("webview2/")
                && !lower.starts_with("lx/")
                && !lower.starts_with("lingxi/")
        })
        .collect::<Vec<_>>()
        .join(" ")
}

/// 构造兼容原 Electron 壳的非清洗 UA（含 `<App>/<Ver>` 与 `Electron/<Ver>` 标识），
/// 使按 Electron UA 识别桌面客户端的站点继续呈现应用端界面。
fn build_electron_compat_user_agent(clean_chrome_ua: &str) -> String {
    let app_token = format!("LX/{}", env!("CARGO_PKG_VERSION"));
    let electron_token = format!("Electron/{ELECTRON_COMPAT_VERSION}");
    let mut out = Vec::new();
    let mut inserted = false;
    for token in clean_chrome_ua.split_whitespace() {
        if !inserted && token.starts_with("Chrome/") {
            out.push(app_token.clone());
            out.push(token.to_string());
            out.push(electron_token.clone());
            inserted = true;
        } else {
            out.push(token.to_string());
        }
    }
    if !inserted {
        out.push(app_token);
        out.push(electron_token);
    }
    out.join(" ")
}

fn resolve_target_user_agent(cached_base: Option<&str>, sanitize: bool) -> String {
    let clean = cached_base
        .filter(|s| !s.trim().is_empty())
        .map(sanitize_user_agent)
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| FALLBACK_CHROME_UA.to_string());
    if sanitize {
        clean
    } else {
        build_electron_compat_user_agent(&clean)
    }
}

#[cfg(windows)]
fn apply_webview2_user_agent_to_webview(webview: &tauri::Webview, target_ua: &str) {
    use webview2_com::Microsoft::Web::WebView2::Win32::ICoreWebView2Settings2;
    use windows::core::{Interface, PCWSTR};

    let target = target_ua.to_string();
    let _ = webview.with_webview(move |platform_wv| {
        let outcome = unsafe { platform_wv.controller().CoreWebView2() }
            .and_then(|core| unsafe { core.Settings() })
            .and_then(|settings| settings.cast::<ICoreWebView2Settings2>())
            .and_then(|settings2| {
                let wide: Vec<u16> = target.encode_utf16().chain(std::iter::once(0)).collect();
                unsafe { settings2.SetUserAgent(PCWSTR(wide.as_ptr())) }
            });
        if let Err(err) = outcome {
            eprintln!("[project_page] 同步子视图 User-Agent 失败：{err}");
        }
    });
}

#[cfg(not(windows))]
fn apply_webview2_user_agent_to_webview(_webview: &tauri::Webview, _target_ua: &str) {}

#[cfg(windows)]
fn apply_webview2_devtools_to_webview(webview: &tauri::Webview, enabled: bool) {
    let _ = webview.with_webview(move |platform_wv| {
        let outcome = unsafe { platform_wv.controller().CoreWebView2() }
            .and_then(|core| unsafe { core.Settings() })
            .and_then(|settings| unsafe { settings.SetAreDevToolsEnabled(enabled) });
        if let Err(err) = outcome {
            eprintln!("[project_page] 同步子视图 DevTools 开关失败：{err}");
        }
    });
}

#[cfg(not(windows))]
fn apply_webview2_devtools_to_webview(_webview: &tauri::Webview, _enabled: bool) {}

fn dispatch_emulated_color_scheme_async(app: &AppHandle, label: String, mode: String) {
    let Some(wv) = app.get_webview(&label) else {
        return;
    };
    let value = match mode.as_str() {
        "dark" => "dark",
        "light" => "light",
        _ => "",
    };
    let params = json!({
        "features": [{
            "name": "prefers-color-scheme",
            "value": value,
        }]
    });
    tauri::async_runtime::spawn(async move {
        let _ = webview2_cdp::call_cdp(&wv, "Emulation.setEmulatedMedia", params, 500).await;
    });
}

fn fetch_tab_favicon_async(
    app: &AppHandle,
    inner: &Arc<Mutex<SessionState>>,
    tab_id: String,
    label: String,
) {
    let Some(wv) = app.get_webview(&label) else {
        return;
    };
    let inner_clone = Arc::clone(inner);
    let app_clone = app.clone();
    let expr = r#"(() => {
        const links = Array.from(document.querySelectorAll('link[rel]'));
        const pick = links.find((l) => /\b(shortcut\s+icon|icon)\b/i.test(l.rel) && l.getAttribute('href'))
            || links.find((l) => /\bapple-touch-icon\b/i.test(l.rel) && l.getAttribute('href'));
        if (!pick) return '';
        try {
            return new URL(pick.getAttribute('href'), document.baseURI).href;
        } catch (_) {
            return '';
        }
    })()"#;
    tauri::async_runtime::spawn(async move {
        let Ok(val) = webview2_cdp::eval_js_isolated(&wv, expr, 800).await else {
            return;
        };
        let Some(href) = val.as_str().map(str::trim).filter(|s| !s.is_empty()) else {
            return;
        };
        let allowed = href.starts_with("http://")
            || href.starts_with("https://")
            || href.starts_with("data:image/");
        if !allowed {
            return;
        }
        let updated = {
            let Ok(mut guard) = inner_clone.lock() else {
                return;
            };
            let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == tab_id) else {
                return;
            };
            if tab.favicon == href {
                false
            } else {
                tab.favicon = href.to_string();
                true
            }
        };
        if updated {
            publish_state(&inner_clone, &app_clone);
        }
    });
}

fn is_bookmarks_panel_url(url: &Url) -> bool {
    url.scheme() == "lx-bookmarks"
        || (matches!(url.scheme(), "http" | "https")
            && url.host_str() == Some("lx-bookmarks.localhost"))
}

fn build_bookmarks_panel_url(rev: u64) -> Result<Url, String> {
    #[cfg(windows)]
    let raw = format!("{}{}{}", "http", "://lx-bookmarks.localhost/panel?v=", rev);
    #[cfg(not(windows))]
    let raw = format!("{}{}{}", "lx-bookmarks", "://localhost/panel?v=", rev);
    Url::parse(&raw).map_err(|e| format!("构造书签浮层地址失败：{e}"))
}

fn parse_bookmarks_navigation(url: &Url) -> Option<(&'static str, Option<String>)> {
    if !is_bookmarks_panel_url(url) {
        return None;
    }
    let target = url
        .query_pairs()
        .find(|(k, _)| k == "url")
        .map(|(_, v)| v.into_owned())
        .filter(|s| !s.is_empty());
    if url.path() == "/action" {
        let action = url
            .query_pairs()
            .find(|(k, _)| k == "type")
            .map(|(_, v)| v.into_owned())?;
        return match action.as_str() {
            "open" => Some(("open", target)),
            "remove" => Some(("remove", target)),
            "close" => Some(("close", None)),
            _ => None,
        };
    }
    None
}

fn escape_html(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    for ch in raw.chars() {
        match ch {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            '\'' => out.push_str("&#39;"),
            _ => out.push(ch),
        }
    }
    out
}

fn format_bookmark_host(raw: &str) -> String {
    if let Ok(parsed) = Url::parse(raw) {
        if let Some(host) = parsed.host_str() {
            let port = parsed.port().map(|p| format!(":{p}")).unwrap_or_default();
            let path = parsed.path();
            if !path.is_empty() && path != "/" {
                return format!("{host}{port}{path}");
            }
            return format!("{host}{port}");
        }
    }
    raw.to_string()
}

fn render_bookmarks_overlay_html(
    bookmarks: &[BookmarkItemDto],
    labels: &BookmarksLabelsDto,
    is_dark: bool,
) -> String {
    const GLOBE_SVG: &str = r#"<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="10"/><path d="M2 12h20"/><path d="M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z"/></svg>"#;
    const CLOSE_SVG: &str = r#"<svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M18 6 6 18"/><path d="m6 6 12 12"/></svg>"#;

    let header_title = if labels.title.trim().is_empty() {
        "书签"
    } else {
        labels.title.trim()
    };
    let empty_text = if labels.empty_text.trim().is_empty() {
        "暂无书签"
    } else {
        labels.empty_text.trim()
    };
    let remove_tpl = if labels.remove_label.trim().is_empty() {
        "移除 {name}"
    } else {
        labels.remove_label.trim()
    };

    let count_html = if bookmarks.is_empty() {
        String::new()
    } else {
        format!(r#"<span class="count">{}</span>"#, bookmarks.len())
    };

    let mut list_html = String::new();
    if bookmarks.is_empty() {
        list_html.push_str(&format!(
            r#"<div class="empty">{}</div>"#,
            escape_html(empty_text)
        ));
    } else {
        for item in bookmarks {
            let url = item.url.trim();
            if url.is_empty() {
                continue;
            }
            let host = format_bookmark_host(url);
            let display_title = if item.title.trim().is_empty() {
                host.as_str()
            } else {
                item.title.trim()
            };
            let remove_label = remove_tpl.replace("{name}", display_title);
            let favicon_attr = if !item.favicon.trim().is_empty() {
                format!(r#" data-favicon="{}""#, escape_html(item.favicon.trim()))
            } else {
                String::new()
            };
            list_html.push_str(&format!(
                r#"<div class="row"><button type="button" class="open-btn" data-url="{url}" title="{url}"><span class="icon"{favicon_attr}>{icon}</span><span class="meta"><span class="title">{title}</span><span class="url">{host}</span></span></button><button type="button" class="remove-btn" data-url="{url}" title="{remove}" aria-label="{remove}">{close}</button></div>"#,
                url = escape_html(url),
                favicon_attr = favicon_attr,
                icon = GLOBE_SVG,
                title = escape_html(display_title),
                host = escape_html(&host),
                remove = escape_html(&remove_label),
                close = CLOSE_SVG,
            ));
        }
    }

    let body_class = if is_dark { "dark" } else { "" };
    format!(
        r#"<!doctype html><html><head><meta charset="utf-8"><style>
* {{ box-sizing: border-box; margin: 0; padding: 0; }}
html, body {{
  width: 100%; height: 100%; overflow: hidden;
  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", "Microsoft YaHei UI", sans-serif;
  background: var(--bg); color: var(--fg);
  user-select: none; -webkit-font-smoothing: antialiased;
}}
:root {{
  --bg: #ffffff; --fg: #18181b; --muted: #71717a;
  --border: #e4e4e7; --hover: #f4f4f5; --danger: #dc2626;
  --danger-bg: rgba(220, 38, 38, 0.1); --scroll: rgba(0, 0, 0, 0.16);
}}
body.dark {{
  --bg: #1e1e22; --fg: #f4f4f5; --muted: #a1a1aa;
  --border: #323238; --hover: #2b2b31; --danger: #f87171;
  --danger-bg: rgba(248, 113, 113, 0.14); --scroll: rgba(255, 255, 255, 0.2);
}}
.panel {{
  display: flex; flex-direction: column; width: 100%; height: 100%;
  border: 1px solid var(--border); background: var(--bg);
}}
.header {{
  display: flex; align-items: center; justify-content: space-between;
  height: 36px; padding: 0 12px; flex-shrink: 0;
  border-bottom: 1px solid var(--border);
  font-size: 12px; font-weight: 600; color: var(--muted);
}}
.count {{ font-weight: 500; opacity: 0.85; }}
.list {{ flex: 1; min-height: 0; overflow-y: auto; padding: 5px; }}
.list::-webkit-scrollbar {{ width: 5px; }}
.list::-webkit-scrollbar-thumb {{ background: var(--scroll); border-radius: 999px; }}
.empty {{
  display: flex; align-items: center; justify-content: center;
  height: 100%; padding: 16px; text-align: center;
  font-size: 12px; color: var(--muted);
}}
.row {{
  display: flex; align-items: center; gap: 4px;
  border-radius: 6px; padding: 2px; transition: background 120ms ease;
}}
.row:hover {{ background: var(--hover); }}
.open-btn {{
  flex: 1; min-width: 0; display: flex; align-items: center; gap: 9px;
  padding: 6px 8px; border: 0; background: transparent; color: inherit;
  text-align: left; cursor: pointer; font: inherit;
}}
.icon {{
  width: 16px; height: 16px; flex-shrink: 0;
  display: flex; align-items: center; justify-content: center; color: var(--muted);
}}
.icon img {{ width: 16px; height: 16px; border-radius: 3px; object-fit: contain; display: block; }}
.meta {{ flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 1px; }}
.title {{
  font-size: 12.5px; font-weight: 500; line-height: 1.3; color: var(--fg);
  white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
}}
.url {{
  font-size: 11px; line-height: 1.25; color: var(--muted);
  white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
}}
.remove-btn {{
  width: 26px; height: 26px; flex-shrink: 0; margin-right: 2px;
  display: flex; align-items: center; justify-content: center;
  border: 0; border-radius: 5px; background: transparent;
  color: var(--muted); cursor: pointer; opacity: 0.72;
  transition: background 120ms ease, color 120ms ease, opacity 120ms ease;
}}
.row:hover .remove-btn {{ opacity: 1; }}
.remove-btn:hover {{ background: var(--danger-bg); color: var(--danger); }}
</style></head><body class="{body_class}"><div class="panel"><div class="header"><span>{title}</span>{count}</div><div class="list">{list}</div></div><script>
window.__LX_GLOBE_SVG = '{globe}';
function dispatchAction(action, url) {{
  const suffix = url ? ('&url=' + encodeURIComponent(url)) : '';
  window.location.href = '/action?type=' + encodeURIComponent(action) + suffix;
}}
document.addEventListener('click', function(event) {{
  const target = event.target instanceof Element ? event.target : null;
  if (!target) return;
  const removeBtn = target.closest('.remove-btn');
  if (removeBtn instanceof HTMLElement && removeBtn.dataset.url) {{
    event.preventDefault();
    event.stopPropagation();
    dispatchAction('remove', removeBtn.dataset.url);
    return;
  }}
  const openBtn = target.closest('.open-btn');
  if (openBtn instanceof HTMLElement && openBtn.dataset.url) {{
    event.preventDefault();
    dispatchAction('open', openBtn.dataset.url);
  }}
}});
document.addEventListener('keydown', function(event) {{
  if (event.key === 'Escape') {{
    event.preventDefault();
    dispatchAction('close');
  }}
}});
requestAnimationFrame(function() {{
  document.querySelectorAll('.icon[data-favicon]').forEach(function(slot) {{
    const src = slot.getAttribute('data-favicon');
    if (!src) return;
    const img = new Image();
    img.alt = '';
    img.referrerPolicy = 'no-referrer';
    img.onload = function() {{ slot.innerHTML = ''; slot.appendChild(img); }};
    img.src = src;
  }});
}});
</script></body></html>"#,
        body_class = body_class,
        title = escape_html(header_title),
        count = count_html,
        list = list_html,
        globe = GLOBE_SVG,
    )
}

pub fn normalize_target_url(raw: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err("目标页面地址不能为空".to_string());
    }
    let parsed = Url::parse(trimmed).map_err(|_| "目标页面地址格式不正确".to_string())?;
    if !matches!(parsed.scheme(), "http" | "https") {
        return Err("页面地址必须使用 http/https 协议".to_string());
    }
    if !parsed.username().is_empty() || parsed.password().is_some() {
        return Err("页面地址不能包含账号密码".to_string());
    }
    Ok(parsed.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bookmarks_overlay_bounds_clamps_inside_window() {
        let anchor = BookmarksAnchorDto {
            right: 1260.0,
            top: 84.0,
        };
        let (x, y, w, h) = compute_bookmarks_overlay_bounds(Some(&anchor), 3, 1280.0, 800.0);
        assert_eq!(w, 300.0);
        assert_eq!(x, 960.0);
        assert_eq!(y, 84.0);
        assert_eq!(h, 194.0);

        let overflow = BookmarksAnchorDto {
            right: 1400.0,
            top: 760.0,
        };
        let (ox, oy, ow, oh) = compute_bookmarks_overlay_bounds(Some(&overflow), 20, 1000.0, 600.0);
        assert_eq!(ow, 300.0);
        assert_eq!(ox, 692.0);
        assert!(oy + oh <= 592.0 + 0.01);

        let (_, _, _, eh) = compute_bookmarks_overlay_bounds(Some(&anchor), 0, 1280.0, 800.0);
        assert_eq!(eh, 104.0);
    }

    #[test]
    fn bookmarks_navigation_parses_actions_and_decodes_url() {
        let open_raw = concat!(
            "http",
            "://lx-bookmarks.localhost/action?type=open&url=http%3A%2F%2F127.0.0.1%3A5173%2Fpath%3Fa%3D1%26b%3D%E4%B8%AD%E6%96%87"
        );
        let open_url = Url::parse(open_raw).unwrap();
        assert_eq!(
            parse_bookmarks_navigation(&open_url),
            Some((
                "open",
                Some(concat!("http", "://127.0.0.1:5173/path?a=1&b=中文").to_string())
            ))
        );

        let remove_raw = concat!(
            "lx-bookmarks",
            "://localhost/action?type=remove&url=http%3A%2F%2F127.0.0.1%3A8088%2F"
        );
        let remove_url = Url::parse(remove_raw).unwrap();
        assert_eq!(
            parse_bookmarks_navigation(&remove_url),
            Some(("remove", Some(concat!("http", "://127.0.0.1:8088/").to_string())))
        );

        let close_url = Url::parse(concat!("http", "://lx-bookmarks.localhost/action?type=close")).unwrap();
        assert_eq!(parse_bookmarks_navigation(&close_url), Some(("close", None)));

        let panel_url = Url::parse(concat!("http", "://lx-bookmarks.localhost/panel?v=1")).unwrap();
        assert_eq!(parse_bookmarks_navigation(&panel_url), None);
        assert!(is_bookmarks_panel_url(&panel_url));

        let http_url = Url::parse(concat!("http", "://127.0.0.1:5173/")).unwrap();
        assert_eq!(parse_bookmarks_navigation(&http_url), None);
        assert!(!is_bookmarks_panel_url(&http_url));
    }

    fn make_test_tab(id: &str, owner_session_id: &str, opened_by_agent: bool) -> TabRecord {
        TabRecord {
            id: id.to_string(),
            label: format!("lbl-{id}"),
            webview_created: false,
            first_paint_ready: false,
            applied_visible: None,
            applied_bounds: None,
            is_fullscreen: false,
            url: "https://example.edu/eval".to_string(),
            title: String::new(),
            favicon: String::new(),
            load_state: "loaded".to_string(),
            is_loading: false,
            error_code: 0,
            error_description: String::new(),
            history: Vec::new(),
            history_index: -1,
            owner_session_id: owner_session_id.to_string(),
            last_session_id: owner_session_id.to_string(),
            opened_by_agent,
            agent_glow_dismissed: false,
            agent_busy: false,
            agent_paused: false,
            agent_control_depth: 0,
            agent_hud: AgentHudState::default(),
            console_logs: Arc::new(Mutex::new(VecDeque::new())),
            network_logs: Arc::new(Mutex::new(VecDeque::new())),
            dialog_policy: Arc::new(Mutex::new(DialogPolicy::Unspecified)),
            dialog_logs: Arc::new(Mutex::new(VecDeque::new())),
            req_seq: Arc::new(AtomicU64::new(0)),
            load_notify: Arc::new(Notify::new()),
            resume_notify: Arc::new(Notify::new()),
        }
    }

    fn candidate<'a>(id: &'a str, owner_session_id: &'a str) -> TabSelectCandidate<'a> {
        TabSelectCandidate { id, owner_session_id }
    }

    #[test]
    fn session_default_tab_reuses_owned_active_first_then_any_owned() {
        let owned_active_first = [candidate("owned-bg", "s-1"), candidate("owned-active", "s-1")];
        assert_eq!(
            decide_session_default_tab(&owned_active_first, "owned-active", "s-1"),
            DefaultTabDecision::ReuseOwned("owned-active".to_string())
        );

        let unowned_active_second = [candidate("owned-bg", "s-1"), candidate("unowned-active", "")];
        assert_eq!(
            decide_session_default_tab(&unowned_active_second, "unowned-active", "s-1"),
            DefaultTabDecision::ReuseOwned("owned-bg".to_string())
        );
    }

    #[test]
    fn session_default_tab_claims_active_unowned_tab() {
        let tabs = [candidate("other-owned", "s-2"), candidate("user-viewing", "")];
        assert_eq!(
            decide_session_default_tab(&tabs, "user-viewing", "s-1"),
            DefaultTabDecision::ClaimUnowned("user-viewing".to_string())
        );
    }

    #[test]
    fn session_default_tab_creates_background_tab_when_no_owned_or_active_unowned() {
        let other_owned = [candidate("other-owned", "s-2")];
        assert_eq!(
            decide_session_default_tab(&other_owned, "other-owned", "s-1"),
            DefaultTabDecision::CreateNew { background: true }
        );
        assert_eq!(
            decide_session_default_tab(&[], "", "s-1"),
            DefaultTabDecision::CreateNew { background: true }
        );
    }

    #[test]
    fn release_tab_control_clears_owner_session_and_unblocks_next_session() {
        let mut tab = make_test_tab("tab-1", "s-1", true);
        tab.agent_control_depth = 2;
        tab.agent_busy = true;

        let cross_err = assert_tab_session(&tab, "s-2").unwrap_err();
        assert!(cross_err.contains("s-1"));
        assert!(cross_err.contains("tabId"));
        assert!(cross_err.contains("关闭该标签页"));

        let empty_err = assert_tab_session(&tab, "").unwrap_err();
        assert!(empty_err.contains("s-1"));
        assert!(empty_err.contains("tabId"));
        assert!(empty_err.contains("关闭该标签页"));

        let (changed, _) = release_tab_control(&mut tab);
        assert!(changed);
        assert!(tab.owner_session_id.is_empty());
        assert!(!tab.opened_by_agent);
        assert_eq!(tab.agent_control_depth, 0);
        assert!(!tab.agent_busy);
        assert!(assert_tab_session(&tab, "s-2").is_ok());
        assert!(assert_tab_session(&tab, "").is_ok());
    }

    fn loaded_tab(id: &str) -> TabRecord {
        let mut tab = make_test_tab(id, "", false);
        tab.webview_created = true;
        tab.first_paint_ready = true;
        tab
    }

    fn make_test_state(
        tabs: Vec<TabRecord>,
        active_tab_id: &str,
        layout: Option<LayoutState>,
    ) -> SessionState {
        SessionState {
            generation: 1,
            revision: 0,
            closed: false,
            ensure_open_sent: false,
            active_tab_id: active_tab_id.to_string(),
            tabs,
            layout,
            menu_labels: ProjectPageMenuLabels::default(),
            pending_ctx_selection: String::new(),
            theme_mode: "system".to_string(),
            dark_theme: false,
            ua_sanitization: false,
            default_ua: Arc::new(Mutex::new(None)),
            bookmarks_open: false,
            bookmarks_html: String::new(),
            bookmarks_rev: 0,
        }
    }

    fn visible_layout() -> Option<LayoutState> {
        Some(LayoutState {
            visible: true,
            x: 0.0,
            y: 0.0,
            width: 800.0,
            height: 600.0,
        })
    }

    #[test]
    fn fullscreen_event_tracks_visible_tab_and_reverts_hidden_or_closed_tab() {
        let mut state = make_test_state(
            vec![loaded_tab("tab-1"), loaded_tab("tab-2")],
            "tab-1",
            visible_layout(),
        );

        assert!(!apply_tab_fullscreen_event(&mut state, "tab-1", true));
        assert!(state.tabs[0].is_fullscreen);

        assert!(!apply_tab_fullscreen_event(&mut state, "tab-1", false));
        assert!(!state.tabs[0].is_fullscreen);

        assert!(apply_tab_fullscreen_event(&mut state, "tab-2", true));
        assert!(!state.tabs[1].is_fullscreen);

        assert!(apply_tab_fullscreen_event(&mut state, "closed-tab", true));
        assert!(!apply_tab_fullscreen_event(&mut state, "closed-tab", false));
    }

    #[test]
    fn overlay_patch_distinguishes_omitted_null_and_object() {
        let omitted: ProjectPageAgentHudRequest =
            serde_json::from_value(json!({ "tabId": "t1", "active": true })).unwrap();
        assert_eq!(omitted.overlay, OverlayPatch::Unchanged);

        let cleared: ProjectPageAgentHudRequest =
            serde_json::from_value(json!({ "tabId": "t1", "overlay": null })).unwrap();
        assert_eq!(cleared.overlay, OverlayPatch::Clear);

        let set: ProjectPageAgentHudRequest = serde_json::from_value(json!({
            "tabId": "t1",
            "overlay": { "kind": "BROWSER_WAIT_USER", "toolCallId": "tc-1" }
        }))
        .unwrap();
        assert!(matches!(set.overlay, OverlayPatch::Set(v) if v["kind"] == "BROWSER_WAIT_USER"));
    }

    #[test]
    fn agent_hud_patch_clears_overlay_waiting_phase_and_syncs_payload() {
        let mut tab = loaded_tab("tab-1");
        let set_req: ProjectPageAgentHudRequest = serde_json::from_value(json!({
            "tabId": "tab-1",
            "active": true,
            "phase": "waiting_user",
            "overlay": { "kind": "BROWSER_WAIT_USER", "toolCallId": "tc-1" }
        }))
        .unwrap();
        let (applied, waiting_changed, payload) = apply_agent_hud_patch(&mut tab, set_req, false);
        assert!(applied);
        assert!(waiting_changed);
        assert!(tab.to_dto().agent_waiting_user);
        assert_eq!(payload.as_ref().unwrap()["overlay"]["kind"], "BROWSER_WAIT_USER");

        // 省略 overlay 的普通更新不误清现有浮卡
        let keep_req: ProjectPageAgentHudRequest = serde_json::from_value(json!({
            "tabId": "tab-1",
            "isDark": true
        }))
        .unwrap();
        let (_, keep_changed, _) = apply_agent_hud_patch(&mut tab, keep_req, true);
        assert!(!keep_changed);
        assert!(tab.to_dto().agent_waiting_user);

        // 显式传 overlay: null 必须清卡、解除等待态并下发 overlay=null（即使 show_agent_hud=false）
        let clear_req: ProjectPageAgentHudRequest = serde_json::from_value(json!({
            "tabId": "tab-1",
            "overlay": null,
            "active": true,
            "phase": "thinking"
        }))
        .unwrap();
        let (cleared, clear_waiting_changed, clear_payload) =
            apply_agent_hud_patch(&mut tab, clear_req, true);
        assert!(cleared);
        assert!(clear_waiting_changed);
        assert!(!tab.to_dto().agent_waiting_user);
        assert_eq!(tab.agent_hud.phase, "thinking");
        assert_eq!(clear_payload.as_ref().unwrap()["overlay"], Value::Null);

        // 关闭虚拟鼠标且清卡未传 active 时，清卡同步关闭 HUD 展示
        let set_again: ProjectPageAgentHudRequest = serde_json::from_value(json!({
            "tabId": "tab-1",
            "phase": "waiting_user",
            "overlay": { "kind": "BROWSER_WAIT_USER", "toolCallId": "tc-2" }
        }))
        .unwrap();
        let _ = apply_agent_hud_patch(&mut tab, set_again, false);
        let clear_no_hud: ProjectPageAgentHudRequest = serde_json::from_value(json!({
            "tabId": "tab-1",
            "overlay": null
        }))
        .unwrap();
        let (cleared2, waiting2, payload2) =
            apply_agent_hud_patch(&mut tab, clear_no_hud, false);
        assert!(cleared2);
        assert!(waiting2);
        assert!(!tab.agent_hud.active);
        assert!(tab.agent_hud.phase.is_empty());
        assert_eq!(payload2.unwrap(), json!({ "active": false, "overlay": null }));

        // active=false 时若存在 overlay，仍须保留浮卡载荷且附带 resetSubmitting
        let set_with_reset: ProjectPageAgentHudRequest = serde_json::from_value(json!({
            "tabId": "tab-1",
            "overlay": { "kind": "BROWSER_WAIT_USER", "toolCallId": "tc-3" }
        }))
        .unwrap();
        let _ = apply_agent_hud_patch(&mut tab, set_with_reset, true);
        let active_false_with_overlay: ProjectPageAgentHudRequest = serde_json::from_value(json!({
            "tabId": "tab-1",
            "active": false,
            "resetSubmitting": true
        }))
        .unwrap();
        let (applied3, waiting3, payload3) =
            apply_agent_hud_patch(&mut tab, active_false_with_overlay, true);
        assert!(applied3);
        assert!(!waiting3);
        assert!(tab.to_dto().agent_waiting_user);
        let p3 = payload3.unwrap();
        assert_eq!(p3["overlay"]["toolCallId"], "tc-3");
        assert_eq!(p3["resetSubmitting"], true);

        // 未创建 webview 的标签页仅更新内存态与 waiting_changed，不产出脚本载荷
        let mut uncreated = make_test_tab("tab-uncreated", "s-1", true);
        let set_uncreated: ProjectPageAgentHudRequest = serde_json::from_value(json!({
            "tabId": "tab-uncreated",
            "overlay": { "kind": "BROWSER_WAIT_USER", "toolCallId": "tc-4" }
        }))
        .unwrap();
        let (applied4, waiting4, payload4) =
            apply_agent_hud_patch(&mut uncreated, set_uncreated, true);
        assert!(applied4);
        assert!(waiting4);
        assert!(payload4.is_none());
        assert!(uncreated.to_dto().agent_waiting_user);
    }

    #[test]
    fn release_control_preserves_pending_overlay_and_clears_cursor_only_tabs() {
        // 无浮卡的受控标签：释放独占锁（保留亲和 last_session_id）并下发隐藏光标指令
        let mut plain_tab = loaded_tab("tab-plain");
        plain_tab.bind_session("s-1");
        plain_tab.agent_hud.active = true;
        plain_tab.agent_hud.phase = "thinking".to_string();
        plain_tab.agent_hud.label = "思考中".to_string();
        let (released, _, payload) = apply_release_control_to_tab(&mut plain_tab);
        assert!(released);
        assert!(plain_tab.owner_session_id.is_empty());
        assert_eq!(plain_tab.last_session_id, "s-1");
        assert!(!plain_tab.agent_hud.active);
        assert_eq!(payload, Some(json!({ "active": false })));

        // 挂着待决浮卡的标签：release_control 绝不误清 overlay（防止跨会话串扰或挂起竞态）
        let mut waiting_tab = loaded_tab("tab-waiting");
        waiting_tab.bind_session("s-2");
        waiting_tab.agent_hud.active = true;
        waiting_tab.agent_hud.phase = "waiting_user".to_string();
        waiting_tab.agent_hud.overlay = Some(json!({ "kind": "BROWSER_WAIT_USER", "toolCallId": "tc-w" }));
        let (released_w, _, payload_w) = apply_release_control_to_tab(&mut waiting_tab);
        assert!(released_w);
        assert!(waiting_tab.agent_hud.overlay.is_some());
        assert!(waiting_tab.to_dto().agent_waiting_user);
        assert!(waiting_tab.agent_hud.active);
        assert!(payload_w.is_none());
    }

    #[test]
    fn navigate_target_reuses_owned_tab_across_redirects_without_clobbering_user_tab() {
        let nav_tab = |id: &'static str,
                       owner: &'static str,
                       last_session: &'static str,
                       url: &'static str,
                       load_state: &'static str| {
            NavigateTabCandidate {
                id,
                owner_session_id: owner,
                last_session_id: last_session,
                url,
                load_state,
            }
        };

        // 登录后停在 OAuth 回调页，再次 navigate 到首页必须复用原归属标签页而非新建
        let owned_redirected = [nav_tab(
            "tab-deepseek",
            "s-1",
            "s-1",
            "https://chat.deepseek.com/authorized?provider=WECHAT&nonce=abc",
            "loaded",
        )];
        assert_eq!(
            decide_navigate_target_tab(
                &owned_redirected,
                "tab-deepseek",
                "https://chat.deepseek.com/",
                "s-1"
            ),
            NavigateTabDecision::ReuseOwned {
                id: "tab-deepseek".to_string(),
                activate: false
            }
        );

        // 即使用户切去看别的标签，本会话多张归属页优先命中同 URL，否则复用最近一张并切回
        let owned_bg = [
            nav_tab("tab-old", "s-1", "s-1", "https://chat.deepseek.com/old", "loaded"),
            nav_tab("tab-recent", "s-1", "s-1", "https://chat.deepseek.com/sign_in", "loaded"),
            nav_tab("tab-user", "", "", "https://docs.rs", "loaded"),
        ];
        assert_eq!(
            decide_navigate_target_tab(
                &owned_bg,
                "tab-user",
                "https://chat.deepseek.com/",
                "s-1"
            ),
            NavigateTabDecision::ReuseOwned {
                id: "tab-recent".to_string(),
                activate: true
            }
        );

        // 本会话尚无归属页，且当前 active 是用户正在看的非空无主页：新建而不覆盖
        let user_viewing = [nav_tab("tab-user", "", "", "https://docs.rs", "loaded")];
        assert_eq!(
            decide_navigate_target_tab(
                &user_viewing,
                "tab-user",
                "https://chat.deepseek.com/",
                "s-1"
            ),
            NavigateTabDecision::CreateNew
        );

        // 本会话尚无归属页，且当前 active 是空白无主页：认领复用
        let blank_active = [nav_tab("tab-blank", "", "", "", "idle")];
        assert_eq!(
            decide_navigate_target_tab(
                &blank_active,
                "tab-blank",
                "https://chat.deepseek.com/",
                "s-1"
            ),
            NavigateTabDecision::ClaimUnowned {
                id: "tab-blank".to_string(),
                activate: false
            }
        );

        // 若旧页已被其他会话接管，原会话绝不抢占，新建标签页
        let taken_by_other = [nav_tab("tab-deepseek", "s-2", "s-2", "https://chat.deepseek.com/", "loaded")];
        assert_eq!(
            decide_navigate_target_tab(
                &taken_by_other,
                "tab-deepseek",
                "https://chat.deepseek.com/",
                "s-1"
            ),
            NavigateTabDecision::CreateNew
        );
    }

    #[test]
    fn navigate_target_reuses_session_tab_after_suspend_release() {
        // 挂起前：本会话已有的自动化标签页，用户在其中完成登录后已跳到回调页
        let mut tab = loaded_tab("tab-deepseek");
        tab.bind_session("s-1");
        tab.url = "https://chat.deepseek.com/authorized?provider=WECHAT".to_string();

        // 即使经过 release_tab_control（如面板临时收起重开或同会话下一轮），释放独占锁同时保留亲和记忆
        let (released, _) = release_tab_control(&mut tab);
        assert!(released);
        assert!(tab.owner_session_id.is_empty());
        assert_eq!(tab.last_session_id, "s-1");

        let candidates = [NavigateTabCandidate {
            id: tab.id.as_str(),
            owner_session_id: tab.owner_session_id.as_str(),
            last_session_id: tab.last_session_id.as_str(),
            url: tab.url.as_str(),
            load_state: tab.load_state.as_str(),
        }];
        // 恢复后模型调用 browser_navigate(newTab=false, 未传 tabId) 必须重新认领并复用旧标签页，不得新建
        assert_eq!(
            decide_navigate_target_tab(&candidates, &tab.id, "https://chat.deepseek.com/", "s-1"),
            NavigateTabDecision::ClaimUnowned {
                id: "tab-deepseek".to_string(),
                activate: false
            },
            "释放控制后仍应认领并复用本会话旧标签页，不得新建标签页"
        );
    }

    #[test]
    fn hiding_or_removing_fullscreen_tab_exits_main_window_fullscreen() {
        // 收起侧栏/切走标签：全屏标签从显示态翻为隐藏，计划要求退出 DOM 全屏并结清标记
        let mut tabs = vec![loaded_tab("tab-1"), loaded_tab("tab-2")];
        tabs[0].applied_visible = Some(true);
        tabs[0].is_fullscreen = true;
        tabs[1].applied_visible = Some(false);
        let plan = plan_tab_layout(&mut tabs, None, (0.0, 0.0, 800.0, 600.0));
        assert!(plan.exit_main_fullscreen);
        assert!(matches!(
            plan.actions.first(),
            Some(TabLayoutAction::Hide {
                exit_dom_fullscreen: true,
                ..
            })
        ));
        assert!(!tabs[0].is_fullscreen);

        // 移除全屏标签且已无应显示的标签页：退出主窗口全屏
        let mut removed = loaded_tab("tab-1");
        removed.is_fullscreen = true;
        let empty_state = make_test_state(Vec::new(), "", visible_layout());
        assert!(exit_fullscreen_after_removal(&[removed], &empty_state));

        // 剩余应显示标签仍在全屏：保持主窗口全屏
        let mut remaining = loaded_tab("tab-2");
        remaining.is_fullscreen = true;
        let state = make_test_state(vec![remaining], "tab-2", visible_layout());
        let mut removed = loaded_tab("tab-3");
        removed.is_fullscreen = true;
        assert!(!exit_fullscreen_after_removal(&[removed], &state));
    }

    #[test]
    fn sync_spa_url_updates_same_path_in_place_and_caps_history() {
        let mut tab = loaded_tab("tab-1");
        tab.url = "https://www.douyin.com/search/test".to_string();
        tab.record_navigation("https://www.douyin.com/search/test");

        // 同路径下 modal_id 连续变化应原地更新当前历史项，不堆积无意义后退栈
        assert!(tab.sync_spa_url("https://www.douyin.com/search/test?modal_id=1"));
        assert!(tab.sync_spa_url("https://www.douyin.com/search/test?modal_id=2"));
        assert_eq!(tab.url, "https://www.douyin.com/search/test?modal_id=2");
        assert_eq!(tab.history.len(), 1);
        assert_eq!(tab.history[0], "https://www.douyin.com/search/test?modal_id=2");

        // 跨路径导航应记入新历史项，且受 100 条上限约束
        for i in 0..120 {
            tab.sync_spa_url(&format!("https://www.douyin.com/video/{i}"));
        }
        assert_eq!(tab.history.len(), 100);
        assert_eq!(tab.history_index, 99);
        assert_eq!(tab.url, "https://www.douyin.com/video/119");
    }
}
