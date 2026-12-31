//! 工作区文件预览、目录树、`@` 搜索、附件读取与文件变更监听。

use std::collections::HashMap;
use std::fs;
use std::path::{Component, Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use ignore::WalkBuilder;
use notify::{Event, RecommendedWatcher, RecursiveMode, Watcher};
use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Emitter};
use tauri_plugin_opener::OpenerExt;
use url::Url;
use uuid::Uuid;

use crate::identity::{HostIdentity, RemoteIdentity};

const MAX_TEXT_BYTES: usize = 2 * 1024 * 1024;
const MAX_TEXT_LINES: usize = 20_000;
const PREVIEW_IMAGE_MAX_BYTES: usize = 16 * 1024 * 1024;
const MENTION_ATTACHMENT_MAX_BYTES: usize = 20 * 1024 * 1024;
const MENTION_IMAGE_MAX_BYTES: usize = 10 * 1024 * 1024;
const WORKSPACE_ROOT_TTL: Duration = Duration::from_secs(30);
const MAX_WORKSPACE_ROOT_ENTRIES: usize = 200;
const DIR_PAGE_SIZE: usize = 200;
const DIR_MAX_ENTRIES: usize = 2000;
const SEARCH_MAX_RESULTS: usize = 100;
const SEARCH_BUDGET: Duration = Duration::from_millis(400);
const ATTACHMENT_TEMP_DIR_NAME: &str = "lingxi-session-attachments";

pub(crate) const IGNORED_DIRS: &[&str] = &[
    ".git",
    "node_modules",
    "target",
    "dist",
    ".idea",
    "__pycache__",
    ".gradle",
    ".next",
    ".nuxt",
];

#[derive(Serialize)]
#[serde(untagged)]
pub enum NativeFileResult<T: Serialize> {
    Ok { ok: bool, data: T },
    Err { ok: bool, error: String },
}

