//! 系统托盘与插件托盘菜单贡献。

use std::collections::HashMap;
use std::sync::{Arc, Mutex};

use tauri::menu::{CheckMenuItem, Menu, MenuItem, PredefinedMenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIcon, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Manager};

use crate::plugin_windows::{PluginTrayItemSpec, PluginWindowsManager};

const TRAY_ID: &str = "lingxi-tray";
const MENU_SHOW_MAIN: &str = "host-tray:show-main";
const MENU_QUIT_APP: &str = "host-tray:quit-app";

#[derive(Clone)]
enum TrayAction {
    ToggleWindow { plugin_id: String, win_id: String },
    SendCommand { plugin_id: String, command: String },
}

struct TrayInner {
    tray: Option<TrayIcon>,
    by_plugin: HashMap<String, Vec<PluginTrayItemSpec>>,
    actions: HashMap<String, TrayAction>,
}

pub struct TrayManager {
    inner: Mutex<TrayInner>,
    plugin_windows: Arc<PluginWindowsManager>,
}

impl TrayManager {
    pub fn new(plugin_windows: Arc<PluginWindowsManager>) -> Self {
        Self {
            inner: Mutex::new(TrayInner {
                tray: None,
                by_plugin: HashMap::new(),
                actions: HashMap::new(),
            }),
            plugin_windows,
        }
    }

    pub fn setup(
        self: &Arc<Self>,
        app: &AppHandle,
        on_quit: impl Fn(&AppHandle) + Send + Sync + 'static,
    ) -> Result<(), String> {
        let menu = self.build_menu(app)?;
        let this = Arc::clone(self);

        let mut builder = TrayIconBuilder::with_id(TRAY_ID)
            .menu(&menu)
            .tooltip("LX")
            .show_menu_on_left_click(false)
            .on_menu_event(move |app_handle, event| {
                let id = event.id().as_ref();
                match id {
                    MENU_SHOW_MAIN => show_main_window(app_handle),
                    MENU_QUIT_APP => on_quit(app_handle),
                    other => {
                        let action = this
                            .inner
                            .lock()
                            .ok()
                            .and_then(|g| g.actions.get(other).cloned());
                        if let Some(act) = action {
                            match act {
                                TrayAction::ToggleWindow { plugin_id, win_id } => {
                                    // 托盘菜单回调运行在主线程，toggle 可能触发 WebviewWindowBuilder::build()，
                                    // 在 Windows WebView2 下必须切出主线程执行以避免事件循环死锁。
                                    let tray_mgr = Arc::clone(&this);
                                    let app_clone = app_handle.clone();
                                    tauri::async_runtime::spawn_blocking(move || {
                                        tray_mgr.plugin_windows.toggle(
                                            &app_clone,
                                            &plugin_id,
                                            &win_id,
                                        );
                                        tray_mgr.refresh(&app_clone);
                                    });
                                }
                                TrayAction::SendCommand { plugin_id, command } => {
                                    this.plugin_windows.send_command_to_plugin(
                                        app_handle, &plugin_id, &command, None,
                                    );
                                }
                            }
                        }
                    }
                }
            })
            .on_tray_icon_event(|tray, event| {
                if let TrayIconEvent::Click {
                    button: MouseButton::Left,
                    button_state: MouseButtonState::Up,
                    ..
                } = event
                {
                    show_main_window(tray.app_handle());
                }
            });

        if let Some(icon) = app.default_window_icon().cloned() {
            builder = builder.icon(icon);
        }

        let icon = builder.build(app).map_err(|e| e.to_string())?;
        if let Ok(mut guard) = self.inner.lock() {
            guard.tray = Some(icon);
        }
        Ok(())
    }

    pub fn set_plugin_items(
        &self,
        app: &AppHandle,
        plugin_id: &str,
        items: Vec<PluginTrayItemSpec>,
    ) {
        if let Ok(mut guard) = self.inner.lock() {
            if items.is_empty() {
                guard.by_plugin.remove(plugin_id);
            } else {
                guard.by_plugin.insert(plugin_id.to_string(), items);
            }
        }
        self.refresh(app);
    }

    pub fn remove_plugin_items(&self, app: &AppHandle, plugin_id: &str) {
        if let Ok(mut guard) = self.inner.lock() {
            guard.by_plugin.remove(plugin_id);
        }
        self.refresh(app);
    }

