//! 前端插件管理器。
//!
//! 负责插件清单校验、内置/用户目录合并、加载前体检、入口与资源读取、目录/ZIP 安装、刷新与卸载。

use std::collections::{HashMap, HashSet};
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::Mutex;

use base64::engine::general_purpose::STANDARD as BASE64_STD;
use base64::Engine;
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};
use sha2::{Digest, Sha256};
use tauri::AppHandle;
use tauri_plugin_dialog::DialogExt;
use tauri_plugin_opener::OpenerExt;
use zip::ZipArchive;

use crate::path_safety::{
    host_log, is_valid_plugin_id, is_valid_window_id, normalize_lexical, sanitize_relative_path,
};
use crate::plugin_runtime::TERMINAL_RUNTIME_PLUGIN_ID;

const SUPPORTED_SCHEMA_VERSION: u64 = 3;
const MAX_ENTRY_BYTES: u64 = 5 * 1024 * 1024;
const MAX_STYLE_BYTES: u64 = 1024 * 1024;
const MAX_ASSET_BYTES: u64 = 10 * 1024 * 1024;
const SOURCE_META_FILE: &str = ".source.json";
const ZIP_INTEGRITY_FILE: &str = "integrity.json";
const BUILTIN_ZIP_SHA_FILE: &str = ".zip.sha256";
const ALLOWED_CONTRIBUTES_KEYS: &[&str] = &[
    "themes",
    "commands",
    "keybindings",
    "canvasImage",
    "windows",
    "tray",
    "settings",
];
const MAX_DEP_SCAN_FILES: usize = 4000;
const MAX_ZIP_ENTRIES: usize = 20_000;
const MAX_ZIP_FILE_BYTES: u64 = 256 * 1024 * 1024;
const MAX_ZIP_TOTAL_BYTES: u64 = 512 * 1024 * 1024;

