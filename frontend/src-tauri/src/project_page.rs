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

use crate::webview2_cdp::{self, CdpScreenshotOptions, ConsoleLogEntry, NetworkLogEntry};

const SCRIPT_AGENT_HUD: &str = include_str!("../page-scripts/agent-hud.js");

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
pub struct ProjectPageCommandRequest {
    pub generation: u64,
    pub action: String,
    pub tab_id: Option<String>,
    pub url: Option<String>,
    pub selection_text: Option<String>,
}

#[derive(Debug, Clone, Default)]
struct AgentHudState {
    active: bool,
    x: Option<f64>,
    y: Option<f64>,
    phase: String,
    label: String,
    stream_text: String,
}

impl AgentHudState {
    fn to_payload(&self, pulse: bool, instant: bool) -> Value {
        let mut obj = json!({
            "active": self.active,
            "phase": self.phase,
            "label": self.label,
            "streamText": self.stream_text,
            "pulse": pulse,
            "instant": instant,
        });
        if let (Some(x), Some(y)) = (self.x, self.y) {
            obj["x"] = json!(x);
            obj["y"] = json!(y);
        }
        obj
    }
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
    pub stream_text: Option<String>,
    #[serde(default)]
    pub pulse: bool,
    #[serde(default)]
    pub instant: bool,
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
    applied_visible: Option<bool>,
    applied_bounds: Option<(f64, f64, f64, f64)>,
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
    opened_by_agent: bool,
    agent_glow_dismissed: bool,
    agent_busy: bool,
    agent_paused: bool,
    agent_control_depth: u32,
    agent_hud: AgentHudState,
    console_logs: Arc<Mutex<VecDeque<ConsoleLogEntry>>>,
    network_logs: Arc<Mutex<VecDeque<NetworkLogEntry>>>,
    req_seq: Arc<AtomicU64>,
    load_notify: Arc<Notify>,
    resume_notify: Arc<Notify>,
}

impl TabRecord {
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
        self.history_index = (self.history.len() as isize) - 1;
    }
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
}

pub struct ProjectPageManager {
    inner: Arc<Mutex<SessionState>>,
}

