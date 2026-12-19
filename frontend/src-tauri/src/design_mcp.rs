//! Design 画布与内置 MCP 之间的宿主桥接器。
//!
//! 通过 `design-mcp:request` / `design_mcp_respond` 与主窗口内激活的 Design 画布通信，
//! 保留渲染层返回的精确错误码（如 `TARGET_NOT_FOUND`）供工具层分支处理，
//! 并使用隐藏离屏 WebView2 配合 CDP 按多视口渲染真实 PNG 截图。

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use base64::Engine as _;
use serde::Deserialize;
use serde_json::{json, Value};
use tauri::{AppHandle, Emitter, Manager, WebviewUrl, WebviewWindowBuilder};
use tokio::sync::oneshot;
use uuid::Uuid;

use crate::webview2_cdp::{self, CdpScreenshotOptions};

const REQUEST_TIMEOUT_SECS: u64 = 5;
const MAX_FULL_PAGE_HEIGHT: u32 = 6000;

#[derive(Debug, Clone)]
pub struct DesignBridgeError {
    pub message: String,
    pub code: Option<String>,
}

#[derive(Debug, Clone)]
pub struct DesignViewport {
    pub name: String,
    pub width: u32,
    pub height: u32,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DesignMcpRespondPayload {
    pub request_id: String,
    pub ok: bool,
    pub data: Option<Value>,
    pub code: Option<String>,
    pub error: Option<String>,
}

pub struct DesignMcpBridge {
    pending: Mutex<HashMap<String, oneshot::Sender<Result<Value, DesignBridgeError>>>>,
}

impl DesignMcpBridge {
    pub fn new() -> Self {
        Self {
            pending: Mutex::new(HashMap::new()),
        }
    }

    pub fn respond(&self, payload: DesignMcpRespondPayload) {
        let tx = self
            .pending
            .lock()
            .ok()
            .and_then(|mut g| g.remove(&payload.request_id));
        if let Some(sender) = tx {
            if payload.ok {
                let _ = sender.send(Ok(payload.data.unwrap_or(Value::Null)));
            } else {
                let msg = payload
                    .error
                    .filter(|s| !s.trim().is_empty())
                    .unwrap_or_else(|| "Design 画布操作失败".to_string());
                let code = payload.code.filter(|s| !s.trim().is_empty());
                let _ = sender.send(Err(DesignBridgeError { message: msg, code }));
            }
        }
    }

    pub async fn request_renderer(
        &self,
        app: &AppHandle,
        action: &str,
        payload: Value,
    ) -> Result<Value, DesignBridgeError> {
        let request_id = Uuid::new_v4().to_string();
        let (tx, rx) = oneshot::channel();
        if let Ok(mut guard) = self.pending.lock() {
            guard.insert(request_id.clone(), tx);
        }
        let _ = app.emit_to(
            "main",
            "design-mcp:request",
            json!({
                "requestId": request_id,
                "action": action,
                "payload": payload,
            }),
        );

        match tokio::time::timeout(Duration::from_secs(REQUEST_TIMEOUT_SECS), rx).await {
            Ok(Ok(res)) => res,
            Ok(Err(_)) => Err(DesignBridgeError {
                message: "Design MCP 桥接器已关闭".to_string(),
                code: None,
            }),
            Err(_) => {
                if let Ok(mut guard) = self.pending.lock() {
                    guard.remove(&request_id);
                }
                Err(DesignBridgeError {
                    message: "当前没有打开并激活的 Design 画布，或画布响应超时".to_string(),
                    code: None,
                })
            }
        }
    }

    pub async fn get_state(&self, app: &AppHandle) -> Result<Value, DesignBridgeError> {
        self.request_renderer(app, "get_state", json!({})).await
    }

    pub async fn resolve_comment(
        &self,
        app: &AppHandle,
        comment_id: Option<&str>,
        all: bool,
    ) -> Result<Value, DesignBridgeError> {
        let normalized_id = comment_id.unwrap_or("").trim();
        if !all && normalized_id.is_empty() {
            return Err(DesignBridgeError {
                message: "commentId 与 all=true 至少提供一项".to_string(),
                code: Some("INVALID_ARGUMENT".to_string()),
            });
        }
        self.request_renderer(
            app,
            "resolve_comment",
            json!({ "commentId": normalized_id, "all": all }),
        )
        .await
    }

