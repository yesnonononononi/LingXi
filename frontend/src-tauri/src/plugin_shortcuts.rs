//! 插件系统级全局快捷键。

use std::sync::Mutex;

use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Emitter};
use tauri_plugin_global_shortcut::{GlobalShortcutExt, ShortcutState};

const MAX_ENTRIES: usize = 64;

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SystemShortcutEntry {
    pub id: String,
    pub accelerator: String,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncShortcutsResult {
    pub ok: bool,
    pub failed: Vec<String>,
}

pub struct PluginShortcutsManager {
    registered: Mutex<Vec<String>>,
}

impl PluginShortcutsManager {
    pub fn new() -> Self {
        Self {
            registered: Mutex::new(Vec::new()),
        }
    }

    pub fn sync_system(
        &self,
        app: &AppHandle,
        entries: Vec<SystemShortcutEntry>,
    ) -> SyncShortcutsResult {
        self.unregister_all(app);
        let mut newly_registered = Vec::new();
        let mut failed = Vec::new();

        for entry in entries.into_iter().take(MAX_ENTRIES) {
            let id = entry.id.trim().to_string();
            let accel = normalize_accelerator(entry.accelerator.trim());
            if id.is_empty() || accel.is_empty() {
                continue;
            }
            let action_id = id.clone();
            let res = app.global_shortcut().on_shortcut(
                accel.as_str(),
                move |app_handle, _shortcut, event| {
                    if matches!(event.state, ShortcutState::Pressed) {
                        let _ = app_handle.emit("plugin-shortcuts:triggered", action_id.clone());
                    }
                },
            );
            if res.is_ok() {
                newly_registered.push(accel);
            } else {
                failed.push(id);
            }
        }

        if let Ok(mut guard) = self.registered.lock() {
            *guard = newly_registered;
        }

        SyncShortcutsResult { ok: true, failed }
    }

    pub fn unregister_all(&self, app: &AppHandle) {
        let prev = self
            .registered
            .lock()
            .map(|mut g| std::mem::take(&mut *g))
            .unwrap_or_default();
        for accel in prev {
            let _ = app.global_shortcut().unregister(accel.as_str());
        }
    }
}

/// 将 Electron accelerator 规范化为 Tauri `global-shortcut` 可解析的快捷键串。
fn normalize_accelerator(raw: &str) -> String {
    if raw.is_empty() {
        return String::new();
    }
    raw.split('+')
        .map(|part| match part.trim() {
            "CommandOrControl" | "CmdOrCtrl" => "CmdOrCtrl",
            "Command" | "Cmd" | "Super" | "Meta" => "Super",
            "Control" | "Ctrl" => "Ctrl",
            "Option" | "Alt" => "Alt",
            "Return" => "Enter",
            "Esc" => "Escape",
            "Plus" => "Equal",
            other => other,
        })
        .collect::<Vec<_>>()
        .join("+")
}