impl ProjectPageManager {
    pub fn new() -> Self {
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
            })),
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
                    let html = webview2_cdp::eval_js(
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
        let mut stale_labels = Vec::new();
        {
            let Ok(mut guard) = self.inner.lock() else {
                return ProjectPageIpcResult::err("页面预览状态锁异常");
            };
            if let Err(msg) = check_generation(&mut guard, request.generation, &mut stale_labels) {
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
        destroy_webviews(app, stale_labels);
        self.apply_layout(app);
        ProjectPageIpcResult::ok(json!({ "applied": true }))
    }

    pub async fn handle_command(
        &self,
        app: &AppHandle,
        request: ProjectPageCommandRequest,
    ) -> ProjectPageIpcResult<Value> {
        let mut stale_labels = Vec::new();
        {
            let Ok(mut guard) = self.inner.lock() else {
                return ProjectPageIpcResult::err("页面预览状态锁异常");
            };
            if let Err(msg) = check_generation(&mut guard, request.generation, &mut stale_labels) {
                return ProjectPageIpcResult::err(msg);
            }
        }
        destroy_webviews(app, stale_labels);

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
                let removed = {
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
                    removed
                };
                removed.resume_notify.notify_waiters();
                if removed.webview_created {
                    destroy_webviews(app, vec![removed.label]);
                }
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
                    tab.agent_hud.stream_text.clear();
                    if tab.webview_created {
                        dispatch_agent_hud_async(
                            app,
                            tab.label.clone(),
                            tab.agent_hud.to_payload(false, false),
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
                        tab.agent_hud.stream_text.clear();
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
                return ProjectPageIpcResult::ok(json!({ "opened": true }));
            }
            "close-bookmarks" => {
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
                let html = webview2_cdp::eval_js(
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
                let removed_tabs: Vec<TabRecord> = {
                    let Ok(mut guard) = self.inner.lock() else {
                        return ProjectPageIpcResult::err("页面预览状态锁异常");
                    };
                    let drained = guard.tabs.drain(..).collect();
                    guard.active_tab_id.clear();
                    guard.closed = true;
                    guard.layout = None;
                    drained
                };
                let mut labels = Vec::new();
                for t in removed_tabs {
                    t.resume_notify.notify_waiters();
                    if t.webview_created {
                        labels.push(t.label);
                    }
                }
                destroy_webviews(app, labels);
            }
            _ => return ProjectPageIpcResult::err("不支持此网页标签操作"),
        }

        self.apply_layout(app);
        let snapshot = self.publish(app);
        ProjectPageIpcResult::ok(serde_json::to_value(snapshot).unwrap_or(Value::Null))
    }

    pub fn close_all(&self, app: &AppHandle) {
        let removed_tabs: Vec<TabRecord> = {
            let Ok(mut guard) = self.inner.lock() else {
                return;
            };
            let drained = guard.tabs.drain(..).collect();
            guard.active_tab_id.clear();
            guard.closed = true;
            guard.layout = None;
            drained
        };
        let mut labels = Vec::new();
        for t in removed_tabs {
            t.resume_notify.notify_waiters();
            if t.webview_created {
                labels.push(t.label);
            }
        }
        destroy_webviews(app, labels);
    }

    // =========================================================================
    // 自动化门面（供 browser_mcp.rs 调用）
    // =========================================================================

    pub async fn ensure_automation_ready(&self, app: &AppHandle) -> Result<(), String> {
        if app.get_window("main").is_none() {
            return Err("主窗口未就绪或已关闭".to_string());
        }
        let should_send_open = {
            let Ok(mut guard) = self.inner.lock() else {
                return Err("页面预览状态锁异常".to_string());
            };
            if guard.generation == 0 && !guard.ensure_open_sent {
                guard.ensure_open_sent = true;
                true
            } else {
                false
            }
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
                tab.owner_session_id = session_id.to_string();
                tab.opened_by_agent = true;
            }
            return Ok(tab.to_meta());
        }

        if !session_id.is_empty() {
            let existing = {
                let Ok(mut guard) = self.inner.lock() else {
                    return Err("页面预览状态锁异常".to_string());
                };
                let active_id = guard.active_tab_id.clone();
                if let Some(t) = guard
                    .tabs
                    .iter()
                    .find(|t| t.id == active_id && t.owner_session_id == session_id)
                {
                    Some(t.to_meta())
                } else if let Some(t) = guard.tabs.iter().find(|t| t.owner_session_id == session_id)
                {
                    Some(t.to_meta())
                } else if let Some(t) = guard.tabs.iter_mut().find(|t| {
                    t.id == active_id && t.owner_session_id.is_empty() && t.url.is_empty()
                }) {
                    t.owner_session_id = session_id.to_string();
                    t.opened_by_agent = true;
                    Some(t.to_meta())
                } else {
                    None
                }
            };
            if let Some(meta) = existing {
                return Ok(meta);
            }
            let new_id = self.create_tab(app, None, false, true, session_id)?;
            return self.get_tab_meta(&new_id);
        }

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
        let existing = {
            let Ok(mut guard) = self.inner.lock() else {
                return Err("页面预览状态锁异常".to_string());
            };
            let active_id = guard.active_tab_id.clone();
            if !session_id.is_empty() {
                if let Some(t) = guard.tabs.iter().find(|t| {
                    t.id == active_id
                        && t.owner_session_id == session_id
                        && (t.url.is_empty() || t.url == url)
                }) {
                    Some(t.to_meta())
                } else if let Some(t) = guard
                    .tabs
                    .iter()
                    .find(|t| t.owner_session_id == session_id && t.url == url)
                {
                    let meta = t.to_meta();
                    guard.active_tab_id = meta.id.clone();
                    Some(meta)
                } else if let Some(t) = guard.tabs.iter_mut().find(|t| {
                    t.id == active_id && t.owner_session_id.is_empty() && t.url.is_empty()
                }) {
                    t.owner_session_id = session_id.to_string();
                    t.opened_by_agent = true;
                    Some(t.to_meta())
                } else {
                    None
                }
            } else if let Some(t) = guard
                .tabs
                .iter()
                .find(|t| t.owner_session_id.is_empty() && t.url == url)
            {
                let meta = t.to_meta();
                guard.active_tab_id = meta.id.clone();
                Some(meta)
            } else if let Some(t) = guard
                .tabs
                .iter_mut()
                .find(|t| t.owner_session_id.is_empty() && t.url.is_empty() && t.load_state == "idle")
            {
                t.opened_by_agent = true;
                let meta = t.to_meta();
                guard.active_tab_id = meta.id.clone();
                Some(meta)
            } else {
                None
            }
        };
        if let Some(meta) = existing {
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
        let removed = {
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
            removed
        };
        removed.resume_notify.notify_waiters();
        if removed.webview_created {
            destroy_webviews(app, vec![removed.label]);
        }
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
        let deadline = tokio::time::Instant::now() + Duration::from_millis(timeout_ms.clamp(100, 30000));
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

    /// 前端流式推送或内部动作调用：更新标签的虚拟鼠标与状态气泡（非阻塞异步下发，不拖慢主链路）。
    pub fn update_agent_hud(
        &self,
        app: &AppHandle,
        req: ProjectPageAgentHudRequest,
    ) -> ProjectPageIpcResult<Value> {
        let target = { 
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
            if let Some(active) = req.active {
                tab.agent_hud.active = active;
                if !active {
                    tab.agent_hud.stream_text.clear();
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
            if let Some(stream_text) = req.stream_text {
                tab.agent_hud.stream_text = stream_text;
            }
            if !tab.webview_created {
                return ProjectPageIpcResult::ok(json!({ "applied": false }));
            }
            (tab.label.clone(), tab.agent_hud.to_payload(req.pulse, req.instant))
        };
        dispatch_agent_hud_async(app, target.0, target.1);
        ProjectPageIpcResult::ok(json!({ "applied": true }))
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
                stream_text: None,
                pulse,
                instant: false,
            },
        );
    }

    /// 截图前立即隐藏 HUD、截完立即恢复，防止虚拟鼠标与思考气泡污染模型截图。
    pub async fn set_agent_hud_screenshot_hidden(&self, wv: &tauri::Webview, hidden: bool) {
        let expr = build_agent_hud_expr(&json!({ "screenshotHidden": hidden }));
        let _ = webview2_cdp::eval_js(wv, &expr, 300).await;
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
            applied_visible: None,
            applied_bounds: None,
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
            opened_by_agent,
            agent_glow_dismissed: false,
            agent_busy: false,
            agent_paused: false,
            agent_control_depth: 0,
            agent_hud: AgentHudState::default(),
            console_logs: Arc::new(Mutex::new(VecDeque::new())),
            network_logs: Arc::new(Mutex::new(VecDeque::new())),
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

        let (pos_x, pos_y, width, height, visible, console_logs, network_logs, req_seq) = self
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
                Some((
                    x,
                    y,
                    w,
                    h,
                    vis,
                    Arc::clone(&tab.console_logs),
                    Arc::clone(&tab.network_logs),
                    Arc::clone(&tab.req_seq),
                ))
            })
            .ok_or_else(|| "网页标签已关闭，请重新打开".to_string())?;

        let inner_for_load = Arc::clone(&self.inner);
        let tab_id_for_load = tab_id.to_string();
        let app_for_load = app.clone();

        let inner_for_title = Arc::clone(&self.inner);
        let tab_id_for_title = tab_id.to_string();
        let app_for_title = app.clone();

        let inner_for_new_win = Arc::clone(&self.inner);
        let app_for_new_win = app.clone();

        let builder = WebviewBuilder::new(label, WebviewUrl::External(initial_url))
            .on_navigation(|url| {
                let scheme = url.scheme();
                matches!(scheme, "http" | "https" | "about")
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
                                notify_load = Some(Arc::clone(&tab.load_notify));
                                if tab.agent_hud.active {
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
                    let mgr = ProjectPageManager {
                        inner: Arc::clone(&inner_for_new_win),
                    };
                    let app_clone = app_for_new_win.clone();
                    tauri::async_runtime::spawn(async move {
                        if mgr.create_tab(&app_clone, Some(&target), false, false, "").is_ok() {
                            mgr.apply_layout(&app_clone);
                            mgr.publish(&app_clone);
                        }
                    });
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

        if visible {
            let _ = wv.show();
        } else {
            let _ = wv.hide();
        }

        // 挂载 CDP 控制台与网络监听，供 browser_console / browser_network 实时读取
        webview2_cdp::attach_event_listeners(&wv, console_logs, network_logs, req_seq);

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

        if let Ok(mut guard) = self.inner.lock() {
            if let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == tab_id) {
                tab.webview_created = true;
                tab.applied_visible = Some(visible);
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
        type TabLayoutItem = (
            String,
            String,
            bool,
            bool,
            Option<bool>,
            Option<(f64, f64, f64, f64)>,
        );
        let snapshot: Option<(LayoutState, String, Vec<TabLayoutItem>)> =
            self.inner.lock().ok().map(|g| {
                let layout = g.layout.clone().unwrap_or(LayoutState {
                    visible: false,
                    x: 0.0,
                    y: 0.0,
                    width: 0.0,
                    height: 0.0,
                });
                let tabs = g
                    .tabs
                    .iter()
                    .map(|t| {
                        (
                            t.id.clone(),
                            t.label.clone(),
                            !t.url.is_empty(),
                            t.webview_created,
                            t.applied_visible,
                            t.applied_bounds,
                        )
                    })
                    .collect();
                (layout, g.active_tab_id.clone(), tabs)
            });

        let Some((layout, active_id, tabs)) = snapshot else {
            return;
        };

        let has_area = layout.visible && layout.width > 1.0 && layout.height > 1.0;
        let target_bounds = (layout.x, layout.y, layout.width, layout.height);
        let mut applied_updates: Vec<(String, bool, Option<(f64, f64, f64, f64)>)> = Vec::new();

        for (tab_id, label, has_url, created, prev_visible, prev_bounds) in tabs {
            if !created {
                continue;
            }
            let Some(wv) = app.get_webview(&label) else {
                continue;
            };
            let should_show = has_area && tab_id == active_id && has_url;
            if should_show {
                let pos_changed = prev_bounds
                    .map(|(px, py, _, _)| (px - layout.x).abs() > 0.5 || (py - layout.y).abs() > 0.5)
                    .unwrap_or(true);
                let size_changed = prev_bounds
                    .map(|(_, _, pw, ph)| {
                        (pw - layout.width).abs() > 0.5 || (ph - layout.height).abs() > 0.5
                    })
                    .unwrap_or(true);
                if pos_changed {
                    let _ = wv.set_position(LogicalPosition::new(layout.x, layout.y));
                }
                if size_changed {
                    let _ = wv.set_size(LogicalSize::new(layout.width, layout.height));
                }
                if prev_visible != Some(true) {
                    let _ = wv.show();
                }
                if pos_changed || size_changed || prev_visible != Some(true) {
                    applied_updates.push((tab_id, true, Some(target_bounds)));
                }
            } else {
                // 仅隐藏子 WebView2，不缩到 1x1 也不移出屏外：保留原有合成表面与排版，
                // 避免恢复显示时重新分配 DirectComposition 表面并重排导致白闪。
                if prev_visible != Some(false) {
                    let _ = wv.hide();
                    applied_updates.push((tab_id, false, prev_bounds));
                }
            }
        }

        if !applied_updates.is_empty() {
            if let Ok(mut guard) = self.inner.lock() {
                for (tab_id, vis, bounds) in applied_updates {
                    if let Some(tab) = guard.tabs.iter_mut().find(|t| t.id == tab_id) {
                        tab.applied_visible = Some(vis);
                        tab.applied_bounds = bounds;
                    }
                }
            }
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
    format!("({SCRIPT_AGENT_HUD})({serialized})")
}

fn dispatch_agent_hud_async(app: &AppHandle, label: String, payload: Value) {
    let Some(wv) = app.get_webview(&label) else {
        return;
    };
    let expr = build_agent_hud_expr(&payload);
    tauri::async_runtime::spawn(async move {
        let _ = webview2_cdp::eval_js(&wv, &expr, 300).await;
    });
}

fn assert_tab_session(tab: &TabRecord, session_id: &str) -> Result<(), String> {
    if !tab.owner_session_id.is_empty() && session_id.is_empty() {
        return Err(format!(
            "会话隔离拒绝：标签页 {} 已绑定会话 {}，调用必须携带一致的 sessionId",
            tab.id, tab.owner_session_id
        ));
    }
    if !tab.owner_session_id.is_empty()
        && !session_id.is_empty()
        && tab.owner_session_id != session_id
    {
        return Err(format!(
            "会话隔离拒绝：标签页 {} 属于会话 {}，当前会话 {} 无权操作",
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

fn check_generation(
    guard: &mut SessionState,
    generation: u64,
    stale_labels: &mut Vec<String>,
) -> Result<(), String> {
    if generation == 0 {
        return Err("页面预览请求代次无效".to_string());
    }
    if generation < guard.generation || (guard.closed && generation <= guard.generation) {
        return Err("页面预览请求已过期".to_string());
    }
    if generation > guard.generation {
        for t in guard.tabs.drain(..) {
            t.resume_notify.notify_waiters();
            if t.webview_created {
                stale_labels.push(t.label);
            }
        }
        guard.active_tab_id.clear();
        guard.generation = generation;
        guard.revision = 0;
        guard.closed = false;
        guard.layout = None;
    }
    Ok(())
}

fn destroy_webviews(app: &AppHandle, labels: Vec<String>) {
    for label in labels {
        if let Some(wv) = app.get_webview(&label) {
            let _ = wv.close();
        }
    }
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