    /// 使用隐藏离屏 WebView2 按多视口渲染 Design 画布 PNG 截图。
    pub async fn capture(
        &self,
        app: &AppHandle,
        raw_viewports: Option<&Value>,
        full_page: bool,
        save_dir: Option<&str>,
    ) -> Result<Value, DesignBridgeError> {
        let state = self
            .request_renderer(app, "get_state", json!({ "includeHtml": true }))
            .await?;

        let active = state
            .get("active")
            .and_then(Value::as_bool)
            .unwrap_or(false);
        let html = state
            .get("html")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string();
        if !active || html.is_empty() {
            return Err(DesignBridgeError {
                message: "当前没有已加载原型的 Design 画布可供截图".to_string(),
                code: Some("DESIGN_UNAVAILABLE".to_string()),
            });
        }

        let file_name = state
            .get("fileName")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string();
        let bound_path = state
            .get("boundPath")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string();

        let targets = normalize_viewports(raw_viewports);
        let target_dir = resolve_save_dir(save_dir)?;
        std::fs::create_dir_all(&target_dir).map_err(|e| DesignBridgeError {
            message: format!("创建截图保存目录失败：{e}"),
            code: Some("DESIGN_UNAVAILABLE".to_string()),
        })?;

        let mut shots = Vec::new();
        let mut images = Vec::new();

        for vp in targets {
            let rendered = render_html_viewport(app, &html, &vp, full_page)
                .await
                .map_err(|msg| DesignBridgeError {
                    message: msg,
                    code: Some("DESIGN_UNAVAILABLE".to_string()),
                })?;

            if rendered.png_bytes.len() < 100 {
                return Err(DesignBridgeError {
                    message: format!("截图失败：{} 视口没有产出有效图像", vp.name),
                    code: Some("DESIGN_UNAVAILABLE".to_string()),
                });
            }

            let ts = SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .map(|d| d.as_millis())
                .unwrap_or(0);
            let short_id = &Uuid::new_v4().to_string()[..6];
            let safe_name: String = vp
                .name
                .chars()
                .map(|c| if c.is_ascii_alphanumeric() || c == '-' || c == '_' { c } else { '_' })
                .collect();
            let file_path = target_dir.join(format!("design-{safe_name}-{ts}-{short_id}.png"));
            std::fs::write(&file_path, &rendered.png_bytes).map_err(|e| DesignBridgeError {
                message: format!("写入截图文件失败：{e}"),
                code: Some("DESIGN_UNAVAILABLE".to_string()),
            })?;

            let b64 = base64::engine::general_purpose::STANDARD.encode(&rendered.png_bytes);
            images.push(json!({
                "data": b64,
                "mimeType": "image/png",
            }));
            shots.push(json!({
                "name": vp.name,
                "width": rendered.width,
                "height": rendered.height,
                "filePath": file_path.to_string_lossy().to_string(),
                "fullPageApplied": rendered.full_page_applied,
                "fullPageTruncated": rendered.full_page_truncated,
            }));
        }

        Ok(json!({
            "images": images,
            "fileName": file_name,
            "boundPath": bound_path,
            "shots": shots,
        }))
    }

