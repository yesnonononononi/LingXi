//! 插件通用受控本地文件系统与 `lx-media://` 资源解析。

use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::time::UNIX_EPOCH;

use serde::{Deserialize, Serialize};
use tauri::AppHandle;
use tauri_plugin_dialog::DialogExt;
use uuid::Uuid;

const MAX_TEXT_BYTES: u64 = 2 * 1024 * 1024;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct GrantRecord {
    plugin_id: String,
    dir: String,
    #[serde(default)]
    updated_at: u64,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PickDirectoryRequest {
    pub plugin_id: String,
    pub title: Option<String>,
    pub default_path: Option<String>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PickDirectoryResult {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub canceled: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub grant_id: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub dir: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginOnlyRequest {
    pub plugin_id: String,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct HostFsGrantItem {
    pub grant_id: String,
    pub dir: String,
    pub updated_at: u64,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ListGrantsResult {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub items: Option<Vec<HostFsGrantItem>>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReadDirRequest {
    pub plugin_id: String,
    pub grant_id: String,
    pub rel_path: Option<String>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct HostFsDirEntry {
    pub name: String,
    pub is_directory: bool,
    pub size: u64,
    pub mtime: u64,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReadDirResult {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub entries: Option<Vec<HostFsDirEntry>>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReadTextRequest {
    pub plugin_id: String,
    pub grant_id: String,
    pub rel_path: String,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReadTextResult {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub content: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReadSubdirTextBatchRequest {
    pub plugin_id: String,
    pub grant_id: String,
    pub rel_path: Option<String>,
    pub target_file: String,
    pub max_entries: Option<usize>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SubdirTextItem {
    pub dir_name: String,
    pub content: String,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReadSubdirTextBatchResult {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub items: Option<Vec<SubdirTextItem>>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ImportFileRequest {
    pub plugin_id: String,
    pub grant_id: String,
    pub rel_path: String,
    pub target_name: Option<String>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct HostFsDataFileItem {
    pub file_name: String,
    pub ext: String,
    pub size: u64,
    pub mtime: u64,
    pub media_url: String,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ImportFileResult {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub item: Option<HostFsDataFileItem>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ListDataFilesResult {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub items: Option<Vec<HostFsDataFileItem>>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DeleteDataFileRequest {
    pub plugin_id: String,
    pub file_name: String,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DeleteDataFileResult {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub deleted: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

struct GrantsStore {
    entries: HashMap<String, GrantRecord>,
    last_load_error: Option<String>,
}

pub struct PluginHostFs {
    user_data_dir: PathBuf,
    grants_path: PathBuf,
    store: std::sync::Mutex<GrantsStore>,
}

impl PluginHostFs {
    pub fn new(user_data_dir: PathBuf) -> Self {
        let grants_path = user_data_dir.join("plugin-data").join(".grants.json");
        let (entries, last_load_error) = load_grants_from_disk(&grants_path);
        Self {
            user_data_dir,
            grants_path,
            store: std::sync::Mutex::new(GrantsStore {
                entries,
                last_load_error,
            }),
        }
    }

    pub async fn pick_directory(
        &self,
        app: AppHandle,
        request: PickDirectoryRequest,
    ) -> PickDirectoryResult {
        let Some(safe_plugin) = sanitize_segment(&request.plugin_id) else {
            return PickDirectoryResult {
                ok: false,
                canceled: None,
                grant_id: None,
                dir: None,
                error: Some("非法的插件 ID".to_string()),
            };
        };

        let title = request
            .title
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .unwrap_or("选择授权目录")
            .to_string();

        let default_dir = request
            .default_path
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(PathBuf::from)
            .filter(|p| p.is_dir());

        let picked = tauri::async_runtime::spawn_blocking(move || {
            let mut builder = app.dialog().file().set_title(&title);
            if let Some(dir) = default_dir {
                builder = builder.set_directory(dir);
            }
            builder.blocking_pick_folder()
        })
        .await;

        let chosen = match picked {
            Ok(Some(path)) => match path.into_path() {
                Ok(p) => p,
                Err(_) => {
                    return PickDirectoryResult {
                        ok: false,
                        canceled: Some(true),
                        grant_id: None,
                        dir: None,
                        error: None,
                    }
                }
            },
            Ok(None) => {
                return PickDirectoryResult {
                    ok: false,
                    canceled: Some(true),
                    grant_id: None,
                    dir: None,
                    error: None,
                }
            }
            Err(err) => {
                return PickDirectoryResult {
                    ok: false,
                    canceled: None,
                    grant_id: None,
                    dir: None,
                    error: Some(err.to_string()),
                }
            }
        };

        let chosen_str = chosen.to_string_lossy().to_string();
        let Ok(mut guard) = self.store.lock() else {
            return PickDirectoryResult {
                ok: false,
                canceled: None,
                grant_id: None,
                dir: None,
                error: Some("授权状态锁异常".to_string()),
            };
        };
        let existing_id = guard
            .entries
            .iter()
            .find(|(_, v)| v.plugin_id == safe_plugin && v.dir == chosen_str)
            .map(|(k, _)| k.clone());

        let grant_id = existing_id.unwrap_or_else(|| {
            Uuid::new_v4()
                .simple()
                .to_string()
                .chars()
                .take(16)
                .collect()
        });

        let mut next = guard.entries.clone();
        next.insert(
            grant_id.clone(),
            GrantRecord {
                plugin_id: safe_plugin,
                dir: chosen_str.clone(),
                updated_at: crate::path_safety::now_millis(),
            },
        );

        if let Err(err) = self.write_grants_atomic(&next) {
            return PickDirectoryResult {
                ok: false,
                canceled: None,
                grant_id: None,
                dir: None,
                error: Some(err),
            };
        }
        guard.entries = next;
        guard.last_load_error = None;

        PickDirectoryResult {
            ok: true,
            canceled: None,
            grant_id: Some(grant_id),
            dir: Some(chosen_str),
            error: None,
        }
    }

    pub fn list_grants(&self, plugin_id: &str) -> ListGrantsResult {
        let Some(safe_plugin) = sanitize_segment(plugin_id) else {
            return ListGrantsResult {
                ok: false,
                items: None,
                error: Some("非法的插件 ID".to_string()),
            };
        };

        let Ok(mut guard) = self.store.lock() else {
            return ListGrantsResult {
                ok: false,
                items: None,
                error: Some("授权状态锁异常".to_string()),
            };
        };
        if let Some(load_err) = guard.last_load_error.take() {
            return ListGrantsResult {
                ok: false,
                items: None,
                error: Some(load_err),
            };
        }
        let mut items: Vec<HostFsGrantItem> = guard
            .entries
            .iter()
            .filter(|(_, v)| v.plugin_id == safe_plugin && Path::new(&v.dir).exists())
            .map(|(grant_id, v)| HostFsGrantItem {
                grant_id: grant_id.clone(),
                dir: v.dir.clone(),
                updated_at: v.updated_at,
            })
            .collect();
        items.sort_by(|a, b| b.updated_at.cmp(&a.updated_at));
        ListGrantsResult {
            ok: true,
            items: Some(items),
            error: None,
        }
    }

    pub fn read_dir(&self, request: ReadDirRequest) -> ReadDirResult {
        let Some(grant_root) = self.resolve_grant_root(&request.plugin_id, &request.grant_id)
        else {
            return ReadDirResult {
                ok: false,
                entries: None,
                error: Some("目录未授权或已失效".to_string()),
            };
        };
        let Some(target) = resolve_inside(&grant_root, request.rel_path.as_deref().unwrap_or(""))
        else {
            return ReadDirResult {
                ok: false,
                entries: None,
                error: Some("非法的目录路径".to_string()),
            };
        };
        ReadDirResult {
            ok: true,
            entries: Some(list_directory_entries(&target)),
            error: None,
        }
    }

    pub fn read_text(&self, request: ReadTextRequest) -> ReadTextResult {
        let Some(grant_root) = self.resolve_grant_root(&request.plugin_id, &request.grant_id)
        else {
            return ReadTextResult {
                ok: false,
                content: None,
                error: Some("目录未授权或已失效".to_string()),
            };
        };
        let Some(target) = resolve_inside(&grant_root, &request.rel_path) else {
            return ReadTextResult {
                ok: false,
                content: None,
                error: Some("目标文件不存在或路径非法".to_string()),
            };
        };
        let Ok(meta) = fs::metadata(&target) else {
            return ReadTextResult {
                ok: false,
                content: None,
                error: Some("目标文件不存在或路径非法".to_string()),
            };
        };
        if !meta.is_file() {
            return ReadTextResult {
                ok: false,
                content: None,
                error: Some("目标文件不存在或路径非法".to_string()),
            };
        }
        if meta.len() > MAX_TEXT_BYTES {
            return ReadTextResult {
                ok: false,
                content: None,
                error: Some(format!("文本文件超过大小上限 ({MAX_TEXT_BYTES} bytes)")),
            };
        }
        match fs::read_to_string(&target) {
            Ok(content) => ReadTextResult {
                ok: true,
                content: Some(content),
                error: None,
            },
            Err(err) => ReadTextResult {
                ok: false,
                content: None,
                error: Some(err.to_string()),
            },
        }
    }

    pub fn read_subdir_text_batch(
        &self,
        request: ReadSubdirTextBatchRequest,
    ) -> ReadSubdirTextBatchResult {
        let Some(grant_root) = self.resolve_grant_root(&request.plugin_id, &request.grant_id)
        else {
            return ReadSubdirTextBatchResult {
                ok: false,
                items: None,
                error: Some("目录未授权或已失效".to_string()),
            };
        };
        let target_file = request.target_file.trim();
        if target_file.is_empty() {
            return ReadSubdirTextBatchResult {
                ok: false,
                items: None,
                error: Some("目标文件名不能为空".to_string()),
            };
        }
        let Some(base_dir) = resolve_inside(&grant_root, request.rel_path.as_deref().unwrap_or(""))
        else {
            return ReadSubdirTextBatchResult {
                ok: true,
                items: Some(Vec::new()),
                error: None,
            };
        };
        if !base_dir.is_dir() {
            return ReadSubdirTextBatchResult {
                ok: true,
                items: Some(Vec::new()),
                error: None,
            };
        }
        let limit = request.max_entries.unwrap_or(500).clamp(1, 2000);
        let mut items = Vec::new();
        if let Ok(entries) = fs::read_dir(&base_dir) {
            for entry in entries.flatten() {
                if items.len() >= limit {
                    break;
                }
                let path = entry.path();
                if !path.is_dir() {
                    continue;
                }
                let Some(dir_name) = entry.file_name().to_str().map(str::to_string) else {
                    continue;
                };
                let Some(target) = resolve_inside(&path, target_file) else {
                    continue;
                };
                let Ok(meta) = fs::metadata(&target) else {
                    continue;
                };
                if !meta.is_file() || meta.len() > MAX_TEXT_BYTES {
                    continue;
                }
                if let Ok(content) = fs::read_to_string(&target) {
                    items.push(SubdirTextItem { dir_name, content });
                }
            }
        }
        ReadSubdirTextBatchResult {
            ok: true,
            items: Some(items),
            error: None,
        }
    }

    pub fn import_file(&self, request: ImportFileRequest) -> ImportFileResult {
        let Some(safe_plugin) = sanitize_segment(&request.plugin_id) else {
            return ImportFileResult {
                ok: false,
                item: None,
                error: Some("非法的插件 ID".to_string()),
            };
        };
        let Some(grant_root) = self.resolve_grant_root(&safe_plugin, &request.grant_id) else {
            return ImportFileResult {
                ok: false,
                item: None,
                error: Some("目录未授权或已失效".to_string()),
            };
        };
        let Some(src_path) = resolve_inside(&grant_root, &request.rel_path) else {
            return ImportFileResult {
                ok: false,
                item: None,
                error: Some("源文件不存在或路径非法".to_string()),
            };
        };
        if !src_path.is_file() {
            return ImportFileResult {
                ok: false,
                item: None,
                error: Some("源文件不存在或路径非法".to_string()),
            };
        }
        let ext = ext_lower(&src_path);
        if !is_streamable_media_ext(&ext) {
            return ImportFileResult {
                ok: false,
                item: None,
                error: Some(format!(
                    "不支持导入该文件类型: {}",
                    if ext.is_empty() { "unknown" } else { &ext }
                )),
            };
        }

        let raw_base = request
            .target_name
            .as_deref()
            .and_then(|name| Path::new(name).file_stem().and_then(|s| s.to_str()))
            .or_else(|| src_path.file_stem().and_then(|s| s.to_str()))
            .unwrap_or("file");

        let sanitized_base: String = raw_base
            .chars()
            .map(|c| {
                if c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-') {
                    c
                } else {
                    '_'
                }
            })
            .collect();
        let trimmed_base = sanitized_base.trim_start_matches(['.', '_', '-']);
        let safe_base: String = if trimmed_base.is_empty() {
            "file".to_string()
        } else {
            trimmed_base.chars().take(80).collect()
        };
        let file_name = format!("{safe_base}{ext}");

        let plugin_data_dir = self.user_data_dir.join("plugin-data").join(&safe_plugin);
        if let Err(err) = fs::create_dir_all(&plugin_data_dir) {
            return ImportFileResult {
                ok: false,
                item: None,
                error: Some(err.to_string()),
            };
        }
        let dest_path = plugin_data_dir.join(&file_name);
        if let Err(err) = fs::copy(&src_path, &dest_path) {
            return ImportFileResult {
                ok: false,
                item: None,
                error: Some(err.to_string()),
            };
        }
        let meta = match fs::metadata(&dest_path) {
            Ok(m) => m,
            Err(err) => {
                return ImportFileResult {
                    ok: false,
                    item: None,
                    error: Some(err.to_string()),
                }
            }
        };

        ImportFileResult {
            ok: true,
            item: Some(HostFsDataFileItem {
                media_url: format!(
                    "lx-media://plugin-data/{}/{}",
                    encode_uri_component(&safe_plugin),
                    encode_uri_component(&file_name)
                ),
                file_name,
                ext,
                size: meta.len(),
                mtime: meta_mtime_ms(&meta),
            }),
            error: None,
        }
    }

    pub fn list_data_files(&self, plugin_id: &str) -> ListDataFilesResult {
        let Some(safe_plugin) = sanitize_segment(plugin_id) else {
            return ListDataFilesResult {
                ok: false,
                items: None,
                error: Some("非法的插件 ID".to_string()),
            };
        };
        let plugin_data_dir = self.user_data_dir.join("plugin-data").join(&safe_plugin);
        let mut items: Vec<HostFsDataFileItem> = list_directory_entries(&plugin_data_dir)
            .into_iter()
            .filter(|e| !e.is_directory && is_streamable_media_ext(&ext_lower(Path::new(&e.name))))
            .map(|e| {
                let ext = ext_lower(Path::new(&e.name));
                HostFsDataFileItem {
                    media_url: format!(
                        "lx-media://plugin-data/{}/{}",
                        encode_uri_component(&safe_plugin),
                        encode_uri_component(&e.name)
                    ),
                    file_name: e.name,
                    ext,
                    size: e.size,
                    mtime: e.mtime,
                }
            })
            .collect();
        items.sort_by(|a, b| b.mtime.cmp(&a.mtime));
        ListDataFilesResult {
            ok: true,
            items: Some(items),
            error: None,
        }
    }

    pub fn delete_data_file(&self, request: DeleteDataFileRequest) -> DeleteDataFileResult {
        let Some(safe_plugin) = sanitize_segment(&request.plugin_id) else {
            return DeleteDataFileResult {
                ok: false,
                deleted: None,
                error: Some("非法的插件 ID".to_string()),
            };
        };
        let Some(safe_file) = sanitize_segment(&request.file_name) else {
            return DeleteDataFileResult {
                ok: false,
                deleted: None,
                error: Some("非法的文件名".to_string()),
            };
        };
        let full = self
            .user_data_dir
            .join("plugin-data")
            .join(&safe_plugin)
            .join(&safe_file);
        if full.exists() {
            if let Err(err) = fs::remove_file(&full) {
                return DeleteDataFileResult {
                    ok: false,
                    deleted: None,
                    error: Some(err.to_string()),
                };
            }
        }
        DeleteDataFileResult {
            ok: true,
            deleted: Some(true),
            error: None,
        }
    }

    /// 解析 `lx-media://<host>/<segments...>` 对应的本地文件路径与 MIME 类型。
    pub fn resolve_media_file(
        &self,
        host: &str,
        segments: &[String],
    ) -> Option<(PathBuf, &'static str)> {
        if host == "plugin-data" && segments.len() == 2 {
            let safe_plugin = sanitize_segment(&segments[0])?;
            let safe_file = sanitize_segment(&segments[1])?;
            let ext = ext_lower(Path::new(&safe_file));
            if !is_streamable_media_ext(&ext) {
                return None;
            }
            let full = self
                .user_data_dir
                .join("plugin-data")
                .join(&safe_plugin)
                .join(&safe_file);
            if !full.is_file() {
                return None;
            }
            return Some((full, mime_by_ext(&ext)));
        }

        if host == "grant" && segments.len() >= 3 {
            let grant_root = self.resolve_grant_root(&segments[0], &segments[1])?;
            let rel = segments[2..].join("/");
            let full = resolve_inside(&grant_root, &rel)?;
            if !full.is_file() {
                return None;
            }
            let ext = ext_lower(&full);
            if !is_grant_asset_ext(&ext) {
                return None;
            }
            return Some((full, mime_by_ext(&ext)));
        }

        None
    }

    fn resolve_grant_root(&self, plugin_id: &str, grant_id: &str) -> Option<PathBuf> {
        let safe_plugin = sanitize_segment(plugin_id)?;
        let safe_grant = sanitize_segment(grant_id)?;
        let guard = self.store.lock().ok()?;
        let entry = guard.entries.get(&safe_grant)?;
        if entry.plugin_id != safe_plugin {
            return None;
        }
        let dir = PathBuf::from(&entry.dir);
        if !dir.exists() {
            return None;
        }
        Some(dir)
    }

    fn write_grants_atomic(&self, grants: &HashMap<String, GrantRecord>) -> Result<(), String> {
        if let Some(parent) = self.grants_path.parent() {
            fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
        let json = serde_json::to_string_pretty(grants).map_err(|e| e.to_string())?;
        let tmp = self.grants_path.with_extension(format!("tmp.{}", crate::path_safety::now_millis()));
        fs::write(&tmp, json).map_err(|e| e.to_string())?;
        if let Err(err) = fs::rename(&tmp, &self.grants_path) {
            // Windows 目标文件存在时兜底覆盖
            let _ = fs::remove_file(&self.grants_path);
            fs::rename(&tmp, &self.grants_path).map_err(|e| {
                let _ = fs::remove_file(&tmp);
                format!("写入授权表失败（{err}; {e}）")
            })?;
        }
        Ok(())
    }
}

fn load_grants_from_disk(path: &Path) -> (HashMap<String, GrantRecord>, Option<String>) {
    if !path.exists() {
        return (HashMap::new(), None);
    }
    let raw = match fs::read_to_string(path) {
        Ok(s) => s,
        Err(err) => return (HashMap::new(), Some(format!("读取插件目录授权表失败：{err}"))),
    };
    match serde_json::from_str::<HashMap<String, GrantRecord>>(&raw) {
        Ok(map) => (map, None),
        Err(err) => (HashMap::new(), Some(format!("插件目录授权表已损坏，请重新授权：{err}"))),
    }
}

pub fn sanitize_segment(raw: &str) -> Option<String> {
    crate::path_safety::sanitize_segment(raw)
}

fn resolve_inside(root_dir: &Path, rel_path: &str) -> Option<PathBuf> {
    let trimmed = rel_path.trim();
    let root = crate::path_safety::normalize_lexical(root_dir);
    let candidate_lexical = if trimmed.is_empty() || trimmed == "." {
        root.clone()
    } else {
        let rel = Path::new(trimmed);
        if rel.is_absolute() {
            return None;
        }
        let cand = crate::path_safety::normalize_lexical(&root.join(rel));
        if !(cand == root || cand.starts_with(&root)) {
            return None;
        }
        cand
    };
    // 规范化真实路径，阻断符号链接与 NTFS junction 逃出授权根目录
    let canon_root = fs::canonicalize(&root).ok()?;
    let canon_candidate = fs::canonicalize(&candidate_lexical).ok()?;
    if canon_candidate == canon_root || canon_candidate.starts_with(&canon_root) {
        Some(canon_candidate)
    } else {
        None
    }
}

fn list_directory_entries(target_dir: &Path) -> Vec<HostFsDirEntry> {
    if !target_dir.is_dir() {
        return Vec::new();
    }
    let mut out = Vec::new();
    let Ok(read_dir) = fs::read_dir(target_dir) else {
        return out;
    };
    for entry in read_dir.flatten() {
        let Ok(meta) = entry.metadata() else {
            continue;
        };
        let Some(name) = entry.file_name().to_str().map(str::to_string) else {
            continue;
        };
        out.push(HostFsDirEntry {
            name,
            is_directory: meta.is_dir(),
            size: meta.len(),
            mtime: meta_mtime_ms(&meta),
        });
    }
    out
}

fn meta_mtime_ms(meta: &fs::Metadata) -> u64 {
    meta.modified()
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}


fn ext_lower(path: &Path) -> String {
    path.extension()
        .and_then(|e| e.to_str())
        .map(|e| format!(".{}", e.to_ascii_lowercase()))
        .unwrap_or_default()
}

fn is_streamable_media_ext(ext: &str) -> bool {
    matches!(
        ext,
        ".mp4"
            | ".m4v"
            | ".webm"
            | ".mp3"
            | ".wav"
            | ".ogg"
            | ".gif"
            | ".jpg"
            | ".jpeg"
            | ".png"
            | ".webp"
    )
}

fn is_grant_asset_ext(ext: &str) -> bool {
    is_streamable_media_ext(ext)
        || matches!(
            ext,
            ".svg"
                | ".json"
                | ".txt"
                | ".html"
                | ".htm"
                | ".js"
                | ".mjs"
                | ".css"
                | ".wasm"
                | ".pkg"
                | ".tex"
                | ".bin"
                | ".vert"
                | ".frag"
                | ".glsl"
                | ".xml"
                | ".otf"
                | ".ttf"
                | ".woff"
                | ".woff2"
        )
}

fn mime_by_ext(ext: &str) -> &'static str {
    match ext {
        ".mp4" | ".m4v" => "video/mp4",
        ".webm" => "video/webm",
        ".mp3" => "audio/mpeg",
        ".wav" => "audio/wav",
        ".ogg" => "audio/ogg",
        ".gif" => "image/gif",
        ".jpg" | ".jpeg" => "image/jpeg",
        ".png" => "image/png",
        ".webp" => "image/webp",
        ".svg" => "image/svg+xml",
        ".json" => "application/json; charset=utf-8",
        ".txt" | ".vert" | ".frag" | ".glsl" => "text/plain; charset=utf-8",
        ".html" | ".htm" => "text/html; charset=utf-8",
        ".js" | ".mjs" => "application/javascript; charset=utf-8",
        ".css" => "text/css; charset=utf-8",
        ".wasm" => "application/wasm",
        ".xml" => "application/xml; charset=utf-8",
        ".otf" => "font/otf",
        ".ttf" => "font/ttf",
        ".woff" => "font/woff",
        ".woff2" => "font/woff2",
        _ => "application/octet-stream",
    }
}

fn encode_uri_component(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for byte in input.bytes() {
        let is_unreserved = byte.is_ascii_alphanumeric()
            || matches!(byte, b'-' | b'_' | b'.' | b'!' | b'~' | b'*' | b'\'' | b'(' | b')');
        if is_unreserved {
            out.push(byte as char);
        } else {
            out.push_str(&format!("%{byte:02X}"));
        }
    }
    out
}
