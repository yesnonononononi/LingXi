//! 插件多窗口宿主与共享光标采样器。

use std::collections::HashMap;
use std::fs;
use std::path::PathBuf;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use tauri::menu::{CheckMenuItem, Menu, MenuItem, PredefinedMenuItem};
use tauri::{
    AppHandle, Emitter, LogicalPosition, LogicalSize, Manager, WebviewUrl, WebviewWindow,
    WebviewWindowBuilder,
};

const MAX_WINDOWS_PER_PLUGIN: usize = 4;
const MAX_WINDOWS_GLOBAL: usize = 8;
const DEFAULT_WIDTH: f64 = 240.0;
const DEFAULT_HEIGHT: f64 = 260.0;
const MAX_DIMENSION: f64 = 1200.0;
const EDGE_MARGIN: f64 = 16.0;

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginWindowOptions {
    pub width: Option<f64>,
    pub height: Option<f64>,
    pub transparent: Option<bool>,
    pub frame: Option<bool>,
    pub focusable: Option<bool>,
    pub has_shadow: Option<bool>,
    pub resizable: Option<bool>,
    #[allow(dead_code)]
    pub movable: Option<bool>,
    pub skip_taskbar: Option<bool>,
    pub always_on_top: Option<bool>,
    pub placement: Option<String>,
    pub click_through: Option<String>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginWindowSpec {
    pub id: String,
    pub title: Option<String>,
    pub entry: String,
    pub default_visible: Option<bool>,
    pub window: Option<PluginWindowOptions>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginTrayItemSpec {
    pub id: Option<String>,
    pub label: Option<String>,
    pub r#type: Option<String>,
    pub target: Option<String>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RegisterPluginContributes {
    pub windows: Option<Vec<PluginWindowSpec>>,
    pub tray: Option<Vec<PluginTrayItemSpec>>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RegisterPluginManifest {
    pub id: String,
    #[serde(default)]
    pub builtin: bool,
    pub contributes: Option<RegisterPluginContributes>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginWindowHandle {
    pub plugin_id: String,
    pub id: String,
    pub visible: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WindowBounds {
    pub x: i32,
    pub y: i32,
    pub width: i32,
    pub height: i32,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginWindowSimpleResult {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub visible: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub handle: Option<PluginWindowHandle>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub handles: Option<Vec<PluginWindowHandle>>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ContextMenuItemInput {
    pub id: Option<String>,
    pub label: Option<String>,
    pub r#type: Option<String>,
    pub enabled: Option<bool>,
    pub checked: Option<bool>,
    pub payload: Option<Value>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AnimateToTarget {
    pub x: Option<f64>,
    pub y: Option<f64>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AnimateToOptions {
    pub duration_ms: Option<u64>,
    pub easing: Option<String>,
}

struct RegisteredPlugin {
    windows: HashMap<String, PluginWindowSpec>,
}

struct PoolEntry {
    plugin_id: String,
    win_id: String,
    label: String,
    #[allow(dead_code)]
    spec: PluginWindowSpec,
    state_path: PathBuf,
    visible: bool,
    ignoring: bool,
    cursor_subscribed: bool,
    cursor_interval_ms: u64,
    anim_gen: u64,
}

struct InnerState {
    registered: HashMap<String, RegisteredPlugin>,
    pool: HashMap<String, PoolEntry>,
    by_label: HashMap<String, String>,
    context_menu_payloads: HashMap<String, (String, String, Option<Value>)>,
    sampler_running: bool,
}

pub struct PluginWindowsManager {
    user_data_dir: PathBuf,
    inner: Arc<Mutex<InnerState>>,
    anim_seq: AtomicU64,
}

impl PluginWindowsManager {
    pub fn new(user_data_dir: PathBuf) -> Self {
        Self {
            user_data_dir,
            inner: Arc::new(Mutex::new(InnerState {
                registered: HashMap::new(),
                pool: HashMap::new(),
                by_label: HashMap::new(),
                context_menu_payloads: HashMap::new(),
                sampler_running: false,
            })),
            anim_seq: AtomicU64::new(1),
        }
    }

    pub fn register_plugin(
        &self,
        app: &AppHandle,
        manifest: RegisterPluginManifest,
    ) -> (PluginWindowSimpleResult, Vec<PluginTrayItemSpec>) {
        if !crate::path_safety::is_valid_plugin_id(&manifest.id) {
            return (err_result(&format!("非法的插件 ID：{}", manifest.id)), Vec::new());
        }
        let mut windows_map = HashMap::new();
        let mut default_open = Vec::new();
        let mut tray_items = Vec::new();

        if let Some(contributes) = manifest.contributes {
            if let Some(wins) = contributes.windows {
                for spec in wins {
                    if !crate::path_safety::is_valid_window_id(&spec.id) {
                        return (
                            err_result(&format!("非法的插件窗口 ID：{}", spec.id)),
                            Vec::new(),
                        );
                    }
                    if manifest.builtin && spec.default_visible == Some(true) {
                        return (
                            err_result(&format!("内置插件不得声明 defaultVisible: true（{}）", spec.id)),
                            Vec::new(),
                        );
                    }
                    if !manifest.builtin && spec.default_visible == Some(true) {
                        default_open.push(spec.id.clone());
                    }
                    windows_map.insert(spec.id.clone(), spec);
                }
            }
            if let Some(tray) = contributes.tray {
                for item in &tray {
                    if let Some(target) = item.target.as_deref() {
                        if let Some(win_id) = target.strip_prefix("window:") {
                            if !windows_map.contains_key(win_id) {
                                return (
                                    err_result(&format!(
                                        "contributes.tray 引用了未声明的窗口：{win_id}"
                                    )),
                                    Vec::new(),
                                );
                            }
                        }
                    }
                }
                tray_items = tray;
            }
        }

        if let Ok(mut guard) = self.inner.lock() {
            guard.registered.insert(
                manifest.id.clone(),
                RegisteredPlugin {
                    windows: windows_map,
                },
            );
        }

        for win_id in default_open {
            if self.open(app, &manifest.id, &win_id).ok {
                let _ = self.show(app, &manifest.id, &win_id);
            }
        }

        (
            PluginWindowSimpleResult {
                ok: true,
                visible: None,
                handle: None,
                handles: None,
                error: None,
            },
            tray_items,
        )
    }

    pub fn unregister_plugin(&self, app: &AppHandle, plugin_id: &str) -> PluginWindowSimpleResult {
        self.close_all(app, plugin_id);
        if let Ok(mut guard) = self.inner.lock() {
            guard.registered.remove(plugin_id);
        }
        PluginWindowSimpleResult {
            ok: true,
            visible: None,
            handle: None,
            handles: None,
            error: None,
        }
    }

    /// 清理已被外部关闭或销毁的残留窗口条目，防止永久占用配额槽。
    fn prune_dead(&self, app: &AppHandle) {
        if let Ok(mut guard) = self.inner.lock() {
            let dead_keys: Vec<(String, String)> = guard
                .pool
                .iter()
                .filter(|(_, e)| app.get_webview_window(&e.label).is_none())
                .map(|(k, e)| (k.clone(), e.label.clone()))
                .collect();
            for (key, label) in dead_keys {
                guard.pool.remove(&key);
                guard.by_label.remove(&label);
            }
        }
    }

    pub fn open(&self, app: &AppHandle, plugin_id: &str, win_id: &str) -> PluginWindowSimpleResult {
        if !crate::path_safety::is_valid_plugin_id(plugin_id)
            || !crate::path_safety::is_valid_window_id(win_id)
        {
            return err_result("非法的插件 ID 或窗口 ID");
        }
        self.prune_dead(app);
        let key = window_key(plugin_id, win_id);
        let (spec, label, state_path) = {
            let Ok(guard) = self.inner.lock() else {
                return err_result("窗口状态锁异常");
            };
            if let Some(existing) = guard.pool.get(&key) {
                if app.get_webview_window(&existing.label).is_some() {
                    return PluginWindowSimpleResult {
                        ok: true,
                        visible: None,
                        handle: Some(PluginWindowHandle {
                            plugin_id: existing.plugin_id.clone(),
                            id: existing.win_id.clone(),
                            visible: existing.visible,
                        }),
                        handles: None,
                        error: None,
                    };
                }
            }
            let Some(reg) = guard.registered.get(plugin_id) else {
                return err_result(&format!("插件 {plugin_id} 未注册或未声明窗口能力"));
            };
            let Some(spec) = reg.windows.get(win_id).cloned() else {
                return err_result(&format!(
                    "插件 {plugin_id} 未在 manifest.contributes.windows 中声明窗口 {win_id}"
                ));
            };
            let plugin_count = guard
                .pool
                .values()
                .filter(|e| e.plugin_id == plugin_id)
                .count();
            if plugin_count >= MAX_WINDOWS_PER_PLUGIN {
                return err_result(&format!(
                    "插件 {plugin_id} 打开窗口数已达上限（最多 {MAX_WINDOWS_PER_PLUGIN} 个）"
                ));
            }
            if guard.pool.len() >= MAX_WINDOWS_GLOBAL {
                return err_result(&format!(
                    "全局插件窗口数已达上限（最多 {MAX_WINDOWS_GLOBAL} 个）"
                ));
            }
            let label = make_window_label(plugin_id, win_id);
            if guard.by_label.contains_key(&label) {
                return err_result(&format!("窗口标识冲突：{label}"));
            }
            (
                spec,
                label,
                self.state_file_path(plugin_id, win_id),
            )
        };

        let opts = spec.window.as_ref();
        let width = normalize_dim(opts.and_then(|o| o.width), DEFAULT_WIDTH);
        let height = normalize_dim(opts.and_then(|o| o.height), DEFAULT_HEIGHT);
        let placement = opts
            .and_then(|o| o.placement.as_deref())
            .unwrap_or("bottom-right");

        let (work_x, work_y, work_w, work_h) = primary_work_area(app);
        let initial = resolve_initial_bounds(
            read_saved_bounds(&state_path),
            width,
            height,
            placement,
            work_x,
            work_y,
            work_w,
            work_h,
        );

        let query = format!(
            "plugin-window.html?plugin={}&window={}&entry={}",
            encode_query(&plugin_id),
            encode_query(&win_id),
            encode_query(&spec.entry),
        );

        let transparent = opts.and_then(|o| o.transparent).unwrap_or(true);
        let frame = opts.and_then(|o| o.frame).unwrap_or(false);
        let shadow = opts.and_then(|o| o.has_shadow).unwrap_or(false);
        let resizable = opts.and_then(|o| o.resizable).unwrap_or(false);
        let skip_taskbar = opts.and_then(|o| o.skip_taskbar).unwrap_or(true);
        let always_on_top = opts.and_then(|o| o.always_on_top).unwrap_or(true);
        let focusable = opts.and_then(|o| o.focusable).unwrap_or(false);
        let title = spec.title.as_deref().unwrap_or(win_id);

        let builder = WebviewWindowBuilder::new(app, &label, WebviewUrl::App(PathBuf::from(query)))
            .title(title)
            .inner_size(initial.width as f64, initial.height as f64)
            .position(initial.x as f64, initial.y as f64)
            .transparent(transparent)
            .decorations(frame)
            .shadow(shadow)
            .resizable(resizable)
            .skip_taskbar(skip_taskbar)
            .always_on_top(always_on_top)
            .focused(focusable)
            .visible(false);

        let win = match builder.build() {
            Ok(w) => w,
            Err(err) => return err_result(&format!("创建插件窗口失败：{err}")),
        };

        let click_through_mode = opts
            .and_then(|o| o.click_through.as_deref())
            .unwrap_or("never");
        let initial_ignore = matches!(click_through_mode, "manual" | "always");
        if initial_ignore {
            let _ = win.set_ignore_cursor_events(true);
        }

        if let Ok(mut guard) = self.inner.lock() {
            guard.by_label.insert(label.clone(), key.clone());
            guard.pool.insert(
                key,
                PoolEntry {
                    plugin_id: plugin_id.to_string(),
                    win_id: win_id.to_string(),
                    label,
                    spec,
                    state_path,
                    visible: false,
                    ignoring: initial_ignore,
                    cursor_subscribed: false,
                    cursor_interval_ms: 16,
                    anim_gen: 0,
                },
            );
        }

        PluginWindowSimpleResult {
            ok: true,
            visible: None,
            handle: Some(PluginWindowHandle {
                plugin_id: plugin_id.to_string(),
                id: win_id.to_string(),
                visible: false,
            }),
            handles: None,
            error: None,
        }
    }

    pub fn close(&self, app: &AppHandle, plugin_id: &str, win_id: &str) -> PluginWindowSimpleResult {
        let key = window_key(plugin_id, win_id);
        let removed = self.inner.lock().ok().and_then(|mut g| {
            let entry = g.pool.remove(&key)?;
            g.by_label.remove(&entry.label);
            Some(entry)
        });
        if let Some(entry) = removed {
            if let Some(win) = app.get_webview_window(&entry.label) {
                persist_bounds(&win, &entry.state_path);
                let _ = win.destroy();
            }
        }
        PluginWindowSimpleResult {
            ok: true,
            visible: None,
            handle: None,
            handles: None,
            error: None,
        }
    }

    pub fn close_all(&self, app: &AppHandle, plugin_id: &str) -> PluginWindowSimpleResult {
        let targets: Vec<String> = self
            .inner
            .lock()
            .map(|g| {
                g.pool
                    .values()
                    .filter(|e| e.plugin_id == plugin_id)
                    .map(|e| e.win_id.clone())
                    .collect()
            })
            .unwrap_or_default();
        for win_id in targets {
            self.close(app, plugin_id, &win_id);
        }
        PluginWindowSimpleResult {
            ok: true,
            visible: None,
            handle: None,
            handles: None,
            error: None,
        }
    }

    pub fn close_everything(&self, app: &AppHandle) {
        let pairs: Vec<(String, String)> = self
            .inner
            .lock()
            .map(|g| {
                g.pool
                    .values()
                    .map(|e| (e.plugin_id.clone(), e.win_id.clone()))
                    .collect()
            })
            .unwrap_or_default();
        for (pid, wid) in pairs {
            self.close(app, &pid, &wid);
        }
    }

    pub fn show(&self, app: &AppHandle, plugin_id: &str, win_id: &str) -> PluginWindowSimpleResult {
        let key = window_key(plugin_id, win_id);
        match self.set_visibility_by_key(app, &key, true) {
            Ok(vis) => PluginWindowSimpleResult {
                ok: true,
                visible: Some(vis),
                handle: None,
                handles: None,
                error: None,
            },
            Err(err) => err_result(&err),
        }
    }

    pub fn hide(&self, app: &AppHandle, plugin_id: &str, win_id: &str) -> PluginWindowSimpleResult {
        let key = window_key(plugin_id, win_id);
        let vis = self.set_visibility_by_key(app, &key, false).unwrap_or(false);
        PluginWindowSimpleResult {
            ok: true,
            visible: Some(vis),
            handle: None,
            handles: None,
            error: None,
        }
    }

    pub fn toggle(
        &self,
        app: &AppHandle,
        plugin_id: &str,
        win_id: &str,
    ) -> PluginWindowSimpleResult {
        let key = window_key(plugin_id, win_id);
        let exists_and_visible = self
            .inner
            .lock()
            .ok()
            .and_then(|g| g.pool.get(&key).map(|e| (e.label.clone(), e.visible)));

        match exists_and_visible {
            Some((label, cur_vis)) if app.get_webview_window(&label).is_some() => {
                let vis = self
                    .set_visibility_by_key(app, &key, !cur_vis)
                    .unwrap_or(false);
                PluginWindowSimpleResult {
                    ok: true,
                    visible: Some(vis),
                    handle: None,
                    handles: None,
                    error: None,
                }
            }
            _ => {
                let opened = self.open(app, plugin_id, win_id);
                if !opened.ok {
                    return opened;
                }
                self.show(app, plugin_id, win_id)
            }
        }
    }

    pub fn list(&self, plugin_id: &str) -> PluginWindowSimpleResult {
        let handles: Vec<PluginWindowHandle> = self
            .inner
            .lock()
            .map(|g| {
                g.pool
                    .values()
                    .filter(|e| e.plugin_id == plugin_id)
                    .map(|e| PluginWindowHandle {
                        plugin_id: e.plugin_id.clone(),
                        id: e.win_id.clone(),
                        visible: e.visible,
                    })
                    .collect()
            })
            .unwrap_or_default();
        PluginWindowSimpleResult {
            ok: true,
            visible: None,
            handle: None,
            handles: Some(handles),
            error: None,
        }
    }

    pub fn is_window_visible(&self, plugin_id: &str, win_id: &str) -> bool {
        let key = window_key(plugin_id, win_id);
        self.inner
            .lock()
            .ok()
            .and_then(|g| g.pool.get(&key).map(|e| e.visible))
            .unwrap_or(false)
    }

    pub fn send_command(
        &self,
        app: &AppHandle,
        plugin_id: &str,
        win_id: &str,
        command: &str,
        payload: Option<Value>,
    ) -> PluginWindowSimpleResult {
        let key = window_key(plugin_id, win_id);
        let label = self
            .inner
            .lock()
            .ok()
            .and_then(|g| g.pool.get(&key).map(|e| e.label.clone()));
        let Some(label) = label else {
            return err_result(&format!("窗口未打开：{plugin_id}/{win_id}"));
        };
        let _ = app.emit_to(
            &label,
            "plugin-window:command",
            json!({ "command": command, "payload": payload }),
        );
        PluginWindowSimpleResult {
            ok: true,
            visible: None,
            handle: None,
            handles: None,
            error: None,
        }
    }

    pub fn send_command_to_plugin(
        &self,
        app: &AppHandle,
        plugin_id: &str,
        command: &str,
        payload: Option<Value>,
    ) {
        let labels: Vec<String> = self
            .inner
            .lock()
            .map(|g| {
                g.pool
                    .values()
                    .filter(|e| e.plugin_id == plugin_id)
                    .map(|e| e.label.clone())
                    .collect()
            })
            .unwrap_or_default();
        for label in labels {
            let _ = app.emit_to(
                &label,
                "plugin-window:command",
                json!({ "command": command, "payload": payload }),
            );
        }
    }

    // ── 窗口页内（window.pluginWindowAPI）原语 ──

    pub fn self_set_visible(&self, app: &AppHandle, label: &str, visible: bool) -> bool {
        let Some(key) = self.key_for_label(label) else {
            return false;
        };
        self.set_visibility_by_key(app, &key, visible)
            .unwrap_or(false)
    }

    pub fn self_toggle(&self, app: &AppHandle, label: &str) -> bool {
        let Some(key) = self.key_for_label(label) else {
            return false;
        };
        let cur = self
            .inner
            .lock()
            .ok()
            .and_then(|g| g.pool.get(&key).map(|e| e.visible))
            .unwrap_or(false);
        self.set_visibility_by_key(app, &key, !cur).unwrap_or(false)
    }

    pub fn self_is_visible(&self, label: &str) -> bool {
        let Some(key) = self.key_for_label(label) else {
            return false;
        };
        self.inner
            .lock()
            .ok()
            .and_then(|g| g.pool.get(&key).map(|e| e.visible))
            .unwrap_or(false)
    }

    pub fn self_set_click_through(
        &self,
        window: &WebviewWindow,
        ignore: bool,
    ) -> bool {
        let Some(key) = self.key_for_label(window.label()) else {
            return false;
        };
        if let Ok(mut guard) = self.inner.lock() {
            if let Some(entry) = guard.pool.get_mut(&key) {
                if entry.ignoring == ignore {
                    return true;
                }
                entry.ignoring = ignore;
            }
        }
        window.set_ignore_cursor_events(ignore).is_ok()
    }

    pub fn self_get_bounds(&self, window: &WebviewWindow) -> WindowBounds {
        read_logical_bounds(window)
    }

    pub fn self_set_position(
        &self,
        app: &AppHandle,
        window: &WebviewWindow,
        x: f64,
        y: f64,
    ) -> WindowBounds {
        self.bump_anim_gen(window.label());
        let cur = read_logical_bounds(window);
        if !x.is_finite() || !y.is_finite() {
            return cur;
        }
        let (work_x, work_y, work_w, work_h) = primary_work_area(app);
        let clamped = clamp_bounds(
            WindowBounds {
                x: x.round() as i32,
                y: y.round() as i32,
                width: cur.width,
                height: cur.height,
            },
            work_x,
            work_y,
            work_w,
            work_h,
        );
        let _ = window.set_position(LogicalPosition::new(clamped.x as f64, clamped.y as f64));
        clamped
    }

    pub fn self_begin_drag(&self, window: &WebviewWindow) -> bool {
        self.bump_anim_gen(window.label());
        true
    }

    pub fn self_end_drag(&self, app: &AppHandle, window: &WebviewWindow) -> WindowBounds {
        let cur = read_logical_bounds(window);
        let (work_x, work_y, work_w, work_h) = primary_work_area(app);
        let clamped = clamp_bounds(cur.clone(), work_x, work_y, work_w, work_h);
        if clamped.x != cur.x || clamped.y != cur.y {
            let _ = window.set_position(LogicalPosition::new(clamped.x as f64, clamped.y as f64));
        }
        if let Some(key) = self.key_for_label(window.label()) {
            if let Ok(guard) = self.inner.lock() {
                if let Some(entry) = guard.pool.get(&key) {
                    write_saved_bounds(&entry.state_path, &clamped);
                }
            }
        }
        clamped
    }

    pub async fn self_animate_to(
        &self,
        app: AppHandle,
        window: WebviewWindow,
        target: AnimateToTarget,
        options: Option<AnimateToOptions>,
    ) -> WindowBounds {
        let gen = self.bump_anim_gen(window.label());
        let cur = read_logical_bounds(&window);
        let target_x = target.x.filter(|v| v.is_finite()).unwrap_or(cur.x as f64);
        let target_y = target.y.filter(|v| v.is_finite()).unwrap_or(cur.y as f64);
        let duration_ms = options
            .as_ref()
            .and_then(|o| o.duration_ms)
            .unwrap_or(0)
            .min(10_000);
        let easing = options
            .as_ref()
            .and_then(|o| o.easing.as_deref())
            .unwrap_or("ease-in-out")
            .to_string();

        let (work_x, work_y, work_w, work_h) = primary_work_area(&app);
        if duration_ms == 0 {
            let next = clamp_bounds(
                WindowBounds {
                    x: target_x.round() as i32,
                    y: target_y.round() as i32,
                    width: cur.width,
                    height: cur.height,
                },
                work_x,
                work_y,
                work_w,
                work_h,
            );
            let _ = window.set_position(LogicalPosition::new(next.x as f64, next.y as f64));
            return next;
        }

        let start_x = cur.x as f64;
        let start_y = cur.y as f64;
        let start_time = Instant::now();
        let label = window.label().to_string();
        let mut last = cur;

        loop {
            tokio::time::sleep(Duration::from_millis(16)).await;
            if self.current_anim_gen(&label) != Some(gen) {
                break;
            }
            let raw_t = (start_time.elapsed().as_millis() as f64 / duration_ms as f64).min(1.0);
            let p = easing_progress(raw_t, &easing);
            let next = clamp_bounds(
                WindowBounds {
                    x: (start_x + (target_x - start_x) * p).round() as i32,
                    y: (start_y + (target_y - start_y) * p).round() as i32,
                    width: last.width,
                    height: last.height,
                },
                work_x,
                work_y,
                work_w,
                work_h,
            );
            let _ = window.set_position(LogicalPosition::new(next.x as f64, next.y as f64));
            last = next;
            if raw_t >= 1.0 {
                break;
            }
        }
        last
    }

    pub fn self_cursor_subscribe(
        &self,
        app: &AppHandle,
        label: &str,
        interval_ms: Option<u64>,
    ) -> bool {
        let Some(key) = self.key_for_label(label) else {
            return false;
        };
        let clamped_interval = interval_ms.unwrap_or(16).clamp(8, 250);
        if let Ok(mut guard) = self.inner.lock() {
            if let Some(entry) = guard.pool.get_mut(&key) {
                entry.cursor_subscribed = true;
                entry.cursor_interval_ms = clamped_interval;
            }
        }
        self.ensure_cursor_sampler(app);
        true
    }

    pub fn self_cursor_unsubscribe(&self, label: &str) -> bool {
        let Some(key) = self.key_for_label(label) else {
            return false;
        };
        if let Ok(mut guard) = self.inner.lock() {
            if let Some(entry) = guard.pool.get_mut(&key) {
                entry.cursor_subscribed = false;
            }
        }
        true
    }

    pub fn self_open_context_menu(
        &self,
        app: &AppHandle,
        window: &WebviewWindow,
        items: Vec<ContextMenuItemInput>,
    ) -> bool {
        let label = window.label().to_string();
        let mut payloads_to_store = Vec::new();
        let mut valid_count = 0usize;

        for item in &items {
            if item.r#type.as_deref() == Some("separator") {
                valid_count += 1;
                continue;
            }
            let Some(cmd_id) = item.id.as_deref().map(str::trim).filter(|s| !s.is_empty()) else {
                continue;
            };
            let Some(_text) = item.label.as_deref().filter(|s| !s.is_empty()) else {
                continue;
            };
            let full_menu_id = format!("pctx:{label}:{cmd_id}");
            payloads_to_store.push((
                full_menu_id,
                label.clone(),
                cmd_id.to_string(),
                item.payload.clone(),
            ));
            valid_count += 1;
        }

        if valid_count == 0 {
            return false;
        }

        if let Ok(mut guard) = self.inner.lock() {
            guard
                .context_menu_payloads
                .retain(|_, (lbl, _, _)| lbl != &label);
            for (menu_id, lbl, cmd_id, payload) in payloads_to_store {
                guard
                    .context_menu_payloads
                    .insert(menu_id, (lbl, cmd_id, payload));
            }
        }

        // WebView2 禁止在同步 IPC 回调内重入 Win32 模态菜单循环（TrackPopupMenu），
        // 且无焦点悬浮窗弹出原生菜单前需先置前，因此切出 IPC 回调后投递到主线程执行。
        let app_handle = app.clone();
        let win = window.clone();
        tauri::async_runtime::spawn(async move {
            let app_for_ui = app_handle.clone();
            let _ = app_handle.run_on_main_thread(move || {
                let mut menu_items: Vec<Box<dyn tauri::menu::IsMenuItem<tauri::Wry>>> = Vec::new();
                for item in items {
                    if item.r#type.as_deref() == Some("separator") {
                        if let Ok(sep) = PredefinedMenuItem::separator(&app_for_ui) {
                            menu_items.push(Box::new(sep));
                        }
                        continue;
                    }
                    let Some(cmd_id) = item.id.as_deref().map(str::trim).filter(|s| !s.is_empty())
                    else {
                        continue;
                    };
                    let Some(text) = item.label.as_deref().filter(|s| !s.is_empty()) else {
                        continue;
                    };
                    let full_menu_id = format!("pctx:{label}:{cmd_id}");
                    let enabled = item.enabled.unwrap_or(true);

                    if item.r#type.as_deref() == Some("checkbox") {
                        let checked = item.checked.unwrap_or(false);
                        if let Ok(mi) = CheckMenuItem::with_id(
                            &app_for_ui,
                            &full_menu_id,
                            text,
                            enabled,
                            checked,
                            None::<&str>,
                        ) {
                            menu_items.push(Box::new(mi));
                        }
                    } else if let Ok(mi) =
                        MenuItem::with_id(&app_for_ui, &full_menu_id, text, enabled, None::<&str>)
                    {
                        menu_items.push(Box::new(mi));
                    }
                }

                if menu_items.is_empty() {
                    return;
                }

                let refs: Vec<&dyn tauri::menu::IsMenuItem<tauri::Wry>> =
                    menu_items.iter().map(|b| b.as_ref()).collect();
                let menu = match Menu::with_items(&app_for_ui, &refs) {
                    Ok(m) => m,
                    Err(err) => {
                        eprintln!("[plugin-windows] 构建右键菜单失败：{err}");
                        return;
                    }
                };

                #[cfg(windows)]
                if let Ok(hwnd) = win.hwnd() {
                    unsafe {
                        windows_sys::Win32::UI::WindowsAndMessaging::SetForegroundWindow(
                            hwnd.0 as _,
                        );
                    }
                }

                if let Err(err) = win.popup_menu(&menu) {
                    eprintln!("[plugin-windows] 弹出右键菜单失败：{err}");
                }
            });
        });

        true
    }

    /// 处理窗口右键菜单点击事件（由 `app.on_menu_event` 转发）。
    pub fn handle_context_menu_event(&self, app: &AppHandle, menu_id: &str) -> bool {
        if !menu_id.starts_with("pctx:") {
            return false;
        }
        let found = self
            .inner
            .lock()
            .ok()
            .and_then(|g| g.context_menu_payloads.get(menu_id).cloned());
        if let Some((label, cmd_id, payload)) = found {
            let _ = app.emit_to(
                &label,
                "plugin-window:command",
                json!({ "command": cmd_id, "payload": payload }),
            );
            return true;
        }
        false
    }

    pub fn prefers_reduced_motion(&self) -> bool {
        detect_reduced_motion()
    }

    fn set_visibility_by_key(
        &self,
        app: &AppHandle,
        key: &str,
        visible: bool,
    ) -> Result<bool, String> {
        let label = {
            let guard = self.inner.lock().map_err(|_| "窗口状态锁异常".to_string())?;
            let Some(entry) = guard.pool.get(key) else {
                return Err(format!("窗口未打开：{key}"));
            };
            entry.label.clone()
        };

        let Some(win) = app.get_webview_window(&label) else {
            self.prune_dead(app);
            return Err(format!("窗口已销毁：{key}"));
        };
        if let Ok(mut guard) = self.inner.lock() {
            if let Some(entry) = guard.pool.get_mut(key) {
                entry.visible = visible;
            }
        }
        if visible {
            let _ = win.show();
            self.ensure_cursor_sampler(app);
        } else {
            let _ = win.hide();
        }
        let _ = app.emit_to(&label, "plugin-window:visibility", visible);
        Ok(visible)
    }

    fn ensure_cursor_sampler(&self, app: &AppHandle) {
        struct SamplerResetGuard(Arc<Mutex<InnerState>>);
        impl Drop for SamplerResetGuard {
            fn drop(&mut self) {
                let mut guard = self.0.lock().unwrap_or_else(|e| e.into_inner());
                guard.sampler_running = false;
            }
        }

        let should_spawn = {
            let Ok(mut guard) = self.inner.lock() else {
                return;
            };
            let has_active = guard
                .pool
                .values()
                .any(|e| e.visible && e.cursor_subscribed);
            if !has_active || guard.sampler_running {
                false
            } else {
                guard.sampler_running = true;
                true
            }
        };

        if !should_spawn {
            return;
        }

        let inner = Arc::clone(&self.inner);
        let app_handle = app.clone();
        tauri::async_runtime::spawn(async move {
            let _reset_guard = SamplerResetGuard(Arc::clone(&inner));
            loop {
                let (targets, interval_ms) = {
                    let Ok(guard) = inner.lock() else {
                        break;
                    };
                    let mut active = Vec::new();
                    let mut min_interval = 16u64;
                    for entry in guard.pool.values() {
                        if entry.visible && entry.cursor_subscribed {
                            active.push(entry.label.clone());
                            min_interval = min_interval.min(entry.cursor_interval_ms);
                        }
                    }
                    if active.is_empty() {
                        break;
                    }
                    (active, min_interval.max(8))
                };

                if let Some((x, y)) = get_logical_cursor_pos(&app_handle) {
                    let pt = json!({ "x": x, "y": y });
                    for label in targets {
                        let _ = app_handle.emit_to(&label, "plugin-window:cursor", pt.clone());
                    }
                }

                tokio::time::sleep(Duration::from_millis(interval_ms)).await;
            }
        });
    }

    fn key_for_label(&self, label: &str) -> Option<String> {
        self.inner
            .lock()
            .ok()
            .and_then(|g| g.by_label.get(label).cloned())
    }

    fn bump_anim_gen(&self, label: &str) -> u64 {
        let gen = self.anim_seq.fetch_add(1, Ordering::Relaxed);
        if let Ok(mut guard) = self.inner.lock() {
            if let Some(key) = guard.by_label.get(label).cloned() {
                if let Some(entry) = guard.pool.get_mut(&key) {
                    entry.anim_gen = gen;
                }
            }
        }
        gen
    }

    fn current_anim_gen(&self, label: &str) -> Option<u64> {
        let guard = self.inner.lock().ok()?;
        let key = guard.by_label.get(label)?;
        guard.pool.get(key).map(|e| e.anim_gen)
    }

    fn state_file_path(&self, plugin_id: &str, win_id: &str) -> PathBuf {
        self.user_data_dir
            .join("plugin-window-state")
            .join(plugin_id)
            .join(format!("{win_id}.json"))
    }
}

fn window_key(plugin_id: &str, win_id: &str) -> String {
    format!("{plugin_id}:{win_id}")
}

/// 使用 `__` 作为无歧义分隔符（`plugin_id` 不含 `_`，`win_id` 禁止 `__`），彻底消除跨插件 label 碰撞。
fn make_window_label(plugin_id: &str, win_id: &str) -> String {
    let safe_plugin = plugin_id.replace('.', "_");
    format!("plugin-win-{safe_plugin}__{win_id}")
}

fn normalize_dim(raw: Option<f64>, fallback: f64) -> f64 {
    match raw {
        Some(v) if v.is_finite() && v >= 32.0 => v.min(MAX_DIMENSION).round(),
        _ => fallback,
    }
}

fn primary_work_area(app: &AppHandle) -> (i32, i32, i32, i32) {
    if let Ok(Some(mon)) = app.primary_monitor() {
        let scale = mon.scale_factor();
        let area = mon.work_area();
        return (
            (area.position.x as f64 / scale).round() as i32,
            (area.position.y as f64 / scale).round() as i32,
            (area.size.width as f64 / scale).round() as i32,
            (area.size.height as f64 / scale).round() as i32,
        );
    }
    (0, 0, 1920, 1040)
}

#[allow(clippy::too_many_arguments)]
fn resolve_initial_bounds(
    saved: Option<WindowBounds>,
    width: f64,
    height: f64,
    placement: &str,
    work_x: i32,
    work_y: i32,
    work_w: i32,
    work_h: i32,
) -> WindowBounds {
    let w = width.round() as i32;
    let h = height.round() as i32;
    if let Some(prev) = saved {
        return clamp_bounds(
            WindowBounds {
                x: prev.x,
                y: prev.y,
                width: w,
                height: h,
            },
            work_x,
            work_y,
            work_w,
            work_h,
        );
    }
    let m = EDGE_MARGIN as i32;
    let (x, y) = match placement {
        "top-left" => (work_x + m, work_y + m),
        "top-right" => (work_x + work_w - w - m, work_y + m),
        "bottom-left" => (work_x + m, work_y + work_h - h - m),
        "center" => (work_x + (work_w - w) / 2, work_y + (work_h - h) / 2),
        _ => (work_x + work_w - w - m, work_y + work_h - h - m),
    };
    clamp_bounds(
        WindowBounds {
            x,
            y,
            width: w,
            height: h,
        },
        work_x,
        work_y,
        work_w,
        work_h,
    )
}

fn clamp_bounds(
    mut b: WindowBounds,
    work_x: i32,
    work_y: i32,
    work_w: i32,
    work_h: i32,
) -> WindowBounds {
    let max_x = work_x + (work_w - b.width).max(0);
    let max_y = work_y + (work_h - b.height).max(0);
    b.x = b.x.clamp(work_x, max_x);
    b.y = b.y.clamp(work_y, max_y);
    b
}

fn read_logical_bounds(window: &WebviewWindow) -> WindowBounds {
    let scale = window.scale_factor().unwrap_or(1.0);
    let pos = window
        .outer_position()
        .map(|p| p.to_logical::<f64>(scale))
        .unwrap_or(LogicalPosition::new(0.0, 0.0));
    let size = window
        .inner_size()
        .map(|s| s.to_logical::<f64>(scale))
        .unwrap_or(LogicalSize::new(DEFAULT_WIDTH, DEFAULT_HEIGHT));
    WindowBounds {
        x: pos.x.round() as i32,
        y: pos.y.round() as i32,
        width: size.width.round() as i32,
        height: size.height.round() as i32,
    }
}

fn read_saved_bounds(path: &PathBuf) -> Option<WindowBounds> {
    let raw = fs::read_to_string(path).ok()?;
    serde_json::from_str(&raw).ok()
}

fn write_saved_bounds(path: &PathBuf, bounds: &WindowBounds) {
    if let Some(parent) = path.parent() {
        let _ = fs::create_dir_all(parent);
    }
    let payload = json!({
        "x": bounds.x,
        "y": bounds.y,
        "width": bounds.width,
        "height": bounds.height,
        "updatedAt": chrono::Utc::now().to_rfc3339(),
    });
    if let Ok(json_str) = serde_json::to_string_pretty(&payload) {
        let _ = fs::write(path, json_str);
    }
}

fn persist_bounds(window: &WebviewWindow, path: &PathBuf) {
    let b = read_logical_bounds(window);
    write_saved_bounds(path, &b);
}

fn easing_progress(t: f64, easing: &str) -> f64 {
    match easing {
        "linear" => t,
        "ease-in" => t * t,
        "ease-out" => 1.0 - (1.0 - t) * (1.0 - t),
        _ => {
            if t < 0.5 {
                2.0 * t * t
            } else {
                1.0 - (-2.0 * t + 2.0).powi(2) / 2.0
            }
        }
    }
}

fn encode_query(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for byte in input.bytes() {
        if byte.is_ascii_alphanumeric() || matches!(byte, b'-' | b'_' | b'.' | b'~') {
            out.push(byte as char);
        } else {
            out.push_str(&format!("%{byte:02X}"));
        }
    }
    out
}

fn err_result(msg: &str) -> PluginWindowSimpleResult {
    PluginWindowSimpleResult {
        ok: false,
        visible: None,
        handle: None,
        handles: None,
        error: Some(msg.to_string()),
    }
}

#[cfg(windows)]
fn get_logical_cursor_pos(app: &AppHandle) -> Option<(i32, i32)> {
    use windows_sys::Win32::Foundation::POINT;
    use windows_sys::Win32::UI::WindowsAndMessaging::GetCursorPos;

    let mut pt = POINT { x: 0, y: 0 };
    let ok = unsafe { GetCursorPos(&mut pt) };
    if ok == 0 {
        return None;
    }
    let scale = app
        .primary_monitor()
        .ok()
        .flatten()
        .map(|m| m.scale_factor())
        .unwrap_or(1.0);
    Some((
        (pt.x as f64 / scale).round() as i32,
        (pt.y as f64 / scale).round() as i32,
    ))
}

#[cfg(not(windows))]
fn get_logical_cursor_pos(_app: &AppHandle) -> Option<(i32, i32)> {
    None
}

#[cfg(windows)]
fn detect_reduced_motion() -> bool {
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        SystemParametersInfoW, SPI_GETCLIENTAREAANIMATION,
    };
    let mut enabled: i32 = 1;
    let ok = unsafe {
        SystemParametersInfoW(
            SPI_GETCLIENTAREAANIMATION,
            0,
            (&mut enabled as *mut i32).cast(),
            0,
        )
    };
    ok != 0 && enabled == 0
}

#[cfg(not(windows))]
fn detect_reduced_motion() -> bool {
    false
}