    pub fn refresh(&self, app: &AppHandle) {
        let Ok(menu) = self.build_menu(app) else {
            return;
        };
        let tray = self.inner.lock().ok().and_then(|g| g.tray.clone());
        if let Some(tray) = tray {
            let _ = tray.set_menu(Some(menu));
        }
    }

    fn build_menu(&self, app: &AppHandle) -> Result<Menu<tauri::Wry>, String> {
        let snapshot: Vec<(String, Vec<PluginTrayItemSpec>)> = self
            .inner
            .lock()
            .map(|g| {
                let mut pairs: Vec<_> = g
                    .by_plugin
                    .iter()
                    .map(|(k, v)| (k.clone(), v.clone()))
                    .collect();
                pairs.sort_by(|a, b| a.0.cmp(&b.0));
                pairs
            })
            .unwrap_or_default();

        let mut items: Vec<Box<dyn tauri::menu::IsMenuItem<tauri::Wry>>> = Vec::new();
        let mut actions: HashMap<String, TrayAction> = HashMap::new();

        items.push(Box::new(
            MenuItem::with_id(app, MENU_SHOW_MAIN, "显示界面", true, None::<&str>)
                .map_err(|e| e.to_string())?,
        ));

        for (plugin_id, tray_specs) in snapshot {
            if tray_specs.is_empty() {
                continue;
            }
            items.push(Box::new(
                PredefinedMenuItem::separator(app).map_err(|e| e.to_string())?,
            ));
            for spec in tray_specs {
                if spec.r#type.as_deref() == Some("separator") {
                    items.push(Box::new(
                        PredefinedMenuItem::separator(app).map_err(|e| e.to_string())?,
                    ));
                    continue;
                }
                let Some(item_id) = spec.id.as_deref().filter(|s| !s.is_empty()) else {
                    continue;
                };
                let Some(label) = spec.label.as_deref().filter(|s| !s.is_empty()) else {
                    continue;
                };
                let target = spec.target.as_deref().unwrap_or("");
                let menu_id = format!("plugin-tray:{plugin_id}:{item_id}");

                if let Some(win_id) = target.strip_prefix("window:") {
                    actions.insert(
                        menu_id.clone(),
                        TrayAction::ToggleWindow {
                            plugin_id: plugin_id.clone(),
                            win_id: win_id.to_string(),
                        },
                    );
                    if spec.r#type.as_deref() == Some("checkbox") {
                        let checked = self.plugin_windows.is_window_visible(&plugin_id, win_id);
                        items.push(Box::new(
                            CheckMenuItem::with_id(app, &menu_id, label, true, checked, None::<&str>)
                                .map_err(|e| e.to_string())?,
                        ));
                    } else {
                        items.push(Box::new(
                            MenuItem::with_id(app, &menu_id, label, true, None::<&str>)
                                .map_err(|e| e.to_string())?,
                        ));
                    }
                } else if let Some(command) = target.strip_prefix("command:") {
                    actions.insert(
                        menu_id.clone(),
                        TrayAction::SendCommand {
                            plugin_id: plugin_id.clone(),
                            command: command.to_string(),
                        },
                    );
                    items.push(Box::new(
                        MenuItem::with_id(app, &menu_id, label, true, None::<&str>)
                            .map_err(|e| e.to_string())?,
                    ));
                }
            }
        }

        items.push(Box::new(
            PredefinedMenuItem::separator(app).map_err(|e| e.to_string())?,
        ));
        items.push(Box::new(
            MenuItem::with_id(app, MENU_QUIT_APP, "彻底退出", true, None::<&str>)
                .map_err(|e| e.to_string())?,
        ));

        if let Ok(mut guard) = self.inner.lock() {
            guard.actions = actions;
        }

        let refs: Vec<&dyn tauri::menu::IsMenuItem<tauri::Wry>> =
            items.iter().map(|b| b.as_ref()).collect();
        Menu::with_items(app, &refs).map_err(|e| e.to_string())
    }
}

fn show_main_window(app: &AppHandle) {
    if let Some(win) = app.get_window("main") {
        if win.is_minimized().unwrap_or(false) {
            let _ = win.unminimize();
        }
        let _ = win.show();
        let _ = win.set_focus();
    }
}
