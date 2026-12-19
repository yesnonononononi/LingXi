//! 自绘无焦点置顶通知窗口管理器。

use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Emitter, Manager, PhysicalPosition, WebviewUrl, WebviewWindowBuilder};
use tokio::sync::oneshot;

const WIDTH: f64 = 384.0;
const HEIGHT: f64 = 96.0;
const GLOW_PAD: f64 = 22.0;
const GAP: f64 = 8.0;
const MARGIN: f64 = 14.0;
const MAX_VISIBLE: usize = 4;
const DEFAULT_DURATION_MS: u64 = 9000;
const TITLE_MAX: usize = 120;
const BODY_MAX: usize = 240;

const KNOWN_KINDS: &[&str] = &["completed", "failed", "cancelled", "suspended"];
const KNOWN_SOUNDS: &[&str] = &["none", "chime", "marimba", "bell", "pop"];

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NotifyRequest {
    pub title: Option<String>,
    pub body: Option<String>,
    pub session_id: Option<serde_json::Value>,
    pub kind: Option<String>,
    pub duration: Option<u64>,
    pub theme: Option<String>,
    pub sound: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct NotificationDataPayload {
    id: u64,
    title: String,
    body: String,
    kind: String,
    theme: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    sound: Option<String>,
    duration: u64,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct NotificationActivatePayload {
    session_id: Option<String>,
    kind: Option<String>,
}

struct ActiveNotification {
    label: String,
    session_id: Option<String>,
    kind: String,
    duration_ms: u64,
    cancel_timer: Option<oneshot::Sender<()>>,
}

pub struct NotificationManager {
    seq: AtomicU64,
    active: Mutex<Vec<ActiveNotification>>,
}

impl NotificationManager {
    pub fn new() -> Self {
        Self {
            seq: AtomicU64::new(1),
            active: Mutex::new(Vec::new()),
        }
    }

    pub fn show(self: &Arc<Self>, app: &AppHandle, req: NotifyRequest) -> bool {
        let id = self.seq.fetch_add(1, Ordering::Relaxed);
        let label = format!("notification-{id}");

        let title = req
            .title
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(|s| s.chars().take(TITLE_MAX).collect::<String>())
            .unwrap_or_else(|| "LX".to_string());
        let body = req
            .body
            .as_deref()
            .unwrap_or("")
            .chars()
            .take(BODY_MAX)
            .collect::<String>();
        let session_id = req.session_id.and_then(|v| match v {
            serde_json::Value::String(s) if !s.is_empty() => Some(s),
            serde_json::Value::Number(n) => Some(n.to_string()),
            _ => None,
        });
        let kind = req
            .kind
            .as_deref()
            .filter(|k| KNOWN_KINDS.contains(k))
            .unwrap_or("completed")
            .to_string();
        let duration = req.duration.filter(|&d| d > 0).unwrap_or(DEFAULT_DURATION_MS);
        let theme = if req.theme.as_deref() == Some("light") {
            "light".to_string()
        } else {
            "dark".to_string()
        };
        let sound = req
            .sound
            .as_deref()
            .filter(|s| KNOWN_SOUNDS.contains(s))
            .map(str::to_string);

        let win_w = WIDTH + GLOW_PAD * 2.0;
        let win_h = HEIGHT + GLOW_PAD * 2.0;

        let url = WebviewUrl::App("notification.html".into());
        let builder = WebviewWindowBuilder::new(app, &label, url)
            .title("LingXi Notification")
            .inner_size(win_w, win_h)
            .decorations(false)
            .transparent(true)
            .shadow(false)
            .resizable(false)
            .always_on_top(true)
            .skip_taskbar(true)
            .focused(false)
            .visible(false);

        let Ok(win) = builder.build() else {
            return false;
        };

        // 超过堆叠上限时移除最旧的一条
        let evicted = {
            let mut guard = self.active.lock().unwrap();
            let mut old_label = None;
            while guard.len() >= MAX_VISIBLE {
                if let Some(removed) = guard.pop() {
                    if let Some(tx) = removed.cancel_timer {
                        let _ = tx.send(());
                    }
                    old_label = Some(removed.label);
                }
            }
            guard.insert(
                0,
                ActiveNotification {
                    label: label.clone(),
                    session_id,
                    kind: kind.clone(),
                    duration_ms: duration,
                    cancel_timer: None,
                },
            );
            old_label
        };

        if let Some(old) = evicted {
            if let Some(w) = app.get_webview_window(&old) {
                let _ = w.close();
            }
        }

        self.layout(app);
        let _ = win.show();

        // 稍作延迟推送数据，确保 notification.html 监听已就绪
        let payload = NotificationDataPayload {
            id,
            title,
            body,
            kind,
            theme,
            sound,
            duration,
        };
        let app_clone = app.clone();
        let label_clone = label.clone();
        tauri::async_runtime::spawn(async move {
            tokio::time::sleep(Duration::from_millis(120)).await;
            let _ = app_clone.emit_to(&label_clone, "notification:data", payload);
        });

        self.arm_timer(app, &label, duration);
        true
    }

    pub fn set_hover(self: &Arc<Self>, app: &AppHandle, label: &str, hovered: bool) -> bool {
        let duration_to_arm = {
            let mut guard = self.active.lock().unwrap();
            let Some(item) = guard.iter_mut().find(|n| n.label == label) else {
                return false;
            };
            if hovered {
                if let Some(tx) = item.cancel_timer.take() {
                    let _ = tx.send(());
                }
                None
            } else {
                Some(item.duration_ms)
            }
        };
        if let Some(ms) = duration_to_arm {
            self.arm_timer(app, label, ms);
        }
        true
    }

    pub fn activate(&self, app: &AppHandle, label: &str) -> bool {
        let info = {
            let mut guard = self.active.lock().unwrap();
            if let Some(pos) = guard.iter().position(|n| n.label == label) {
                let item = guard.remove(pos);
                if let Some(tx) = item.cancel_timer {
                    let _ = tx.send(());
                }
                Some((item.session_id, item.kind))
            } else {
                None
            }
        };

        if let Some(w) = app.get_webview_window(label) {
            let _ = w.close();
        }
        self.layout(app);

        if let Some(main) = app.get_window("main") {
            let _ = main.unminimize();
            let _ = main.show();
            let _ = main.set_focus();
        }
        if let Some((session_id, kind)) = info {
            let _ = app.emit_to(
                "main",
                "notification:activate",
                NotificationActivatePayload {
                    session_id,
                    kind: Some(kind),
                },
            );
            return true;
        }
        false
    }

    pub fn dismiss(&self, app: &AppHandle, label: &str) -> bool {
        let existed = {
            let mut guard = self.active.lock().unwrap();
            if let Some(pos) = guard.iter().position(|n| n.label == label) {
                let item = guard.remove(pos);
                if let Some(tx) = item.cancel_timer {
                    let _ = tx.send(());
                }
                true
            } else {
                false
            }
        };
        if let Some(w) = app.get_webview_window(label) {
            let _ = w.close();
        }
        self.layout(app);
        existed
    }

    fn arm_timer(self: &Arc<Self>, app: &AppHandle, label: &str, duration_ms: u64) {
        let (tx, rx) = oneshot::channel::<()>();
        {
            let mut guard = self.active.lock().unwrap();
            if let Some(item) = guard.iter_mut().find(|n| n.label == label) {
                if let Some(prev) = item.cancel_timer.replace(tx) {
                    let _ = prev.send(());
                }
            } else {
                return;
            }
        }
        let mgr = Arc::clone(self);
        let app_clone = app.clone();
        let label_owned = label.to_string();
        tauri::async_runtime::spawn(async move {
            tokio::select! {
                _ = tokio::time::sleep(Duration::from_millis(duration_ms)) => {
                    mgr.dismiss(&app_clone, &label_owned);
                }
                _ = rx => {}
            }
        });
    }

    fn layout(&self, app: &AppHandle) {
        let monitor = app
            .get_window("main")
            .and_then(|w| w.current_monitor().ok().flatten())
            .or_else(|| app.primary_monitor().ok().flatten());
        let Some(mon) = monitor else { return };
        let scale = mon.scale_factor();
        let work = mon.work_area();

        let win_w = ((WIDTH + GLOW_PAD * 2.0) * scale).round() as i32;
        let win_h = ((HEIGHT + GLOW_PAD * 2.0) * scale).round() as i32;
        let pad = (GLOW_PAD * scale).round() as i32;
        let margin = (MARGIN * scale).round() as i32;
        let gap = (GAP * scale).round() as i32;
        let step = win_h + gap;

        let labels: Vec<String> = {
            let guard = self.active.lock().unwrap();
            guard.iter().map(|n| n.label.clone()).collect()
        };

        for (index, label) in labels.iter().enumerate() {
            if let Some(win) = app.get_webview_window(label) {
                let x = work.position.x + work.size.width as i32 - margin - win_w + pad;
                let y = work.position.y + work.size.height as i32 - margin - win_h + pad
                    - (index as i32) * step;
                let _ = win.set_position(PhysicalPosition::new(x, y));
            }
        }
    }
}