impl<T: Serialize> NativeFileResult<T> {
    pub fn ok(data: T) -> Self {
        Self::Ok { ok: true, data }
    }
    pub fn err(msg: impl Into<String>) -> Self {
        Self::Err {
            ok: false,
            error: msg.into(),
        }
    }
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FilePreviewIpcRequest {
    pub session_id: Option<serde_json::Value>,
    pub workspace_id: Option<serde_json::Value>,
    pub path: String,
    pub base_url: Option<String>,
    #[serde(default)]
    pub watch: Option<bool>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RevealFileRequest {
    pub session_id: Option<serde_json::Value>,
    pub workspace_id: Option<serde_json::Value>,
    pub path: String,
    pub base_url: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkspaceDirRequest {
    pub session_id: Option<serde_json::Value>,
    pub workspace_id: Option<serde_json::Value>,
    pub base_url: String,
    pub path: String,
    pub offset: Option<usize>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkspaceSearchRequest {
    pub session_id: Option<serde_json::Value>,
    pub workspace_id: Option<serde_json::Value>,
    pub base_url: String,
    pub keyword: String,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MentionFileReadRequest {
    pub session_id: Option<serde_json::Value>,
    pub workspace_id: Option<serde_json::Value>,
    pub base_url: String,
    pub path: String,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SessionAttachmentOpenRequest {
    pub session_id: serde_json::Value,
    pub attachment_id: String,
    pub name: Option<String>,
    pub extension: Option<String>,
    pub base_url: Option<String>,
}

#[derive(Serialize)]
#[serde(tag = "kind", rename_all = "lowercase")]
pub enum FilePreviewPayload {
    Text {
        path: String,
        content: String,
        encoding: String,
        size: u64,
        truncated: bool,
        #[serde(rename = "watchId", skip_serializing_if = "Option::is_none")]
        watch_id: Option<String>,
    },
    Image {
        path: String,
        mime: String,
        size: u64,
        bytes: Vec<u8>,
        #[serde(rename = "watchId", skip_serializing_if = "Option::is_none")]
        watch_id: Option<String>,
    },
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkspaceDirEntry {
    pub name: String,
    pub path: String,
    pub dir: bool,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkspaceDirListing {
    pub path: String,
    pub entries: Vec<WorkspaceDirEntry>,
    pub total: usize,
    pub has_more: bool,
    pub capped: bool,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkspaceSearchResult {
    pub results: Vec<WorkspaceDirEntry>,
    pub truncated: bool,
    pub partial: bool,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkspaceAttachmentReadResult {
    pub path: String,
    pub name: String,
    pub size: usize,
    pub bytes: Vec<u8>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkspaceImageReadResult {
    pub path: String,
    pub name: String,
    pub mime: String,
    pub size: usize,
    pub bytes: Vec<u8>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SessionAttachmentOpenResult {
    pub revealed: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub path: Option<String>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct MaterializedAttachment {
    pub path: String,
}

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct FileChangedEvent {
    watch_id: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct ApiEnvelope<T> {
    code: i64,
    data: Option<T>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct SessionInfo {
    cwd: Option<String>,
    root_session_id: Option<serde_json::Value>,
    workspace_id: Option<serde_json::Value>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct WorkspaceInfo {
    host_dir: Option<String>,
}

fn non_empty_path(raw: Option<String>) -> Option<PathBuf> {
    raw.map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .map(PathBuf::from)
}

pub struct FilePreviewManager {
    client: reqwest::Client,
    host_identity: Arc<HostIdentity>,
    remote_identity: Arc<RemoteIdentity>,
    workspace_cache: Mutex<HashMap<String, (PathBuf, Instant)>>,
    watchers: Mutex<HashMap<String, RecommendedWatcher>>,
}

impl FilePreviewManager {
    pub fn new(host_identity: Arc<HostIdentity>, remote_identity: Arc<RemoteIdentity>) -> Self {
        let client = reqwest::Client::builder()
            .timeout(Duration::from_secs(10))
            .redirect(reqwest::redirect::Policy::none())
            .build()
            .expect("构建 FilePreview HTTP 客户端失败");
        Self {
            client,
            host_identity,
            remote_identity,
            workspace_cache: Mutex::new(HashMap::new()),
            watchers: Mutex::new(HashMap::new()),
        }
    }

    async fn resolve_local_base(&self, raw: Option<&str>) -> Result<String, String> {
        let input = raw.unwrap_or("http://localhost:8088").trim();
        let url = Url::parse(input).map_err(|_| "无法识别的后端地址".to_string())?;
        if (url.scheme() != "http" && url.scheme() != "https")
            || !url.username().is_empty()
            || url.password().is_some()
            || url.query().is_some()
            || url.fragment().is_some()
            || url.path() != "/"
        {
            return Err("无法识别的后端地址".to_string());
        }
        let origin = url.origin().ascii_serialization();
        if !self.host_identity.is_local_backend(&origin).await {
            return Err(
                "后端不在这台机器上（或版本过旧未提供机器标识），无法直接预览本地文件".to_string(),
            );
        }
        Ok(origin)
    }

    async fn fetch_data<T: serde::de::DeserializeOwned>(
        &self,
        base: &str,
        endpoint: &str,
    ) -> Result<T, String> {
        let token = self.remote_identity.auth_token(base).await.token;
        let mut req = self.client.get(format!("{base}{endpoint}"));
        if let Some(tok) = token {
            req = req.header("Authorization", format!("Bearer {tok}"));
        }
        let resp = req
            .send()
            .await
            .map_err(|_| "无法读取会话工作空间，请检查本地服务".to_string())?;
        if resp.status().as_u16() == 401 {
            return Err("本地访问凭证无效或未就绪，请重试或重启应用".to_string());
        }
        if !resp.status().is_success() {
            return Err("无法读取会话工作空间，请检查本地服务".to_string());
        }
        let env = resp
            .json::<ApiEnvelope<T>>()
            .await
            .map_err(|_| "无法解析后端工作空间响应".to_string())?;
        if env.code != 1 {
            return Err("会话或工作空间不存在".to_string());
        }
        env.data.ok_or_else(|| "会话或工作空间不存在".to_string())
    }

    async fn fetch_workspace_dir(&self, base: &str, ws_id: &str) -> Result<PathBuf, String> {
        let ws: WorkspaceInfo = self
            .fetch_data(base, &format!("/workspace/find/{ws_id}"))
            .await?;
        non_empty_path(ws.host_dir).ok_or_else(|| "会话没有可用的本地工作目录".to_string())
    }

    async fn resolve_workspace_root(
        &self,
        base_url: Option<&str>,
        session_id: Option<&serde_json::Value>,
        workspace_id: Option<&serde_json::Value>,
    ) -> Result<PathBuf, String> {
        let base = self.resolve_local_base(base_url).await?;
        let sid = parse_numeric_id(session_id);
        let wid = parse_numeric_id(workspace_id);

        if sid.is_none() {
            let ws_id =
                wid.ok_or_else(|| "当前会话未绑定本地工作目录，请先选择项目工作空间".to_string())?;
            let key = format!("{base}|ws:{ws_id}");
            if let Some(root) = self.cached_root(&key) {
                return Ok(root);
            }
            let root = self.fetch_workspace_dir(&base, &ws_id).await?;
            self.cache_root(key, root.clone());
            return Ok(root);
        }

        let sid_str = sid.unwrap();
        let key = format!("{base}|{sid_str}");
        if let Some(root) = self.cached_root(&key) {
            return Ok(root);
        }
        let session: SessionInfo = self
            .fetch_data(&base, &format!("/session/{sid_str}"))
            .await?;

        // 1. 现行口径：SessionVO 直接携带规范化 cwd
        if let Some(root) = non_empty_path(session.cwd) {
            self.cache_root(key, root.clone());
            return Ok(root);
        }

        // 2. 子会话自身 cwd 为空，沿 rootSessionId 回溯根会话的 cwd
        if let Some(root_sid) = parse_numeric_id(session.root_session_id.as_ref())
            .filter(|id| id != "0" && id != &sid_str)
        {
            if let Ok(root_session) = self
                .fetch_data::<SessionInfo>(&base, &format!("/session/{root_sid}"))
                .await
            {
                if let Some(root) = non_empty_path(root_session.cwd) {
                    self.cache_root(key, root.clone());
                    return Ok(root);
                }
            }
        }

        // 3. 兼容回退：若仍带有 workspaceId，则走 /workspace/find/{id}
        if let Some(ws_id) = parse_numeric_id(session.workspace_id.as_ref()).or(wid) {
            let root = self.fetch_workspace_dir(&base, &ws_id).await?;
            self.cache_root(key, root.clone());
            return Ok(root);
        }

        Err("当前会话未绑定本地工作目录，请先选择项目工作空间".to_string())
    }

    fn cached_root(&self, key: &str) -> Option<PathBuf> {
        let cache = self.workspace_cache.lock().unwrap();
        let (path, at) = cache.get(key)?;
        if at.elapsed() < WORKSPACE_ROOT_TTL {
            Some(path.clone())
        } else {
            None
        }
    }

    fn cache_root(&self, key: String, root: PathBuf) {
        let mut cache = self.workspace_cache.lock().unwrap();
        cache.insert(key, (root, Instant::now()));
        if cache.len() > MAX_WORKSPACE_ROOT_ENTRIES {
            cache.retain(|_, (_, at)| at.elapsed() < WORKSPACE_ROOT_TTL);
        }
    }

    async fn resolve_reveal_path(
        &self,
        raw_path: &str,
        base_url: Option<&str>,
        session_id: Option<&serde_json::Value>,
        workspace_id: Option<&serde_json::Value>,
    ) -> Result<PathBuf, String> {
        if raw_path.trim().is_empty() || raw_path.contains('\0') {
            return Err("文件路径不能为空".to_string());
        }
        let candidate = Path::new(raw_path);
        if candidate.is_absolute() {
            fs::metadata(candidate).map_err(|_| "路径不存在或无法访问".to_string())?;
            return Ok(candidate.to_path_buf());
        }
        let root = self
            .resolve_workspace_root(base_url, session_id, workspace_id)
            .await?;
        resolve_path_within_root(&root, raw_path)
    }

    async fn resolve_file_path(
        &self,
        raw_path: &str,
        base_url: Option<&str>,
        session_id: Option<&serde_json::Value>,
        workspace_id: Option<&serde_json::Value>,
    ) -> Result<PathBuf, String> {
        let path = self
            .resolve_reveal_path(raw_path, base_url, session_id, workspace_id)
            .await?;
        if !path.is_file() {
            return Err("目标路径不是文件".to_string());
        }
        Ok(path)
    }

    pub async fn read_preview(
        &self,
        app: &AppHandle,
        req: FilePreviewIpcRequest,
    ) -> NativeFileResult<FilePreviewPayload> {
        let file_path = match self
            .resolve_file_path(
                &req.path,
                req.base_url.as_deref(),
                req.session_id.as_ref(),
                req.workspace_id.as_ref(),
            )
            .await
        {
            Ok(p) => p,
            Err(e) => return NativeFileResult::err(e),
        };

        let meta = match fs::metadata(&file_path) {
            Ok(m) if m.is_file() => m,
            _ => return NativeFileResult::err("文件不存在或无法读取"),
        };
        let size = meta.len();

        let ext = file_path
            .extension()
            .and_then(|s| s.to_str())
            .map(|s| format!(".{}", s.to_ascii_lowercase()))
            .unwrap_or_default();

        let watch_id = if req.watch.unwrap_or(false) {
            self.start_watch(app, &file_path)
        } else {
            None
        };

        match build_preview_payload(&file_path, size, &ext, watch_id.clone()) {
            Ok(payload) => NativeFileResult::ok(payload),
            Err(error) => {
                // 失败路径同样要摘掉监听，否则每次失败都留一个没人认领的 watcher
                if let Some(id) = watch_id.as_deref() {
                    let _ = self.unwatch(id);
                }
                NativeFileResult::err(error)
            }
        }
    }

    fn start_watch(&self, app: &AppHandle, target_file: &Path) -> Option<String> {
        let parent = target_file.parent()?.to_path_buf();
        let target_name = target_file.file_name()?.to_os_string();
        let watch_id = Uuid::new_v4().to_string();
        let watch_id_clone = watch_id.clone();
        let app_clone = app.clone();

        let mut watcher = notify::recommended_watcher(move |res: Result<Event, notify::Error>| {
            if let Ok(event) = res {
                let matched = event
                    .paths
                    .iter()
                    .any(|p| p.file_name() == Some(target_name.as_os_str()));
                if matched {
                    let _ = app_clone.emit_to(
                        "main",
                        "file-preview:changed",
                        FileChangedEvent {
                            watch_id: watch_id_clone.clone(),
                        },
                    );
                }
            }
        })
        .ok()?;

        watcher.watch(&parent, RecursiveMode::NonRecursive).ok()?;
        self.watchers
            .lock()
            .unwrap()
            .insert(watch_id.clone(), watcher);
        Some(watch_id)
    }

    pub fn unwatch(&self, watch_id: &str) -> NativeFileResult<()> {
        self.watchers.lock().unwrap().remove(watch_id);
        NativeFileResult::ok(())
    }

    pub async fn open_file(
        &self,
        app: &AppHandle,
        req: FilePreviewIpcRequest,
    ) -> NativeFileResult<()> {
        let file_path = match self
            .resolve_file_path(
                &req.path,
                req.base_url.as_deref(),
                req.session_id.as_ref(),
                req.workspace_id.as_ref(),
            )
            .await
        {
            Ok(p) => p,
            Err(e) => return NativeFileResult::err(e),
        };

        let ext = file_path
            .extension()
            .and_then(|s| s.to_str())
            .map(|s| format!(".{}", s.to_ascii_lowercase()))
            .unwrap_or_default();

        let res = if is_open_safe_ext(&ext) {
            app.opener()
                .open_path(file_path.to_string_lossy().as_ref(), None::<&str>)
        } else {
            app.opener().reveal_item_in_dir(&file_path)
        };

        match res {
            Ok(()) => NativeFileResult::ok(()),
            Err(e) => NativeFileResult::err(format!("打开文件失败: {e}")),
        }
    }

    pub async fn reveal_file(
        &self,
        app: &AppHandle,
        req: RevealFileRequest,
    ) -> NativeFileResult<()> {
        let target_path = match self
            .resolve_reveal_path(
                &req.path,
                req.base_url.as_deref(),
                req.session_id.as_ref(),
                req.workspace_id.as_ref(),
            )
            .await
        {
            Ok(p) => p,
            Err(e) => return NativeFileResult::err(e),
        };
        let res = if target_path.is_dir() {
            app.opener()
                .open_path(target_path.to_string_lossy().as_ref(), None::<&str>)
        } else {
            app.opener().reveal_item_in_dir(&target_path)
        };
        match res {
            Ok(()) => NativeFileResult::ok(()),
            Err(e) => NativeFileResult::err(format!("定位文件失败: {e}")),
        }
    }

    pub async fn list_dir(
        &self,
        req: WorkspaceDirRequest,
    ) -> NativeFileResult<WorkspaceDirListing> {
        let root = match self
            .resolve_workspace_root(
                Some(&req.base_url),
                req.session_id.as_ref(),
                req.workspace_id.as_ref(),
            )
            .await
        {
            Ok(r) => r,
            Err(e) => return NativeFileResult::err(e),
        };

        let rel = req.path.trim().trim_start_matches(['/', '\\']);
        let target_dir = if rel.is_empty() {
            root.clone()
        } else {
            match resolve_dir_within_root(&root, rel) {
                Ok(d) => d,
                Err(e) => return NativeFileResult::err(e),
            }
        };

        let rd = match fs::read_dir(&target_dir) {
            Ok(r) => r,
            Err(e) => return NativeFileResult::err(format!("读取目录失败: {e}")),
        };

        let mut all = Vec::new();
        let mut capped = false;
        for entry in rd.flatten() {
            let name = entry.file_name().to_string_lossy().into_owned();
            if IGNORED_DIRS.contains(&name.as_str()) {
                continue;
            }
            let Ok(ft) = entry.file_type() else { continue };
            let is_dir = ft.is_dir();
            if !is_dir && !ft.is_file() {
                continue;
            }
            let rel_path = if rel.is_empty() {
                name.clone()
            } else {
                format!("{}/{}", rel.replace('\\', "/").trim_end_matches('/'), name)
            };
            all.push(WorkspaceDirEntry {
                name,
                path: rel_path,
                dir: is_dir,
            });
            if all.len() >= DIR_MAX_ENTRIES {
                capped = true;
                break;
            }
        }

        all.sort_by(|a, b| {
            b.dir
                .cmp(&a.dir)
                .then_with(|| a.name.to_ascii_lowercase().cmp(&b.name.to_ascii_lowercase()))
        });

        let total = all.len();
        let offset = req.offset.unwrap_or(0).min(total);
        let end = (offset + DIR_PAGE_SIZE).min(total);
        let page = all.into_iter().skip(offset).take(end - offset).collect();

        NativeFileResult::ok(WorkspaceDirListing {
            path: rel.replace('\\', "/"),
            entries: page,
            total,
            has_more: end < total,
            capped,
        })
    }

    pub async fn search_files(
        &self,
        req: WorkspaceSearchRequest,
    ) -> NativeFileResult<WorkspaceSearchResult> {
        let root = match self
            .resolve_workspace_root(
                Some(&req.base_url),
                req.session_id.as_ref(),
                req.workspace_id.as_ref(),
            )
            .await
        {
            Ok(r) => r,
            Err(e) => return NativeFileResult::err(e),
        };

        let keyword = req.keyword.trim().to_ascii_lowercase();
        let started = Instant::now();
        let mut results = Vec::new();
        let mut truncated = false;
        let mut partial = false;

        let walker = WalkBuilder::new(&root)
            .hidden(false)
            .git_ignore(true)
            .filter_entry(|e| {
                let name = e.file_name().to_string_lossy();
                !IGNORED_DIRS.contains(&name.as_ref())
            })
            .build();

        for entry in walker.flatten() {
            if started.elapsed() >= SEARCH_BUDGET {
                partial = true;
                break;
            }
            let path = entry.path();
            if path == root {
                continue;
            }
            let Ok(rel) = path.strip_prefix(&root) else {
                continue;
            };
            let rel_str = rel.to_string_lossy().replace('\\', "/");
            let name = entry.file_name().to_string_lossy().into_owned();
            if !keyword.is_empty() && !rel_str.to_ascii_lowercase().contains(&keyword) {
                continue;
            }
            let is_dir = entry.file_type().map(|t| t.is_dir()).unwrap_or(false);
            results.push(WorkspaceDirEntry {
                name,
                path: rel_str,
                dir: is_dir,
            });
            if results.len() >= SEARCH_MAX_RESULTS {
                truncated = true;
                break;
            }
        }

        NativeFileResult::ok(WorkspaceSearchResult {
            results,
            truncated,
            partial,
        })
    }

    pub async fn resolve_code_definitions(
        &self,
        req: crate::code_navigation::CodeDefinitionRequest,
    ) -> NativeFileResult<crate::code_navigation::CodeDefinitionResult> {
        let explicit_dir = non_empty_path(req.workspace_dir).filter(|p| p.is_dir());
        let workspace_root = match explicit_dir {
            Some(dir) => Some(dir),
            None => self
                .resolve_workspace_root(
                    req.base_url.as_deref(),
                    req.session_id.as_ref(),
                    req.workspace_id.as_ref(),
                )
                .await
                .ok(),
        };

        let raw_current = req.current_file_path.trim();
        let current_file = if raw_current.is_empty() {
            workspace_root.clone().unwrap_or_default()
        } else {
            let p = PathBuf::from(raw_current);
            if p.is_absolute() {
                p
            } else if let Some(ref root) = workspace_root {
                root.join(&p)
            } else {
                p
            }
        };

        let root = workspace_root
            .unwrap_or_else(|| crate::code_navigation::infer_project_root(&current_file));
        if !root.is_dir() {
            return NativeFileResult::err("无法定位工作区目录");
        }

        let symbol = req.symbol;
        let import_hints = req.import_hints;
        let direct_import_path = req.direct_import_path;
        let is_call = req.is_call;

        match tokio::task::spawn_blocking(move || {
            crate::code_navigation::resolve_definitions_in_workspace(
                &crate::code_navigation::DefinitionQuery {
                    workspace_root: &root,
                    current_file: &current_file,
                    symbol: &symbol,
                    import_hints: &import_hints,
                    direct_import_path: direct_import_path.as_deref(),
                    is_call,
                },
            )
        })
        .await
        {
            Ok(result) => NativeFileResult::ok(result),
            Err(err) => NativeFileResult::err(format!("解析符号定义失败: {err}")),
        }
    }

    pub async fn read_workspace_attachment(
        &self,
        req: MentionFileReadRequest,
    ) -> NativeFileResult<WorkspaceAttachmentReadResult> {
        let file_path = match self
            .resolve_file_path(
                &req.path,
                Some(&req.base_url),
                req.session_id.as_ref(),
                req.workspace_id.as_ref(),
            )
            .await
        {
            Ok(p) => p,
            Err(e) => return NativeFileResult::err(e),
        };
        let meta = match fs::metadata(&file_path) {
            Ok(m) if m.is_file() => m,
            _ => return NativeFileResult::err("附件文件不存在"),
        };
        if meta.len() as usize > MENTION_ATTACHMENT_MAX_BYTES {
            return NativeFileResult::err("附件超过 20MB 上限");
        }
        let bytes = match fs::read(&file_path) {
            Ok(b) => b,
            Err(e) => return NativeFileResult::err(format!("读取附件失败: {e}")),
        };
        let name = file_path
            .file_name()
            .map(|s| s.to_string_lossy().into_owned())
            .unwrap_or_else(|| "attachment".to_string());
        let size = bytes.len();
        NativeFileResult::ok(WorkspaceAttachmentReadResult {
            path: req.path,
            name,
            size,
            bytes,
        })
    }

    pub async fn read_workspace_image(
        &self,
        req: MentionFileReadRequest,
    ) -> NativeFileResult<WorkspaceImageReadResult> {
        let file_path = match self
            .resolve_file_path(
                &req.path,
                Some(&req.base_url),
                req.session_id.as_ref(),
                req.workspace_id.as_ref(),
            )
            .await
        {
            Ok(p) => p,
            Err(e) => return NativeFileResult::err(e),
        };
        let ext = file_path
            .extension()
            .and_then(|s| s.to_str())
            .map(|s| format!(".{}", s.to_ascii_lowercase()))
            .unwrap_or_default();
        let Some(mime) = mention_image_mime(&ext) else {
            return NativeFileResult::err("仅支持 PNG / JPEG / WEBP / GIF 图片");
        };
        let meta = match fs::metadata(&file_path) {
            Ok(m) if m.is_file() => m,
            _ => return NativeFileResult::err("图片文件不存在"),
        };
        if meta.len() as usize > MENTION_IMAGE_MAX_BYTES {
            return NativeFileResult::err("图片超过 10MB 上限");
        }
        let bytes = match fs::read(&file_path) {
            Ok(b) => b,
            Err(e) => return NativeFileResult::err(format!("读取图片失败: {e}")),
        };
        let name = file_path
            .file_name()
            .map(|s| s.to_string_lossy().into_owned())
            .unwrap_or_else(|| "image.png".to_string());
        let size = bytes.len();
        NativeFileResult::ok(WorkspaceImageReadResult {
            path: req.path,
            name,
            mime: mime.to_string(),
            size,
            bytes,
        })
    }

    async fn download_session_attachment(
        &self,
        req: &SessionAttachmentOpenRequest,
    ) -> Result<(PathBuf, String), String> {
        let sid = parse_numeric_id(Some(&req.session_id))
            .ok_or_else(|| "会话标识无效".to_string())?;
        let att_id = req.attachment_id.trim();
        if att_id.len() != 32 || !att_id.chars().all(|c| c.is_ascii_hexdigit()) {
            return Err("附件标识无效".to_string());
        }
        let base = Url::parse(req.base_url.as_deref().unwrap_or("http://localhost:8088").trim())
            .map_err(|_| "后端地址无效".to_string())?
            .origin()
            .ascii_serialization();
        let token = self.remote_identity.auth_token(&base).await.token;
        let url = format!("{base}/session/{sid}/attachments/{att_id}/download");
        let mut http_req = self.client.get(&url);
        if let Some(tok) = token {
            http_req = http_req.header("Authorization", format!("Bearer {tok}"));
        }
        let resp = http_req
            .send()
            .await
            .map_err(|e| format!("拉取会话附件失败: {e}"))?;
        if !resp.status().is_success() {
            return Err(format!("拉取会话附件失败（HTTP {}）", resp.status().as_u16()));
        }
        let bytes = resp
            .bytes()
            .await
            .map_err(|e| format!("读取附件内容失败: {e}"))?;
        let safe_name = sanitize_attachment_name(req.name.as_deref(), req.extension.as_deref());
        let dir = std::env::temp_dir()
            .join(ATTACHMENT_TEMP_DIR_NAME)
            .join(att_id);
        fs::create_dir_all(&dir).map_err(|e| format!("创建附件临时目录失败: {e}"))?;
        let target = dir.join(&safe_name);
        fs::write(&target, &bytes).map_err(|e| format!("写入附件临时文件失败: {e}"))?;
        Ok((target, safe_name))
    }

    pub async fn open_session_attachment(
        &self,
        app: &AppHandle,
        req: SessionAttachmentOpenRequest,
    ) -> NativeFileResult<SessionAttachmentOpenResult> {
        let (target, safe_name) = match self.download_session_attachment(&req).await {
            Ok(v) => v,
            Err(e) => return NativeFileResult::err(e),
        };
        let ext = Path::new(&safe_name)
            .extension()
            .and_then(|s| s.to_str())
            .map(|s| format!(".{}", s.to_ascii_lowercase()))
            .unwrap_or_default();
        let revealed = !is_attachment_open_safe_ext(&ext);
        let res = if revealed {
            app.opener().reveal_item_in_dir(&target)
        } else {
            app.opener()
                .open_path(target.to_string_lossy().as_ref(), None::<&str>)
        };
        match res {
            Ok(()) => NativeFileResult::ok(SessionAttachmentOpenResult {
                revealed,
                path: Some(target.to_string_lossy().into_owned()),
            }),
            Err(e) => NativeFileResult::err(format!("打开附件失败: {e}")),
        }
    }

    pub async fn materialize_session_attachment(
        &self,
        req: SessionAttachmentOpenRequest,
    ) -> NativeFileResult<MaterializedAttachment> {
        match self.download_session_attachment(&req).await {
            Ok((target, _)) => NativeFileResult::ok(MaterializedAttachment {
                path: target.to_string_lossy().into_owned(),
            }),
            Err(e) => NativeFileResult::err(e),
        }
    }
}

fn parse_numeric_id(val: Option<&serde_json::Value>) -> Option<String> {
    let raw = match val? {
        serde_json::Value::Number(n) => n.to_string(),
        serde_json::Value::String(s) => s.trim().to_string(),
        _ => return None,
    };
    if !raw.is_empty() && raw.chars().all(|c| c.is_ascii_digit()) {
        Some(raw)
    } else {
        None
    }
}

fn resolve_path_within_root(root: &Path, rel: &str) -> Result<PathBuf, String> {
    let rel_path = Path::new(rel);
    for comp in rel_path.components() {
        if matches!(comp, Component::ParentDir | Component::RootDir | Component::Prefix(_)) {
            return Err("路径不能越出工作区".to_string());
        }
    }
    let joined = root.join(rel_path);
    let canon_root = fs::canonicalize(root).map_err(|_| "工作区目录不存在".to_string())?;
    let canon = fs::canonicalize(&joined).map_err(|_| "路径不存在或无法访问".to_string())?;
    if !canon.starts_with(&canon_root) {
        return Err("路径越出工作区边界".to_string());
    }
    Ok(canon)
}

fn resolve_dir_within_root(root: &Path, rel: &str) -> Result<PathBuf, String> {
    let canon_dir = resolve_path_within_root(root, rel)?;
    if !canon_dir.is_dir() {
        return Err("目标路径不是目录".to_string());
    }
    Ok(canon_dir)
}

/// 有界读取：最多读 `max_bytes` 字节，不把整个文件拉进内存。
fn read_prefix(path: &Path, max_bytes: usize) -> Result<Vec<u8>, String> {
    use std::io::Read;
    let file = fs::File::open(path).map_err(|e| format!("读取文件失败: {e}"))?;
    let mut buf = Vec::with_capacity(max_bytes.min(MAX_TEXT_BYTES));
    file.take(max_bytes as u64)
        .read_to_end(&mut buf)
        .map_err(|e| format!("读取文件失败: {e}"))?;
    Ok(buf)
}

/// 组装预览数据：图片按上限直读，文本只读前缀再判二进制与行数上限。
fn build_preview_payload(
    file_path: &Path,
    size: u64,
    ext: &str,
    watch_id: Option<String>,
) -> Result<FilePreviewPayload, String> {
    if let Some(mime) = preview_image_mime(ext) {
        if size as usize > PREVIEW_IMAGE_MAX_BYTES {
            return Err("图片超过 16MB 预览上限".to_string());
        }
        let bytes = fs::read(file_path).map_err(|e| format!("读取图片失败: {e}"))?;
        return Ok(FilePreviewPayload::Image {
            path: file_path.to_string_lossy().into_owned(),
            mime: mime.to_string(),
            size,
            bytes,
            watch_id,
        });
    }

    let raw = read_prefix(file_path, (size as usize).min(MAX_TEXT_BYTES))?;

    // 检测明显二进制文件（前 8KB 含 NUL 字节）
    let probe_len = raw.len().min(8192);
    if raw[..probe_len].contains(&0) {
        return Err("二进制文件暂不支持文本预览".to_string());
    }

    let mut truncated = size as usize > MAX_TEXT_BYTES;
    let decoded = String::from_utf8_lossy(&raw).into_owned();
    let mut lines = Vec::new();
    for (idx, line) in decoded.lines().enumerate() {
        if idx >= MAX_TEXT_LINES {
            truncated = true;
            break;
        }
        lines.push(line);
    }
    Ok(FilePreviewPayload::Text {
        path: file_path.to_string_lossy().into_owned(),
        content: lines.join("\n"),
        encoding: "utf-8".to_string(),
        size,
        truncated,
        watch_id,
    })
}

fn preview_image_mime(ext: &str) -> Option<&'static str> {
    match ext {
        ".png" => Some("image/png"),
        ".jpg" | ".jpeg" | ".jfif" => Some("image/jpeg"),
        ".webp" => Some("image/webp"),
        ".gif" => Some("image/gif"),
        ".bmp" => Some("image/bmp"),
        ".ico" => Some("image/x-icon"),
        ".svg" => Some("image/svg+xml"),
        ".avif" => Some("image/avif"),
        ".apng" => Some("image/apng"),
        _ => None,
    }
}

fn mention_image_mime(ext: &str) -> Option<&'static str> {
    match ext {
        ".png" => Some("image/png"),
        ".jpg" | ".jpeg" => Some("image/jpeg"),
        ".webp" => Some("image/webp"),
        ".gif" => Some("image/gif"),
        _ => None,
    }
}

fn is_open_safe_ext(ext: &str) -> bool {
    preview_image_mime(ext).is_some()
        || matches!(
            ext,
            ".txt" | ".md" | ".java" | ".json" | ".yaml" | ".yml" | ".xml" | ".vue" | ".ts"
                | ".tsx" | ".css" | ".scss" | ".sql" | ".csv" | ".log" | ".properties" | ".kt"
                | ".go" | ".rs" | ".c" | ".h" | ".cpp"
        )
}

fn is_attachment_open_safe_ext(ext: &str) -> bool {
    is_open_safe_ext(ext)
        || matches!(
            ext,
            ".pdf" | ".docx" | ".pptx" | ".xlsx" | ".html" | ".htm" | ".ini" | ".toml" | ".conf"
                | ".gradle"
        )
}

fn sanitize_attachment_name(raw_name: Option<&str>, fallback_ext: Option<&str>) -> String {
    let base = raw_name
        .unwrap_or("")
        .split(['/', '\\'])
        .filter(|s| !s.is_empty())
        .last()
        .unwrap_or("");
    let cleaned: String = base
        .chars()
        .map(|c| {
            if matches!(c, '<' | '>' | ':' | '"' | '/' | '\\' | '|' | '?' | '*') || (c as u32) < 32
            {
                '_'
            } else {
                c
            }
        })
        .collect();
    let trimmed = cleaned.trim();
    let safe = if trimmed.is_empty() || trimmed == "." || trimmed == ".." {
        "attachment"
    } else {
        trimmed
    };
    let ext = Path::new(safe)
        .extension()
        .and_then(|s| s.to_str())
        .map(|s| format!(".{}", s.to_ascii_lowercase()))
        .or_else(|| {
            fallback_ext.map(|f| {
                let f = f.trim().trim_start_matches('.');
                let clean: String = f.chars().filter(|c| c.is_ascii_alphanumeric()).collect();
                if clean.is_empty() {
                    String::new()
                } else {
                    format!(".{}", clean.to_ascii_lowercase())
                }
            })
        })
        .unwrap_or_default();
    if safe.to_ascii_lowercase().ends_with(&ext) {
        safe.to_string()
    } else {
        format!("{safe}{ext}")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_file(name: &str, bytes: &[u8]) -> std::path::PathBuf {
        let dir = std::env::temp_dir().join(format!("lx-preview-test-{}", uuid::Uuid::new_v4()));
        fs::create_dir_all(&dir).unwrap();
        let path = dir.join(name);
        fs::write(&path, bytes).unwrap();
        path
    }

    #[test]
    fn text_preview_reads_bounded_prefix_and_flags_truncation() {
        // 超过 MAX_TEXT_BYTES 的文本：只读前缀，仍然标记 truncated
        let oversized = "a".repeat(MAX_TEXT_BYTES + 1024);
        let big = temp_file("big.txt", oversized.as_bytes());
        let size = fs::metadata(&big).unwrap().len();

        let prefix = read_prefix(&big, (size as usize).min(MAX_TEXT_BYTES)).unwrap();
        assert_eq!(prefix.len(), MAX_TEXT_BYTES, "只读上限内的字节");

        let payload = build_preview_payload(&big, size, ".txt", None).unwrap();
        match payload {
            FilePreviewPayload::Text {
                truncated, content, ..
            } => {
                assert!(truncated, "超出上限的文件必须标记已截断");
                assert!(content.len() <= MAX_TEXT_BYTES);
            }
            _ => panic!("文本文件应返回文本预览"),
        }
        fs::remove_dir_all(big.parent().unwrap()).ok();
    }

    #[test]
    fn text_preview_rejects_binary_without_reading_whole_file() {
        let mut bytes = vec![b'x'; 4096];
        bytes[10] = 0;
        let bin = temp_file("model.glb", &bytes);
        let size = fs::metadata(&bin).unwrap().len();

        let err = match build_preview_payload(&bin, size, ".glb", None) {
            Ok(_) => panic!("含 NUL 字节的文件不该当成文本预览"),
            Err(err) => err,
        };
        assert_eq!(err, "二进制文件暂不支持文本预览");
        fs::remove_dir_all(bin.parent().unwrap()).ok();
    }
}