    pub fn close(&self) {
        if let Ok(mut guard) = self.pending.lock() {
            for (_, tx) in guard.drain() {
                let _ = tx.send(Err(DesignBridgeError {
                    message: "Design MCP 桥接器已关闭".to_string(),
                    code: None,
                }));
            }
        }
    }
}

struct RenderedShot {
    png_bytes: Vec<u8>,
    width: u32,
    height: u32,
    full_page_applied: bool,
    full_page_truncated: bool,
}

async fn render_html_viewport(
    app: &AppHandle,
    html: &str,
    vp: &DesignViewport,
    full_page: bool,
) -> Result<RenderedShot, String> {
    let label = format!("design-cap-{}", &Uuid::new_v4().to_string().replace('-', "")[..12]);
    let blank_url = tauri::Url::parse("about:blank").map_err(|e| e.to_string())?;
    let win = WebviewWindowBuilder::new(app, &label, WebviewUrl::External(blank_url))
        .visible(false)
        .skip_taskbar(true)
        .decorations(false)
        .inner_size(vp.width as f64, vp.height as f64)
        .build()
        .map_err(|e| format!("创建离屏截图窗口失败：{e}"))?;

    let wv = app
        .get_webview(&label)
        .ok_or_else(|| "离屏 WebView 未就绪".to_string());

    let result = async {
        let wv = wv?;
        // 写入任意大小的 HTML 原型（不受 data: URL 长度限制）
        let html_json = serde_json::to_string(html).map_err(|e| e.to_string())?;
        let inject_script = format!(
            "(function(){{ document.open(); document.write({html_json}); document.close(); return true; }})()"
        );
        webview2_cdp::eval_js(&wv, &inject_script, 10000).await?;
        // 等待样式与两帧绘制落定
        let _ = webview2_cdp::eval_js(
            &wv,
            "new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))",
            3000,
        )
        .await;

        let mut capture_height = vp.height;
        let mut full_page_truncated = false;
        if full_page {
            if let Ok(size_val) = webview2_cdp::eval_js(
                &wv,
                "Math.max(document.documentElement ? document.documentElement.scrollHeight : 0, document.body ? document.body.scrollHeight : 0)",
                3000,
            )
            .await
            {
                if let Some(h) = size_val.as_f64() {
                    let rounded = h.round().max(vp.height as f64) as u32;
                    if rounded > vp.height {
                        capture_height = rounded.min(MAX_FULL_PAGE_HEIGHT);
                        full_page_truncated = rounded > MAX_FULL_PAGE_HEIGHT;
                    }
                }
            }
        }

        let shot = webview2_cdp::capture_screenshot(
            &wv,
            CdpScreenshotOptions {
                viewport_width: vp.width,
                viewport_height: capture_height,
                max_width: 0,
                full_page: false,
                format: "png".to_string(),
                quality: 100,
            },
        )
        .await?;

        Ok::<RenderedShot, String>(RenderedShot {
            png_bytes: shot.bytes,
            width: vp.width,
            height: capture_height,
            full_page_applied: capture_height > vp.height,
            full_page_truncated,
        })
    }
    .await;

    let _ = win.close();
    result
}

fn normalize_viewports(input: Option<&Value>) -> Vec<DesignViewport> {
    let defaults = || {
        vec![
            DesignViewport {
                name: "desktop".to_string(),
                width: 1280,
                height: 800,
            },
            DesignViewport {
                name: "mobile".to_string(),
                width: 390,
                height: 844,
            },
        ]
    };
    let Some(arr) = input.and_then(Value::as_array) else {
        return defaults();
    };
    if arr.is_empty() {
        return defaults();
    }
    let mut out = Vec::new();
    for item in arr.iter().take(4) {
        let Some(obj) = item.as_object() else {
            continue;
        };
        let width = obj
            .get("width")
            .and_then(Value::as_f64)
            .map(|v| v.round().clamp(320.0, 2560.0) as u32)
            .unwrap_or(1280);
        let height = obj
            .get("height")
            .and_then(Value::as_f64)
            .map(|v| v.round().clamp(400.0, 2400.0) as u32)
            .unwrap_or(800);
        let name = obj
            .get("name")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(|s| s.chars().take(32).collect())
            .unwrap_or_else(|| format!("{width}x{height}"));
        out.push(DesignViewport {
            name,
            width,
            height,
        });
    }
    if out.is_empty() {
        defaults()
    } else {
        out
    }
}

fn resolve_save_dir(save_dir: Option<&str>) -> Result<PathBuf, DesignBridgeError> {
    if let Some(raw) = save_dir.map(str::trim).filter(|s| !s.is_empty()) {
        let p = Path::new(raw);
        if !p.is_absolute() {
            return Err(DesignBridgeError {
                message: "saveDir 必须是绝对路径".to_string(),
                code: Some("INVALID_ARGUMENT".to_string()),
            });
        }
        return Ok(p.to_path_buf());
    }
    if let Ok(public_dir) = std::env::var("PUBLIC") {
        if !public_dir.trim().is_empty() {
            return Ok(PathBuf::from(public_dir).join("lingxi-design-mcp"));
        }
    }
    Ok(std::env::temp_dir().join("lingxi-design-mcp"))
}