const KNOWN_PERMISSIONS: &[&str] = &["native", "window", "storage", "slots", "settings", "mcp"];
const CONFIRMABLE_PERMISSIONS: &[&str] = &["native", "window", "mcp"];

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginRuntimeDecl {
    pub node: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginEngineDecl {
    pub electron: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct InstalledPluginManifest {
    pub schema_version: u64,
    pub id: String,
    pub name: String,
    pub version: String,
    pub main: Option<String>,
    pub styles: Option<String>,
    pub host_api_version: String,
    pub publisher: String,
    pub description: String,
    pub author: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub contributes: Option<Value>,
    pub module: String,
    pub dependencies: HashMap<String, String>,
    pub runtime: Option<PluginRuntimeDecl>,
    pub engine: PluginEngineDecl,
    pub permissions: Vec<String>,
    pub builtin: bool,
    pub legacy_v2: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub removable: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub source_type: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub source_dir: Option<String>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginDepInspect {
    pub declared: String,
    pub actual: Option<String>,
    pub path: String,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginRuntimeInspect {
    pub entry: String,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginInspectError {
    pub code: String,
    pub message: String,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginInspectResult {
    pub ok: bool,
    pub manifest: Option<InstalledPluginManifest>,
    pub deps: HashMap<String, PluginDepInspect>,
    pub runtime: Option<PluginRuntimeInspect>,
    pub native_binary: bool,
    pub warnings: Vec<String>,
    pub errors: Vec<PluginInspectError>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub builtin: Option<bool>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginPackagePreview {
    pub manifest: InstalledPluginManifest,
    pub zip_path: String,
    pub entry_count: usize,
    pub total_bytes: u64,
    pub has_integrity: bool,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginsListResponse {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub plugins: Option<Vec<InstalledPluginManifest>>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginInspectResponse {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub inspect: Option<PluginInspectResult>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginReadEntryResponse {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub manifest: Option<InstalledPluginManifest>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub source: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub styles: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginReadAssetRequest {
    pub id: String,
    pub path: String,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginReadAssetResponse {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub data_url: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginInstallResponse {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub canceled: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub manifest: Option<InstalledPluginManifest>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginPickZipResponse {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub canceled: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub preview: Option<PluginPackagePreview>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginSimpleResponse {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
struct SourceMeta {
    #[serde(default)]
    r#type: String,
    #[serde(default)]
    source_dir: String,
    #[serde(default)]
    zip_path: String,
    #[serde(default)]
    zip_sha256: String,
    #[serde(default)]
    permissions: Vec<String>,
    #[serde(default)]
    installed_at: String,
}

pub struct PluginsManager {
    plugins_root: PathBuf,
    builtin_root: Option<PathBuf>,
    pending_zip_path: Mutex<String>,
}

impl PluginsManager {
    pub fn new(user_data_dir: PathBuf, builtin_root: Option<PathBuf>) -> Self {
        Self {
            plugins_root: user_data_dir.join("plugins"),
            builtin_root,
            pending_zip_path: Mutex::new(String::new()),
        }
    }

    pub fn list(&self) -> PluginsListResponse {
        let builtin_ids = self.list_builtin_ids();
        let mut plugins = self.list_builtin_plugins();
        for item in self.list_installed_plugins() {
            if !builtin_ids.contains(&item.id) {
                plugins.push(item);
            }
        }
        PluginsListResponse {
            ok: true,
            plugins: Some(plugins),
            error: None,
        }
    }

    pub fn inspect(&self, plugin_id: &str) -> PluginInspectResponse {
        match self.resolve_plugin_dir(plugin_id) {
            Ok((dir, builtin)) => {
                let mut result = inspect_plugin_at(&dir);
                result.builtin = Some(builtin);
                PluginInspectResponse {
                    ok: true,
                    inspect: Some(result),
                    error: None,
                }
            }
            Err(err) => PluginInspectResponse {
                ok: false,
                inspect: None,
                error: Some(err),
            },
        }
    }

    pub fn read_entry(&self, plugin_id: &str) -> PluginReadEntryResponse {
        let (dir, _) = match self.resolve_plugin_dir(plugin_id) {
            Ok(v) => v,
            Err(err) => {
                return PluginReadEntryResponse {
                    ok: false,
                    manifest: None,
                    source: None,
                    styles: None,
                    error: Some(err),
                }
            }
        };
        let manifest = match read_manifest_from_dir(&dir) {
            Ok(m) => m,
            Err(err) => {
                return PluginReadEntryResponse {
                    ok: false,
                    manifest: None,
                    source: None,
                    styles: None,
                    error: Some(err),
                }
            }
        };
        let styles = match read_optional_text_file(&dir, manifest.styles.as_deref(), MAX_STYLE_BYTES, "插件样式文件") {
            Ok(s) => s,
            Err(err) => {
                return PluginReadEntryResponse {
                    ok: false,
                    manifest: None,
                    source: None,
                    styles: None,
                    error: Some(err),
                }
            }
        };
        let Some(main_rel) = manifest.main.as_deref() else {
            return PluginReadEntryResponse {
                ok: true,
                manifest: Some(manifest),
                source: Some(String::new()),
                styles: Some(styles),
                error: None,
            };
        };
        let entry_path = dir.join(main_rel);
        let Ok(meta) = fs::metadata(&entry_path) else {
            return PluginReadEntryResponse {
                ok: false,
                manifest: None,
                source: None,
                styles: None,
                error: Some(format!("插件入口文件不存在：{main_rel}")),
            };
        };
        if meta.len() > MAX_ENTRY_BYTES {
            return PluginReadEntryResponse {
                ok: false,
                manifest: None,
                source: None,
                styles: None,
                error: Some("插件入口文件超过 5MB".to_string()),
            };
        }
        match fs::read_to_string(&entry_path) {
            Ok(source) => PluginReadEntryResponse {
                ok: true,
                manifest: Some(manifest),
                source: Some(source),
                styles: Some(styles),
                error: None,
            },
            Err(err) => PluginReadEntryResponse {
                ok: false,
                manifest: None,
                source: None,
                styles: None,
                error: Some(err.to_string()),
            },
        }
    }

    pub fn read_asset(&self, request: PluginReadAssetRequest) -> PluginReadAssetResponse {
        let (dir, _) = match self.resolve_plugin_dir(&request.id) {
            Ok(v) => v,
            Err(err) => {
                return PluginReadAssetResponse {
                    ok: false,
                    data_url: None,
                    error: Some(err),
                }
            }
        };
        let Some(rel) = sanitize_relative_path(&request.path) else {
            return PluginReadAssetResponse {
                ok: false,
                data_url: None,
                error: Some(format!("插件资源路径非法：{}", request.path)),
            };
        };
        let root = normalize_lexical(&dir);
        let candidate = normalize_lexical(&root.join(&rel));
        if candidate == root || !candidate.starts_with(&root) || !candidate.is_file() {
            return PluginReadAssetResponse {
                ok: false,
                data_url: None,
                error: Some(format!("插件资源不存在：{rel}")),
            };
        }
        let Ok(meta) = fs::metadata(&candidate) else {
            return PluginReadAssetResponse {
                ok: false,
                data_url: None,
                error: Some(format!("插件资源不存在：{rel}")),
            };
        };
        if meta.len() > MAX_ASSET_BYTES {
            return PluginReadAssetResponse {
                ok: false,
                data_url: None,
                error: Some(format!("插件资源超过 10MB：{rel}")),
            };
        }
        let Ok(bytes) = fs::read(&candidate) else {
            return PluginReadAssetResponse {
                ok: false,
                data_url: None,
                error: Some(format!("插件资源读取失败：{rel}")),
            };
        };
        let mime = asset_mime_for(&rel);
        let b64 = BASE64_STD.encode(bytes);
        PluginReadAssetResponse {
            ok: true,
            data_url: Some(format!("data:{mime};base64,{b64}")),
            error: None,
        }
    }

    pub async fn install_from_dir(&self, app: AppHandle) -> PluginInstallResponse {
        let picked = tauri::async_runtime::spawn_blocking(move || {
            app.dialog()
                .file()
                .set_title("选择插件目录（包含 manifest.json）")
                .blocking_pick_folder()
        })
        .await;

        let src_dir = match picked {
            Ok(Some(p)) => match p.into_path() {
                Ok(dir) => dir,
                Err(_) => {
                    return PluginInstallResponse {
                        ok: false,
                        canceled: Some(true),
                        manifest: None,
                        error: None,
                    }
                }
            },
            Ok(None) => {
                return PluginInstallResponse {
                    ok: false,
                    canceled: Some(true),
                    manifest: None,
                    error: None,
                }
            }
            Err(err) => {
                return PluginInstallResponse {
                    ok: false,
                    canceled: None,
                    manifest: None,
                    error: Some(err.to_string()),
                }
            }
        };

        match self.install_dir_sync(&src_dir) {
            Ok(manifest) => PluginInstallResponse {
                ok: true,
                canceled: None,
                manifest: Some(manifest),
                error: None,
            },
            Err(err) => PluginInstallResponse {
                ok: false,
                canceled: None,
                manifest: None,
                error: Some(err),
            },
        }
    }

    pub async fn pick_zip(&self, app: AppHandle) -> PluginPickZipResponse {
        let picked = tauri::async_runtime::spawn_blocking(move || {
            app.dialog()
                .file()
                .set_title("选择插件安装包（.zip）")
                .add_filter("插件安装包", &["zip"])
                .blocking_pick_file()
        })
        .await;

        let zip_path = match picked {
            Ok(Some(p)) => match p.into_path() {
                Ok(path) => path,
                Err(_) => {
                    return PluginPickZipResponse {
                        ok: false,
                        canceled: Some(true),
                        preview: None,
                        error: None,
                    }
                }
            },
            Ok(None) => {
                return PluginPickZipResponse {
                    ok: false,
                    canceled: Some(true),
                    preview: None,
                    error: None,
                }
            }
            Err(err) => {
                return PluginPickZipResponse {
                    ok: false,
                    canceled: None,
                    preview: None,
                    error: Some(err.to_string()),
                }
            }
        };

        match preview_zip_package(&zip_path) {
            Ok(preview) => {
                if let Err(err) = self.assert_not_builtin_id(&preview.manifest.id) {
                    return PluginPickZipResponse {
                        ok: false,
                        canceled: None,
                        preview: None,
                        error: Some(err),
                    };
                }
                if let Ok(mut pending) = self.pending_zip_path.lock() {
                    *pending = preview.zip_path.clone();
                }
                PluginPickZipResponse {
                    ok: true,
                    canceled: None,
                    preview: Some(preview),
                    error: None,
                }
            }
            Err(err) => PluginPickZipResponse {
                ok: false,
                canceled: None,
                preview: None,
                error: Some(err),
            },
        }
    }

    pub fn install_from_zip(&self, permissions: Vec<String>) -> PluginInstallResponse {
        let zip_path_str = self
            .pending_zip_path
            .lock()
            .map(|g| g.clone())
            .unwrap_or_default();
        if zip_path_str.is_empty() {
            return PluginInstallResponse {
                ok: false,
                canceled: None,
                manifest: None,
                error: Some("请先选择插件安装包".to_string()),
            };
        }

        let res = self.install_zip_sync(Path::new(&zip_path_str), &permissions);
        if res.is_ok() {
            if let Ok(mut pending) = self.pending_zip_path.lock() {
                pending.clear();
            }
        }
        match res {
            Ok(manifest) => PluginInstallResponse {
                ok: true,
                canceled: None,
                manifest: Some(manifest),
                error: None,
            },
            Err(err) => PluginInstallResponse {
                ok: false,
                canceled: None,
                manifest: None,
                error: Some(err),
            },
        }
    }

    pub fn refresh(&self, plugin_id: &str) -> PluginInstallResponse {
        let Some(id) = sanitize_plugin_id(plugin_id) else {
            return PluginInstallResponse {
                ok: false,
                canceled: None,
                manifest: None,
                error: Some("插件 ID 非法".to_string()),
            };
        };
        if self.list_builtin_ids().contains(&id) {
            return PluginInstallResponse {
                ok: false,
                canceled: None,
                manifest: None,
                error: Some("预置插件随应用版本分发，不能刷新快照".to_string()),
            };
        }
        let target_dir = self.plugins_root.join(&id);
        let Some(meta) = read_source_meta_in(&target_dir) else {
            return PluginInstallResponse {
                ok: false,
                canceled: None,
                manifest: None,
                error: Some("该插件没有记录源目录，无法刷新快照".to_string()),
            };
        };
        if meta.source_dir.is_empty() {
            return PluginInstallResponse {
                ok: false,
                canceled: None,
                manifest: None,
                error: Some("该插件不是从本地目录安装的，请重新安装".to_string()),
            };
        }
        let src_dir = PathBuf::from(&meta.source_dir);
        if !src_dir.is_dir() {
            return PluginInstallResponse {
                ok: false,
                canceled: None,
                manifest: None,
                error: Some(format!("源目录不存在：{}", meta.source_dir)),
            };
        }
        match self.install_dir_sync(&src_dir) {
            Ok(manifest) => PluginInstallResponse {
                ok: true,
                canceled: None,
                manifest: Some(manifest),
                error: None,
            },
            Err(err) => PluginInstallResponse {
                ok: false,
                canceled: None,
                manifest: None,
                error: Some(err),
            },
        }
    }

    pub fn uninstall(&self, plugin_id: &str) -> PluginSimpleResponse {
        let Some(id) = sanitize_plugin_id(plugin_id) else {
            return PluginSimpleResponse {
                ok: false,
                error: Some("插件 ID 非法".to_string()),
            };
        };
        if self.list_builtin_ids().contains(&id) {
            return PluginSimpleResponse {
                ok: false,
                error: Some("预置插件不能卸载，可以在插件管理里停用".to_string()),
            };
        }
        let dir = self.plugins_root.join(&id);
        if !dir.exists() {
            return PluginSimpleResponse {
                ok: false,
                error: Some(format!("插件未安装：{id}")),
            };
        }
        match fs::remove_dir_all(&dir) {
            Ok(()) => PluginSimpleResponse {
                ok: true,
                error: None,
            },
            Err(err) => PluginSimpleResponse {
                ok: false,
                error: Some(err.to_string()),
            },
        }
    }

    pub fn open_dir(&self, app: &AppHandle) -> PluginSimpleResponse {
        if let Err(err) = fs::create_dir_all(&self.plugins_root) {
            return PluginSimpleResponse {
                ok: false,
                error: Some(err.to_string()),
            };
        }
        match app
            .opener()
            .open_path(self.plugins_root.to_string_lossy().as_ref(), None::<&str>)
        {
            Ok(()) => PluginSimpleResponse {
                ok: true,
                error: None,
            },
            Err(err) => PluginSimpleResponse {
                ok: false,
                error: Some(err.to_string()),
            },
        }
    }

    pub fn resolve_plugin_dir(&self, raw_id: &str) -> Result<(PathBuf, bool), String> {
        let id = sanitize_plugin_id(raw_id).ok_or_else(|| "插件 ID 非法".to_string())?;
        if let Some(builtin_root) = &self.builtin_root {
            let candidate = builtin_root.join(&id);
            if candidate.is_dir() {
                return Ok((candidate, true));
            }
        }
        let installed = self.plugins_root.join(&id);
        if !installed.is_dir() {
            return Err(format!("插件未安装：{id}"));
        }
        Ok((installed, false))
    }

    fn list_builtin_ids(&self) -> HashSet<String> {
        let mut ids = HashSet::new();
        let Some(root) = &self.builtin_root else {
            return ids;
        };
        let Ok(entries) = fs::read_dir(root) else {
            return ids;
        };
        for entry in entries.flatten() {
            let path = entry.path();
            if !path.is_dir() {
                continue;
            }
            let Some(name) = entry.file_name().to_str().map(str::to_string) else {
                continue;
            };
            if name.starts_with('.') {
                continue;
            }
            if let Ok(manifest) = read_manifest_from_dir(&path) {
                if manifest.id == name {
                    ids.insert(manifest.id);
                }
            }
        }
        ids
    }

    fn list_builtin_plugins(&self) -> Vec<InstalledPluginManifest> {
        let mut out = Vec::new();
        let Some(root) = &self.builtin_root else {
            return out;
        };
        let Ok(entries) = fs::read_dir(root) else {
            return out;
        };
        for entry in entries.flatten() {
            let dir = entry.path();
            if !dir.is_dir() {
                continue;
            }
            let Some(name) = entry.file_name().to_str().map(str::to_string) else {
                continue;
            };
            if name.starts_with('.') {
                continue;
            }
            let Ok(mut manifest) = read_manifest_from_dir(&dir) else {
                continue;
            };
            if manifest.id != name {
                continue;
            }
            let Some(main_rel) = manifest.main.as_deref() else {
                continue;
            };
            if !dir.join(main_rel).is_file() {
                continue;
            }
            manifest.removable = Some(false);
            manifest.source_dir = Some(String::new());
            manifest.source_type = Some(String::new());
            out.push(manifest);
        }
        out
    }

    fn list_installed_plugins(&self) -> Vec<InstalledPluginManifest> {
        let mut out = Vec::new();
        if !self.plugins_root.is_dir() {
            return out;
        }
        let Ok(entries) = fs::read_dir(&self.plugins_root) else {
            return out;
        };
        for entry in entries.flatten() {
            let dir = entry.path();
            if !dir.is_dir() {
                continue;
            }
            let Some(name) = entry.file_name().to_str().map(str::to_string) else {
                continue;
            };
            if name.starts_with('.') {
                continue;
            }
            let Ok(mut manifest) = read_manifest_from_dir(&dir) else {
                continue;
            };
            if manifest.id != name {
                continue;
            }
            let meta = read_source_meta_in(&dir);
            manifest.builtin = false;
            manifest.removable = Some(true);
            manifest.source_dir = Some(meta.as_ref().map(|m| m.source_dir.clone()).unwrap_or_default());
            manifest.source_type = Some(meta.as_ref().map(|m| m.r#type.clone()).unwrap_or_default());
            out.push(manifest);
        }
        out
    }

    fn assert_not_builtin_id(&self, id: &str) -> Result<(), String> {
        if let Some(root) = &self.builtin_root {
            if root.join(id).exists() {
                return Err(format!("插件 ID {id} 已被随应用预置的插件占用，请改名后再安装"));
            }
        }
        Ok(())
    }

    fn install_dir_sync(&self, src_dir: &Path) -> Result<InstalledPluginManifest, String> {
        let mut manifest = read_manifest_from_dir(src_dir)?;
        self.assert_not_builtin_id(&manifest.id)?;
        fs::create_dir_all(&self.plugins_root).map_err(|e| e.to_string())?;
        let temp_dir = self
            .plugins_root
            .join(format!(".tmp-{}-{}", manifest.id, chrono::Utc::now().timestamp_millis()));
        copy_dir_recursive(src_dir, &temp_dir)?;
        write_source_meta(
            &temp_dir,
            &SourceMeta {
                r#type: "dir".to_string(),
                source_dir: src_dir.to_string_lossy().to_string(),
                zip_path: String::new(),
                zip_sha256: String::new(),
                permissions: manifest.permissions.clone(),
                installed_at: chrono::Utc::now().to_rfc3339(),
            },
        )?;
        swap_plugin_dir(&self.plugins_root, &manifest.id, &temp_dir)?;
        manifest.builtin = false;
        manifest.removable = Some(true);
        manifest.source_dir = Some(src_dir.to_string_lossy().to_string());
        manifest.source_type = Some("dir".to_string());
        Ok(manifest)
    }

    fn install_zip_sync(
        &self,
        zip_path: &Path,
        confirmed_permissions: &[String],
    ) -> Result<InstalledPluginManifest, String> {
        let preview = preview_zip_package(zip_path)?;
        self.assert_not_builtin_id(&preview.manifest.id)?;

        let confirmed_set: HashSet<&str> = confirmed_permissions.iter().map(String::as_str).collect();
        for perm in &preview.manifest.permissions {
            if CONFIRMABLE_PERMISSIONS.contains(&perm.as_str()) && !confirmed_set.contains(perm.as_str()) {
                return Err(format!("安装需要确认权限：{perm}"));
            }
        }

        let file = File::open(zip_path).map_err(|e| format!("无法打开安装包：{e}"))?;
        let mut archive = ZipArchive::new(file).map_err(|e| format!("无效的 zip 安装包：{e}"))?;
        let root_id = &preview.manifest.id;
        fs::create_dir_all(&self.plugins_root).map_err(|e| e.to_string())?;
        let temp_dir = self
            .plugins_root
            .join(format!(".tmp-{root_id}-{}", chrono::Utc::now().timestamp_millis()));
        fs::create_dir_all(&temp_dir).map_err(|e| e.to_string())?;

        let extract_res = (|| -> Result<(), String> {
            extract_zip_to_dir(&mut archive, root_id, &temp_dir)?;
            verify_integrity_if_present(&temp_dir)?;
            Ok(())
        })();

        if let Err(err) = extract_res {
            let _ = fs::remove_dir_all(&temp_dir);
            return Err(err);
        }

        let zip_sha256 = sha256_file(zip_path).unwrap_or_default();
        write_source_meta(
            &temp_dir,
            &SourceMeta {
                r#type: "zip".to_string(),
                source_dir: String::new(),
                zip_path: zip_path.to_string_lossy().to_string(),
                zip_sha256,
                permissions: preview.manifest.permissions.clone(),
                installed_at: chrono::Utc::now().to_rfc3339(),
            },
        )?;
        swap_plugin_dir(&self.plugins_root, root_id, &temp_dir)?;

        let mut manifest = read_manifest_from_dir(&self.plugins_root.join(root_id))?;
        manifest.builtin = false;
        manifest.removable = Some(true);
        manifest.source_type = Some("zip".to_string());
        manifest.source_dir = Some(String::new());
        Ok(manifest)
    }
}

fn preview_zip_package(zip_path: &Path) -> Result<PluginPackagePreview, String> {
    let file = File::open(zip_path).map_err(|e| format!("无法打开安装包：{e}"))?;
    let mut archive = ZipArchive::new(file).map_err(|e| format!("无效的 zip 安装包：{e}"))?;
    if archive.len() > MAX_ZIP_ENTRIES {
        return Err(format!("安装包条目数超过上限 ({MAX_ZIP_ENTRIES})"));
    }

    let mut top_dirs: HashSet<String> = HashSet::new();
    let mut total_bytes: u64 = 0;
    let mut has_integrity = false;
    let mut manifest_raw: Option<String> = None;

    for i in 0..archive.len() {
        let mut entry = archive.by_index(i).map_err(|e| e.to_string())?;
        let name = entry.name().replace('\\', "/");
        let trimmed = name.trim_matches('/');
        if trimmed.is_empty() {
            continue;
        }
        let segments: Vec<&str> = trimmed.split('/').collect();
        if segments.iter().any(|s| *s == ".." || *s == ".") {
            return Err(format!("安装包包含非法路径：{name}"));
        }
        top_dirs.insert(segments[0].to_string());
        if !entry.is_dir() {
            if entry.size() > MAX_ZIP_FILE_BYTES {
                return Err(format!("安装包单文件超过上限：{name}"));
            }
            total_bytes = total_bytes.saturating_add(entry.size());
            if total_bytes > MAX_ZIP_TOTAL_BYTES {
                return Err("安装包解压总大小超过上限".to_string());
            }
            if segments.len() == 2 && segments[1] == "manifest.json" {
                let mut s = String::new();
                entry.read_to_string(&mut s).map_err(|e| e.to_string())?;
                manifest_raw = Some(s);
            } else if segments.len() == 2 && segments[1] == ZIP_INTEGRITY_FILE {
                has_integrity = true;
            }
        }
    }

    if top_dirs.len() != 1 {
        return Err("安装包顶层必须且只能包含一个与插件 ID 同名的目录".to_string());
    }
    let root_dir = top_dirs.into_iter().next().unwrap();
    let manifest_str = manifest_raw.ok_or_else(|| "安装包缺少 manifest.json".to_string())?;
    let raw: Value = serde_json::from_str(&manifest_str).map_err(|e| format!("manifest.json 解析失败：{e}"))?;
    let manifest = normalize_manifest(&raw)?;
    if manifest.id != root_dir {
        return Err(format!("包内顶层目录是 {root_dir}，与 manifest.id ({}) 不一致", manifest.id));
    }

    Ok(PluginPackagePreview {
        manifest,
        zip_path: zip_path.to_string_lossy().to_string(),
        entry_count: archive.len(),
        total_bytes,
        has_integrity,
    })
}

fn verify_integrity_if_present(dir: &Path) -> Result<(), String> {
    let path = dir.join(ZIP_INTEGRITY_FILE);
    if !path.is_file() {
        return Ok(());
    }
    let raw = fs::read_to_string(&path).map_err(|e| format!("读取 integrity.json 失败：{e}"))?;
    let parsed: Value = serde_json::from_str(&raw).map_err(|e| format!("解析 integrity.json 失败：{e}"))?;
    let Some(files) = parsed.get("files").and_then(Value::as_object) else {
        return Err("integrity.json 缺少 files 字段".to_string());
    };
    for (rel, expected_val) in files {
        let Some(expected) = expected_val.as_str() else {
            return Err(format!("integrity.json 条目格式非法：{rel}"));
        };
        let Some(safe_rel) = sanitize_relative_path(rel) else {
            return Err(format!("integrity.json 包含非法路径：{rel}"));
        };
        let target = dir.join(&safe_rel);
        let actual = sha256_file(&target).map_err(|_| format!("校验缺失文件：{safe_rel}"))?;
        if !actual.eq_ignore_ascii_case(expected) {
            return Err(format!("文件完整性校验失败：{safe_rel}"));
        }
    }
    Ok(())
}

fn extract_zip_to_dir(
    archive: &mut ZipArchive<File>,
    root_id: &str,
    temp_dir: &Path,
) -> Result<(), String> {
    if archive.len() > MAX_ZIP_ENTRIES {
        return Err(format!("安装包条目数超过上限 ({MAX_ZIP_ENTRIES})"));
    }
    let mut total_bytes: u64 = 0;
    let mut chunk = [0u8; 64 * 1024];
    for i in 0..archive.len() {
        let entry = archive.by_index(i).map_err(|e| e.to_string())?;
        let raw_name = entry.name().replace('\\', "/");
        let rel = strip_zip_root(&raw_name, root_id)?;
        if rel.is_empty() {
            continue;
        }
        let out_path = temp_dir.join(&rel);
        if entry.is_dir() {
            fs::create_dir_all(&out_path).map_err(|e| e.to_string())?;
            continue;
        }
        if let Some(parent) = out_path.parent() {
            fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
        let mut limited = entry.take(MAX_ZIP_FILE_BYTES + 1);
        let mut out_file = File::create(&out_path).map_err(|e| e.to_string())?;
        let mut file_bytes: u64 = 0;
        loop {
            let n = limited.read(&mut chunk).map_err(|e| e.to_string())?;
            if n == 0 {
                break;
            }
            file_bytes = file_bytes.saturating_add(n as u64);
            if file_bytes > MAX_ZIP_FILE_BYTES {
                return Err(format!("安装包内单文件超过上限：{rel}"));
            }
            total_bytes = total_bytes.saturating_add(n as u64);
            if total_bytes > MAX_ZIP_TOTAL_BYTES {
                return Err("安装包解压总大小超过上限".to_string());
            }
            out_file.write_all(&chunk[..n]).map_err(|e| e.to_string())?;
        }
    }
    Ok(())
}

/// 启动时解包内置插件 zip：若源目录包含 `*.zip`，解包至 `<userData>/plugins-builtin/<id>/` 并记录 `.zip.sha256`。
pub fn prepare_builtin_plugins_root(
    user_data_dir: &Path,
    source_root: Option<&Path>,
) -> Option<PathBuf> {
    let source = source_root?;
    if !source.is_dir() {
        return None;
    }
    let Ok(entries) = fs::read_dir(source) else {
        return Some(source.to_path_buf());
    };
    let mut zip_files: Vec<PathBuf> = Vec::new();
    for entry in entries.flatten() {
        let path = entry.path();
        if path.is_file()
            && path
                .extension()
                .and_then(|e| e.to_str())
                .map(|e| e.eq_ignore_ascii_case("zip"))
                .unwrap_or(false)
        {
            zip_files.push(path);
        }
    }
    if zip_files.is_empty() {
        return Some(source.to_path_buf());
    }

    let dest_root = user_data_dir.join("plugins-builtin");
    if let Err(err) = fs::create_dir_all(&dest_root) {
        host_log(
            user_data_dir,
            "ERROR",
            "plugins",
            &format!("创建内置插件解包目录失败：{err}"),
        );
        return Some(source.to_path_buf());
    }

    for zip_path in zip_files {
        let res = (|| -> Result<(), String> {
            let preview = preview_zip_package(&zip_path)?;
            let id = &preview.manifest.id;
            let zip_sha = sha256_file(&zip_path)?;
            let target_dir = dest_root.join(id);
            let marker = target_dir.join(BUILTIN_ZIP_SHA_FILE);
            if target_dir.is_dir()
                && fs::read_to_string(&marker)
                    .map(|s| s.trim().eq_ignore_ascii_case(&zip_sha))
                    .unwrap_or(false)
            {
                return Ok(());
            }
            let file = File::open(&zip_path).map_err(|e| format!("打开内置插件包失败：{e}"))?;
            let mut archive =
                ZipArchive::new(file).map_err(|e| format!("无效的内置插件包：{e}"))?;
            let temp_dir = dest_root.join(format!(
                ".tmp-builtin-{id}-{}",
                chrono::Utc::now().timestamp_millis()
            ));
            fs::create_dir_all(&temp_dir).map_err(|e| e.to_string())?;
            let extract = (|| -> Result<(), String> {
                extract_zip_to_dir(&mut archive, id, &temp_dir)?;
                verify_integrity_if_present(&temp_dir)?;
                fs::write(temp_dir.join(BUILTIN_ZIP_SHA_FILE), format!("{zip_sha}\n"))
                    .map_err(|e| e.to_string())?;
                Ok(())
            })();
            if let Err(err) = extract {
                let _ = fs::remove_dir_all(&temp_dir);
                return Err(err);
            }
            swap_plugin_dir(&dest_root, id, &temp_dir)?;
            Ok(())
        })();
        if let Err(err) = res {
            host_log(
                user_data_dir,
                "ERROR",
                "plugins",
                &format!("解包内置插件 {} 失败：{err}", zip_path.display()),
            );
        }
    }

    Some(dest_root)
}

fn sha256_file(path: &Path) -> Result<String, String> {
    let mut file = File::open(path).map_err(|e| e.to_string())?;
    let mut hasher = Sha256::new();
    let mut buf = [0u8; 64 * 1024];
    loop {
        let n = file.read(&mut buf).map_err(|e| e.to_string())?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    Ok(hex::encode(hasher.finalize()))
}

fn strip_zip_root(raw_name: &str, root_id: &str) -> Result<String, String> {
    let trimmed = raw_name.trim_matches('/');
    if trimmed == root_id || trimmed.is_empty() {
        return Ok(String::new());
    }
    let prefix = format!("{root_id}/");
    let Some(rest) = trimmed.strip_prefix(&prefix) else {
        return Err(format!("安装包路径越界：{raw_name}"));
    };
    if rest.split('/').any(|s| s.is_empty() || s == "." || s == "..") {
        return Err(format!("安装包包含非法路径段：{raw_name}"));
    }
    Ok(rest.to_string())
}

/// 三段式原子目录替换：先将旧目录移至 `.trash-*`，再将新目录移入目标位置，失败则回滚旧目录。
fn swap_plugin_dir(plugins_root: &Path, id: &str, temp_dir: &Path) -> Result<(), String> {
    let target = plugins_root.join(id);
    let trash = plugins_root.join(format!(
        ".trash-{id}-{}",
        chrono::Utc::now().timestamp_millis()
    ));
    let had_old = target.exists();
    if had_old {
        fs::rename(&target, &trash).map_err(|e| format!("备份旧插件目录失败：{e}"))?;
    }
    match fs::rename(temp_dir, &target) {
        Ok(()) => {
            if had_old {
                let _ = fs::remove_dir_all(&trash);
            }
            Ok(())
        }
        Err(err) => {
            if had_old {
                let _ = fs::rename(&trash, &target);
            }
            let _ = fs::remove_dir_all(temp_dir);
            Err(format!("落盘插件目录失败：{err}"))
        }
    }
}

fn copy_dir_recursive(src: &Path, dst: &Path) -> Result<(), String> {
    fs::create_dir_all(dst).map_err(|e| e.to_string())?;
    for entry in fs::read_dir(src).map_err(|e| e.to_string())? {
        let entry = entry.map_err(|e| e.to_string())?;
        let file_name = entry.file_name();
        let src_path = entry.path();
        let dst_path = dst.join(&file_name);
        let ft = entry.file_type().map_err(|e| e.to_string())?;
        if ft.is_symlink() {
            continue;
        }
        if ft.is_dir() {
            copy_dir_recursive(&src_path, &dst_path)?;
        } else if ft.is_file() {
            fs::copy(&src_path, &dst_path).map_err(|e| e.to_string())?;
        }
    }
    Ok(())
}

fn inspect_plugin_at(dir: &Path) -> PluginInspectResult {
    let mut errors = Vec::new();
    let mut warnings = Vec::new();
    let mut manifest = match read_manifest_from_dir(dir) {
        Ok(m) => m,
        Err(err) => {
            return PluginInspectResult {
                ok: false,
                manifest: None,
                deps: HashMap::new(),
                runtime: None,
                native_binary: false,
                warnings,
                errors: vec![PluginInspectError {
                    code: "MANIFEST_INVALID".to_string(),
                    message: err,
                }],
                builtin: None,
            }
        }
    };

    if let Some(meta) = read_source_meta_in(dir) {
        if !meta.permissions.is_empty() {
            let mut declared = manifest.permissions.clone();
            declared.sort();
            let mut confirmed = meta.permissions.clone();
            confirmed.sort();
            if declared != confirmed {
                warnings.push(format!(
                    "manifest 的 permissions 与安装时确认的不一致，已按安装记录执行（{}）",
                    confirmed.join(",")
                ));
            }
            manifest.permissions = meta.permissions;
        }
    }

    let mut deps = HashMap::new();
    if manifest.module != "package" && !manifest.dependencies.is_empty() {
        errors.push(PluginInspectError {
            code: "MODULE_KIND".to_string(),
            message: "声明了 dependencies 就必须设置 frontend.module = \"package\"".to_string(),
        });
        return PluginInspectResult {
            ok: false,
            manifest: Some(manifest),
            deps,
            runtime: None,
            native_binary: false,
            warnings,
            errors,
            builtin: None,
        };
    }

    for (name, declared) in &manifest.dependencies {
        let mut dep_dir = dir.join("deps").join("node_modules");
        for part in name.split('/') {
            dep_dir.push(part);
        }
        let pkg_path = dep_dir.join("package.json");
        if !pkg_path.is_file() {
            errors.push(PluginInspectError {
                code: "DEP_MISSING".to_string(),
                message: format!(
                    "插件 {} 声明了依赖 {name}@{declared}，但 deps/node_modules 下没有安装",
                    manifest.id
                ),
            });
            continue;
        }
        let actual = fs::read_to_string(&pkg_path)
            .ok()
            .and_then(|s| serde_json::from_str::<Value>(&s).ok())
            .and_then(|v| v.get("version").and_then(Value::as_str).map(str::to_string));

        let rel_path = dep_dir
            .strip_prefix(dir)
            .unwrap_or(&dep_dir)
            .to_string_lossy()
            .replace('\\', "/");

        deps.insert(
            name.clone(),
            PluginDepInspect {
                declared: declared.clone(),
                actual,
                path: rel_path,
            },
        );
    }

    let mut runtime = None;
    if let Some(rt) = &manifest.runtime {
        if manifest.id != TERMINAL_RUNTIME_PLUGIN_ID {
            errors.push(PluginInspectError {
                code: "RUNTIME_UNSUPPORTED".to_string(),
                message: format!(
                    "当前桌面宿主仅支持内置终端原生运行时（{TERMINAL_RUNTIME_PLUGIN_ID}），不支持第三方插件的 runtime.node（{}）",
                    rt.node
                ),
            });
        } else {
            let rt_path = dir.join(&rt.node);
            if !rt_path.is_file() {
                errors.push(PluginInspectError {
                    code: "RUNTIME_MISSING".to_string(),
                    message: format!("runtime.node 指向的文件不存在：{}", rt.node),
                });
            } else {
                runtime = Some(PluginRuntimeInspect {
                    entry: rt.node.clone(),
                });
            }
        }
    }

    let (native_binary, truncated) = scan_native_binary(dir);
    if truncated {
        errors.push(PluginInspectError {
            code: "DEP_SCAN_LIMIT".to_string(),
            message: format!(
                "插件 {} 的 deps 目录文件数超过扫描上限 {MAX_DEP_SCAN_FILES}，无法确认是否含原生模块",
                manifest.id
            ),
        });
    }
    if (native_binary || runtime.is_some()) && !manifest.permissions.iter().any(|p| p == "native") {
        errors.push(PluginInspectError {
            code: "PERMISSION_REQUIRED".to_string(),
            message: format!(
                "插件 {} 包含原生模块或 node 运行时，必须在 manifest.permissions 声明 native，并重新安装确认",
                manifest.id
            ),
        });
    }
    if manifest.module == "package" && manifest.main.is_none() {
        errors.push(PluginInspectError {
            code: "ENTRY_MISSING".to_string(),
            message: "包形态插件必须声明 frontend.main".to_string(),
        });
    }

    PluginInspectResult {
        ok: errors.is_empty(),
        manifest: Some(manifest),
        deps,
        runtime,
        native_binary,
        warnings,
        errors,
        builtin: None,
    }
}

fn scan_native_binary(dir: &Path) -> (bool, bool) {
    let deps_dir = dir.join("deps");
    if !deps_dir.is_dir() {
        return (false, false);
    }
    let mut stack = vec![deps_dir];
    let mut count = 0usize;
    let mut found = false;
    while let Some(cur) = stack.pop() {
        let Ok(entries) = fs::read_dir(&cur) else {
            continue;
        };
        for entry in entries.flatten() {
            count += 1;
            if count > MAX_DEP_SCAN_FILES {
                return (found, true);
            }
            let path = entry.path();
            if path.is_dir() {
                stack.push(path);
            } else if path
                .extension()
                .and_then(|e| e.to_str())
                .map(|e| e.eq_ignore_ascii_case("node"))
                .unwrap_or(false)
            {
                found = true;
            }
        }
    }
    (found, false)
}

fn read_manifest_from_dir(dir: &Path) -> Result<InstalledPluginManifest, String> {
    let manifest_path = dir.join("manifest.json");
    if !manifest_path.is_file() {
        return Err(format!("目录中缺少 manifest.json：{}", dir.display()));
    }
    let raw_str = fs::read_to_string(&manifest_path).map_err(|e| e.to_string())?;
    let raw: Value = serde_json::from_str(&raw_str).map_err(|e| format!("manifest.json 格式非法：{e}"))?;
    let manifest = normalize_manifest(&raw)?;
    if let Some(main_rel) = manifest.main.as_deref() {
        let root = normalize_lexical(dir);
        let entry = normalize_lexical(&root.join(main_rel));
        if entry == root || !entry.starts_with(&root) || !entry.is_file() {
            return Err(format!("插件入口文件不存在：{main_rel}"));
        }
    }
    Ok(manifest)
}

fn normalize_manifest(raw: &Value) -> Result<InstalledPluginManifest, String> {
    let obj = raw
        .as_object()
        .ok_or_else(|| "manifest.json 必须是 JSON 对象".to_string())?;
    let id = obj
        .get("id")
        .and_then(Value::as_str)
        .and_then(sanitize_plugin_id)
        .ok_or_else(|| "manifest.json 缺少合法的 id".to_string())?;
    let name = obj
        .get("name")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "manifest.json 缺少 name".to_string())?
        .to_string();
    let version = obj
        .get("version")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "manifest.json 缺少 version".to_string())?
        .to_string();

    let schema_version = obj
        .get("schemaVersion")
        .and_then(Value::as_u64)
        .ok_or_else(|| "该插件为旧协议（v2），请升级到 v3".to_string())?;
    if schema_version != SUPPORTED_SCHEMA_VERSION {
        return Err(format!("不支持的插件协议版本：{schema_version}"));
    }
    if obj.get("backend").map(|v| !v.is_null()).unwrap_or(false) {
        return Err("本版本暂不支持后端插件".to_string());
    }

    let frontend_obj = obj.get("frontend").and_then(Value::as_object);
    let main = match frontend_obj.and_then(|f| f.get("main")) {
        Some(Value::String(s)) => {
            Some(sanitize_relative_path(s).ok_or_else(|| format!("非法的 frontend.main：{s}"))?)
        }
        Some(Value::Null) | None => None,
        _ => return Err("frontend.main 必须是字符串".to_string()),
    };
    let styles = match frontend_obj.and_then(|f| f.get("styles")) {
        Some(Value::String(s)) => {
            Some(sanitize_relative_path(s).ok_or_else(|| format!("非法的 frontend.styles：{s}"))?)
        }
        Some(Value::Null) | None => None,
        _ => return Err("frontend.styles 必须是字符串".to_string()),
    };
    let module = match frontend_obj.and_then(|f| f.get("module")) {
        None | Some(Value::Null) => "single".to_string(),
        Some(Value::String(s)) if s == "single" || s == "package" => s.clone(),
        Some(other) => return Err(format!("frontend.module 只能是 single 或 package，收到：{other}")),
    };

    let permissions = normalize_permissions(obj.get("permissions"))?;
    let dependencies = normalize_dependencies(obj.get("dependencies"))?;
    let runtime = normalize_runtime(obj.get("runtime"))?;
    let engine_electron = obj
        .get("engine")
        .and_then(Value::as_object)
        .and_then(|e| e.get("electron"))
        .and_then(Value::as_str)
        .map(|s| s.trim().to_string())
        .unwrap_or_default();

    let is_builtin = obj.get("builtin").and_then(Value::as_bool).unwrap_or(false);
    let contributes = normalize_contributes(obj.get("contributes"), is_builtin)?;

    Ok(InstalledPluginManifest {
        schema_version: SUPPORTED_SCHEMA_VERSION,
        id,
        name,
        version,
        main,
        styles,
        host_api_version: "3".to_string(),
        publisher: get_trimmed_str(obj, "publisher"),
        description: get_trimmed_str(obj, "description"),
        author: get_trimmed_str(obj, "author"),
        contributes,
        module,
        dependencies,
        runtime,
        engine: PluginEngineDecl {
            electron: engine_electron,
        },
        permissions,
        builtin: is_builtin,
        legacy_v2: false,
        removable: None,
        source_type: None,
        source_dir: None,
    })
}

fn normalize_contributes(raw: Option<&Value>, is_builtin: bool) -> Result<Option<Value>, String> {
    let Some(val) = raw else {
        return Ok(None);
    };
    if val.is_null() {
        return Ok(None);
    }
    let obj = val
        .as_object()
        .ok_or_else(|| "manifest.json 的 contributes 必须是对象".to_string())?;
    for key in obj.keys() {
        if !ALLOWED_CONTRIBUTES_KEYS.contains(&key.as_str()) {
            return Err(format!("manifest.json 的 contributes 包含未知字段：{key}"));
        }
    }
    if let Some(settings_val) = obj.get("settings") {
        if !settings_val.is_null() {
            let settings_obj = settings_val
                .as_object()
                .ok_or_else(|| "contributes.settings 必须是对象".to_string())?;
            for key in settings_obj.keys() {
                if key != "section" {
                    return Err(format!("contributes.settings 包含未知字段：{key}"));
                }
            }
        }
    }
    let mut window_ids: HashSet<String> = HashSet::new();
    if let Some(windows_val) = obj.get("windows") {
        if !windows_val.is_null() {
            let arr = windows_val
                .as_array()
                .ok_or_else(|| "contributes.windows 必须是数组".to_string())?;
            for item in arr {
                let w = item
                    .as_object()
                    .ok_or_else(|| "contributes.windows 条目必须是对象".to_string())?;
                let wid = w
                    .get("id")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| is_valid_window_id(s))
                    .ok_or_else(|| "contributes.windows 条目缺少合法的 id".to_string())?;
                if !window_ids.insert(wid.to_string()) {
                    return Err(format!("contributes.windows 包含重复的窗口 id：{wid}"));
                }
                if is_builtin && w.get("defaultVisible").and_then(Value::as_bool).unwrap_or(false) {
                    return Err(format!("内置插件窗口 {wid} 不允许声明 defaultVisible: true"));
                }
            }
        }
    }
    if let Some(tray_val) = obj.get("tray") {
        if !tray_val.is_null() {
            let items = tray_val
                .as_array()
                .ok_or_else(|| "contributes.tray 必须是数组".to_string())?;
            for item in items {
                let t = item
                    .as_object()
                    .ok_or_else(|| "contributes.tray 条目必须是对象".to_string())?;
                if let Some(action) = t.get("action").and_then(Value::as_str) {
                    if let Some(wid) = action.strip_prefix("window:") {
                        if !window_ids.contains(wid) {
                            return Err(format!(
                                "contributes.tray 引用了未声明的窗口：{wid}"
                            ));
                        }
                    }
                }
            }
        }
    }
    Ok(Some(val.clone()))
}

fn normalize_permissions(raw: Option<&Value>) -> Result<Vec<String>, String> {
    let Some(val) = raw else {
        return Ok(Vec::new());
    };
    if val.is_null() {
        return Ok(Vec::new());
    }
    let arr = val
        .as_array()
        .ok_or_else(|| "manifest.json 的 permissions 必须是数组".to_string())?;
    let mut out = Vec::new();
    for item in arr {
        let Some(s) = item.as_str() else {
            return Err("manifest.json 的 permissions 元素必须是字符串".to_string());
        };
        if !KNOWN_PERMISSIONS.contains(&s) {
            return Err(format!("未知的插件权限声明：{s}"));
        }
        if !out.iter().any(|existing| existing == s) {
            out.push(s.to_string());
        }
    }
    Ok(out)
}

fn normalize_dependencies(raw: Option<&Value>) -> Result<HashMap<String, String>, String> {
    let Some(val) = raw else {
        return Ok(HashMap::new());
    };
    if val.is_null() {
        return Ok(HashMap::new());
    }
    let obj = val
        .as_object()
        .ok_or_else(|| "manifest.json 的 dependencies 必须是对象".to_string())?;
    let mut out = HashMap::new();
    for (k, v) in obj {
        let Some(ver) = v.as_str().map(str::trim).filter(|s| !s.is_empty()) else {
            return Err(format!("依赖 {k} 缺少版本声明"));
        };
        out.insert(k.clone(), ver.to_string());
    }
    Ok(out)
}

fn normalize_runtime(raw: Option<&Value>) -> Result<Option<PluginRuntimeDecl>, String> {
    let Some(val) = raw else {
        return Ok(None);
    };
    if val.is_null() {
        return Ok(None);
    }
    let obj = val
        .as_object()
        .ok_or_else(|| "manifest.json 的 runtime 必须是对象".to_string())?;
    let Some(node_raw) = obj.get("node").and_then(Value::as_str) else {
        return Ok(None);
    };
    let node = sanitize_relative_path(node_raw)
        .ok_or_else(|| format!("runtime.node 路径非法：{node_raw}"))?;
    Ok(Some(PluginRuntimeDecl { node }))
}

fn read_source_meta_in(dir: &Path) -> Option<SourceMeta> {
    let raw = fs::read_to_string(dir.join(SOURCE_META_FILE)).ok()?;
    serde_json::from_str(&raw).ok()
}

fn write_source_meta(dir: &Path, meta: &SourceMeta) -> Result<(), String> {
    let json = serde_json::to_string_pretty(meta).map_err(|e| e.to_string())?;
    fs::write(dir.join(SOURCE_META_FILE), format!("{json}\n")).map_err(|e| e.to_string())
}

fn read_optional_text_file(
    dir: &Path,
    rel: Option<&str>,
    max_bytes: u64,
    label: &str,
) -> Result<String, String> {
    let Some(rel) = rel else {
        return Ok(String::new());
    };
    let root = normalize_lexical(dir);
    let candidate = normalize_lexical(&root.join(rel));
    if candidate == root || !candidate.starts_with(&root) || !candidate.is_file() {
        return Ok(String::new());
    }
    let meta = fs::metadata(&candidate).map_err(|e| e.to_string())?;
    if meta.len() > max_bytes {
        return Err(format!("{label}超过大小上限：{rel}"));
    }
    fs::read_to_string(&candidate).map_err(|e| e.to_string())
}

fn sanitize_plugin_id(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if is_valid_plugin_id(trimmed) {
        Some(trimmed.to_string())
    } else {
        None
    }
}


fn get_trimmed_str(obj: &Map<String, Value>, key: &str) -> String {
    obj.get(key)
        .and_then(Value::as_str)
        .map(|s| s.trim().to_string())
        .unwrap_or_default()
}

fn asset_mime_for(rel: &str) -> &'static str {
    match Path::new(rel)
        .extension()
        .and_then(|e| e.to_str())
        .map(|e| e.to_ascii_lowercase())
        .as_deref()
    {
        Some("js") | Some("mjs") => "application/javascript; charset=utf-8",
        Some("css") => "text/css",
        Some("json") => "application/json",
        Some("woff2") => "font/woff2",
        Some("woff") => "font/woff",
        Some("ttf") => "font/ttf",
        Some("png") => "image/png",
        Some("jpg") | Some("jpeg") => "image/jpeg",
        Some("webp") => "image/webp",
        Some("gif") => "image/gif",
        Some("svg") => "image/svg+xml",
        _ => "application/octet-stream",
    }
}
