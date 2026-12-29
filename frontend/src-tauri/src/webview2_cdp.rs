//! WebView2 CDP（Chrome DevTools Protocol）封装层。
//!
//! 基于 `ICoreWebView2::CallDevToolsProtocolMethod` 与 `GetDevToolsProtocolEventReceiver`
//! 提供脚本求值、视口/整页截图、键鼠输入派发与控制台/网络事件监听，
//! 服务于内嵌浏览器（`project_page` / `browser_mcp`）。

use std::collections::{HashMap, VecDeque};
use std::io::Cursor;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use base64::Engine as _;
use image::codecs::jpeg::JpegEncoder;
use image::imageops::FilterType;
use image::ImageFormat;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use tokio::sync::oneshot;

pub const MAX_LOG_ENTRIES: usize = 200;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ConsoleLogEntry {
    pub level: String,
    pub message: String,
    pub line: i64,
    pub source_id: String,
    pub timestamp: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NetworkLogEntry {
    pub id: String,
    #[serde(skip_serializing)]
    pub cdp_request_id: String,
    pub method: String,
    pub url: String,
    pub resource_type: String,
    pub status_code: i64,
    pub ok: bool,
    pub duration_ms: u64,
    pub error: String,
    pub timestamp: u64,
    pub content_type: String,
    pub request_headers: Value,
    pub response_headers: Value,
    pub request_body: String,
    pub response_body: String,
    pub body_captured: bool,
    pub body_length: usize,
}

/// 单次工具调用期间的页面弹窗（`alert` / `confirm` / `prompt` / `beforeunload`）处理策略。
///
/// - 置位：由 `browser_mcp::with_agent_tab` 在工具执行前写入（显式 `dialogAction` 或 `Unspecified`）。
/// - 清除：同一入口中的 `Drop` 守卫在调用返回、报错或 Future 被取消时复位为 `Unspecified`。
/// - 清不掉的影响：若宿主进程异常终止则标签态随进程消失；单次调用内因 `Drop` 保证必定复位。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum DialogPolicy {
    #[default]
    Unspecified,
    Dismiss,
    Accept,
}

/// 页面弹窗事件的处理决策。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DialogDecision {
    /// 非 agent 控制期间透传，保留 WebView2 默认原生弹窗。
    PassThrough,
    /// agent 控制期间通过 CDP 即时应答（`true` 接受，`false` 取消）。
    Handle { accept: bool },
}

/// 单条被拦截并处理的页面弹窗记录。
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DialogLogEntry {
    #[serde(rename = "type")]
    pub dialog_type: String,
    pub message: String,
    pub accepted: bool,
}

/// 纯函数：根据标签页当前 agent 控制态与本次调用策略决定弹窗处理方式。
///
/// - `agent_control_depth == 0 && !agent_busy`：不接管，保留 WebView2 默认弹窗；
/// - 控制中且策略为 `Accept`：接受并记录为已接受；
/// - 控制中且策略为 `Unspecified` 或 `Dismiss`：默认取消并记录，避免脚本与 `Runtime.evaluate` 挂起超时。
pub fn decide_dialog_handling(
    agent_control_depth: u32,
    agent_busy: bool,
    policy: DialogPolicy,
) -> DialogDecision {
    if agent_control_depth == 0 && !agent_busy {
        return DialogDecision::PassThrough;
    }
    match policy {
        DialogPolicy::Accept => DialogDecision::Handle { accept: true },
        DialogPolicy::Unspecified | DialogPolicy::Dismiss => {
            DialogDecision::Handle { accept: false }
        }
    }
}

#[derive(Debug, Clone)]
pub struct CdpScreenshotOptions {
    pub viewport_width: u32,
    pub viewport_height: u32,
    pub max_width: u32,
    pub full_page: bool,
    pub format: String,
    pub quality: u8,
}

#[derive(Debug, Clone)]
pub struct CapturedImage {
    pub bytes: Vec<u8>,
    pub width: u32,
    pub height: u32,
    pub format: String,
    pub mime_type: String,
}

fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

fn push_ring<T>(buf: &Mutex<VecDeque<T>>, item: T) {
    if let Ok(mut guard) = buf.lock() {
        if guard.len() >= MAX_LOG_ENTRIES {
            guard.pop_front();
        }
        guard.push_back(item);
    }
}

/// 通过 WebView2 调用任意 CDP 方法并等待 JSON 返回。
#[cfg(windows)]
pub async fn call_cdp(
    webview: &tauri::Webview,
    method: &str,
    params: Value,
    timeout_ms: u64,
) -> Result<Value, String> {
    use webview2_com::CallDevToolsProtocolMethodCompletedHandler;
    use windows::core::HSTRING;

    let method_owned = method.to_string();
    let params_json = serde_json::to_string(&params).unwrap_or_else(|_| "{}".to_string());
    let (tx, rx) = oneshot::channel::<Result<String, String>>();
    let tx_slot = Arc::new(Mutex::new(Some(tx)));
    let tx_for_err = Arc::clone(&tx_slot);

    let dispatch_res = webview.with_webview(move |platform_wv| {
        let send_err = |msg: String| {
            if let Ok(mut guard) = tx_for_err.lock() {
                if let Some(sender) = guard.take() {
                    let _ = sender.send(Err(msg));
                }
            }
        };

        let core = match unsafe { platform_wv.controller().CoreWebView2() } {
            Ok(c) => c,
            Err(e) => {
                send_err(format!("获取 CoreWebView2 失败：{e}"));
                return;
            }
        };

        let method_h = HSTRING::from(method_owned.as_str());
        let params_h = HSTRING::from(params_json.as_str());
        let tx_cb = Arc::clone(&tx_slot);
        let handler = CallDevToolsProtocolMethodCompletedHandler::create(Box::new(
            move |hr, result_str| {
                if let Ok(mut guard) = tx_cb.lock() {
                    if let Some(sender) = guard.take() {
                        match hr {
                            Ok(()) => {
                                let _ = sender.send(Ok(result_str));
                            }
                            Err(e) => {
                                let _ = sender.send(Err(format!("CDP 调用失败：{e}")));
                            }
                        }
                    }
                }
                Ok(())
            },
        ));

        if let Err(e) = unsafe { core.CallDevToolsProtocolMethod(&method_h, &params_h, &handler) } {
            send_err(format!("发起 CDP 调用失败（{method_owned}）：{e}"));
        }
    });

    if let Err(e) = dispatch_res {
        return Err(format!("调度 WebView2 主线程失败：{e}"));
    }

    let raw = match tokio::time::timeout(Duration::from_millis(timeout_ms.max(500)), rx).await {
        Ok(Ok(Ok(s))) => s,
        Ok(Ok(Err(e))) => return Err(e),
        Ok(Err(_)) => return Err(format!("CDP 通道意外关闭（{method}）")),
        Err(_) => return Err(format!("CDP 调用超时（{method}，{timeout_ms}ms）")),
    };

    if raw.trim().is_empty() {
        return Ok(json!({}));
    }
    serde_json::from_str(&raw).map_err(|e| format!("解析 CDP 返回失败（{method}）：{e}"))
}

#[cfg(not(windows))]
pub async fn call_cdp(
    _webview: &tauri::Webview,
    _method: &str,
    _params: Value,
    _timeout_ms: u64,
) -> Result<Value, String> {
    Err("当前平台暂不支持 WebView2 CDP".to_string())
}

/// 隔离世界名称：同一文档下复用同一 worldName 会返回相同 executionContextId，
/// 使 `common.js` 的 `WeakMap` / `WeakRef` 元素引用表在多次调用间持续有效且不暴露给目标页主世界。
const ISOLATED_WORLD_NAME: &str = "lingxi_isolated";

/// 内置浏览器悬浮互动卡回传宿主动作的 CDP 隔离世界绑定名（目标页主世界不可见）。
pub const HUD_BINDING_NAME: &str = "__lx_hud_emit__";

fn isolated_worlds() -> &'static Mutex<HashMap<String, i64>> {
    static CACHE: OnceLock<Mutex<HashMap<String, i64>>> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

fn cached_isolated_world(label: &str) -> Option<i64> {
    isolated_worlds().lock().ok().and_then(|g| g.get(label).copied())
}

fn store_isolated_world(label: &str, ctx_id: i64) {
    if let Ok(mut guard) = isolated_worlds().lock() {
        guard.insert(label.to_string(), ctx_id);
    }
}

/// 清理指定 WebView 缓存的隔离世界 executionContextId（标签页关闭或主文档切换时调用）。
pub fn clear_isolated_world(label: &str) {
    if let Ok(mut guard) = isolated_worlds().lock() {
        guard.remove(label);
    }
}

fn is_stale_context_error(err: &str) -> bool {
    let lower = err.to_ascii_lowercase();
    lower.contains("cannot find context")
        || lower.contains("execution context was destroyed")
        || lower.contains("no execution context")
        || lower.contains("-32000")
}

enum EvalOutcome {
    Value(Value),
    JsException(String),
    CdpError(String),
}

async fn eval_js_with_context(
    webview: &tauri::Webview,
    expression: &str,
    context_id: Option<i64>,
    timeout_ms: u64,
) -> EvalOutcome {
    let mut params = json!({
        "expression": expression,
        "awaitPromise": true,
        "returnByValue": true,
        "userGesture": true,
    });
    if let Some(cid) = context_id {
        params["contextId"] = json!(cid);
    }

    let resp = match call_cdp(webview, "Runtime.evaluate", params, timeout_ms).await {
        Ok(r) => r,
        Err(e) => return EvalOutcome::CdpError(e),
    };

    if let Some(err_obj) = resp.get("error") {
        let msg = err_obj
            .get("message")
            .and_then(Value::as_str)
            .map(str::to_string)
            .unwrap_or_else(|| err_obj.to_string());
        return EvalOutcome::CdpError(msg);
    }

    if let Some(exc) = resp.get("exceptionDetails") {
        let msg = exc
            .pointer("/exception/description")
            .and_then(Value::as_str)
            .or_else(|| exc.get("text").and_then(Value::as_str))
            .unwrap_or("脚本执行异常");
        return EvalOutcome::JsException(msg.to_string());
    }

    EvalOutcome::Value(
        resp.pointer("/result/value")
            .cloned()
            .unwrap_or(Value::Null),
    )
}

async fn ensure_isolated_world(webview: &tauri::Webview, timeout_ms: u64) -> Result<i64, String> {
    let cdp_timeout = timeout_ms.clamp(1000, 5000);
    let tree = call_cdp(webview, "Page.getFrameTree", json!({}), cdp_timeout).await?;
    let frame_id = tree
        .pointer("/frameTree/frame/id")
        .and_then(Value::as_str)
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "未能获取主帧 frameId，无法创建隔离世界".to_string())?;

    // CDP 协议字段名固定拼写为 `grantUniveralAccess`（无 s）。
    let created = call_cdp(
        webview,
        "Page.createIsolatedWorld",
        json!({
            "frameId": frame_id,
            "worldName": ISOLATED_WORLD_NAME,
            "grantUniveralAccess": true,
        }),
        cdp_timeout,
    )
    .await?;

    let ctx_id = created
        .get("executionContextId")
        .and_then(Value::as_i64)
        .ok_or_else(|| "创建隔离世界未返回 executionContextId".to_string())?;
    store_isolated_world(webview.label(), ctx_id);
    Ok(ctx_id)
}

/// 在 WebView2 主世界中执行 JavaScript（支持 Promise）并返回反序列化后的 JSON 值。
pub async fn eval_js(
    webview: &tauri::Webview,
    expression: &str,
    timeout_ms: u64,
) -> Result<Value, String> {
    match eval_js_with_context(webview, expression, None, timeout_ms).await {
        EvalOutcome::Value(v) => Ok(v),
        EvalOutcome::JsException(e) | EvalOutcome::CdpError(e) => Err(e),
    }
}

/// 在 WebView2 独立隔离世界（CDP `Page.createIsolatedWorld`）中执行 JavaScript。
///
/// 隔离世界与目标页共享 DOM，但拥有独立的 `globalThis` 与原型链，避免将 `__lx_isolated_refs__`
/// 等内部状态暴露给目标网页脚本，同时绕过站点 CSP 限制；主文档导航导致上下文失效时自动重建重试一次。
pub async fn eval_js_isolated(
    webview: &tauri::Webview,
    expression: &str,
    timeout_ms: u64,
) -> Result<Value, String> {
    let label = webview.label().to_string();
    if let Some(cached_id) = cached_isolated_world(&label) {
        match eval_js_with_context(webview, expression, Some(cached_id), timeout_ms).await {
            EvalOutcome::Value(v) => return Ok(v),
            EvalOutcome::JsException(e) => return Err(e),
            EvalOutcome::CdpError(e) if is_stale_context_error(&e) => {
                clear_isolated_world(&label);
            }
            EvalOutcome::CdpError(e) => return Err(e),
        }
    }

    let ctx_id = ensure_isolated_world(webview, timeout_ms).await?;
    match eval_js_with_context(webview, expression, Some(ctx_id), timeout_ms).await {
        EvalOutcome::Value(v) => Ok(v),
        EvalOutcome::JsException(e) => Err(e),
        EvalOutcome::CdpError(e) => {
            if is_stale_context_error(&e) {
                clear_isolated_world(&label);
            }
            Err(e)
        }
    }
}

/// 使用 CDP `Page.captureScreenshot` 截图，支持视口覆盖、整页截图、质量与最大宽度缩放。
pub async fn capture_screenshot(
    webview: &tauri::Webview,
    opts: CdpScreenshotOptions,
) -> Result<CapturedImage, String> {
    let fmt = match opts.format.to_lowercase().as_str() {
        "png" => "png",
        "webp" => "webp",
        _ => "jpeg",
    };
    let quality = opts.quality.clamp(1, 100);
    let mut metrics_overridden = false;

    if opts.viewport_width > 0 && opts.viewport_height > 0 {
        let _ = call_cdp(
            webview,
            "Emulation.setDeviceMetricsOverride",
            json!({
                "width": opts.viewport_width,
                "height": opts.viewport_height,
                "deviceScaleFactor": 1,
                "mobile": false,
            }),
            5000,
        )
        .await;
        metrics_overridden = true;
        tokio::time::sleep(Duration::from_millis(80)).await;
    }

    let mut params = json!({
        "format": fmt,
    });
    if fmt != "png" {
        params["quality"] = json!(quality);
    }
    if opts.full_page {
        params["captureBeyondViewport"] = json!(true);
    }

    let shot_res = call_cdp(webview, "Page.captureScreenshot", params, 15000).await;

    if metrics_overridden {
        let _ = call_cdp(webview, "Emulation.clearDeviceMetricsOverride", json!({}), 3000).await;
    }

    let resp = shot_res?;
    let b64 = resp
        .get("data")
        .and_then(Value::as_str)
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "CDP 截图未返回图像数据".to_string())?;
    let mut bytes = base64::engine::general_purpose::STANDARD
        .decode(b64)
        .map_err(|e| format!("解码截图 base64 失败：{e}"))?;

    let mut actual_format = fmt.to_string();
    let mut width = opts.viewport_width;
    let mut height = opts.viewport_height;

    if let Ok(img) = image::load_from_memory(&bytes) {
        let (orig_w, orig_h) = (img.width(), img.height());
        width = orig_w;
        height = orig_h;
        if opts.max_width > 0 && orig_w > opts.max_width {
            let new_w = opts.max_width;
            let new_h = ((orig_h as f64) * (new_w as f64 / orig_w as f64))
                .round()
                .max(1.0) as u32;
            let resized = img.resize_exact(new_w, new_h, FilterType::Lanczos3);
            let mut out = Cursor::new(Vec::new());
            if actual_format == "jpeg" {
                let mut enc = JpegEncoder::new_with_quality(&mut out, quality);
                if enc.encode_image(&resized.to_rgb8()).is_ok() {
                    bytes = out.into_inner();
                    width = new_w;
                    height = new_h;
                }
            } else if resized.write_to(&mut out, ImageFormat::Png).is_ok() {
                bytes = out.into_inner();
                actual_format = "png".to_string();
                width = new_w;
                height = new_h;
            }
        }
    }

    let mime_type = match actual_format.as_str() {
        "png" => "image/png",
        "webp" => "image/webp",
        _ => "image/jpeg",
    }
    .to_string();

    Ok(CapturedImage {
        bytes,
        width,
        height,
        format: actual_format,
        mime_type,
    })
}

/// 通过 CDP 获取网络请求响应体。
pub async fn get_network_response_body(
    webview: &tauri::Webview,
    cdp_request_id: &str,
) -> Result<(String, bool), String> {
    let resp = call_cdp(
        webview,
        "Network.getResponseBody",
        json!({ "requestId": cdp_request_id }),
        5000,
    )
    .await?;
    let body = resp
        .get("body")
        .and_then(Value::as_str)
        .unwrap_or("")
        .to_string();
    let is_b64 = resp
        .get("base64Encoded")
        .and_then(Value::as_bool)
        .unwrap_or(false);
    Ok((body, is_b64))
}

/// 绑定 WebView2 的 CDP 控制台与网络事件监听器。
#[cfg(windows)]
pub fn attach_event_listeners(
    webview: &tauri::Webview,
    console_logs: Arc<Mutex<VecDeque<ConsoleLogEntry>>>,
    network_logs: Arc<Mutex<VecDeque<NetworkLogEntry>>>,
    req_seq: Arc<AtomicU64>,
) {
    use webview2_com::{
        take_pwstr, CallDevToolsProtocolMethodCompletedHandler,
        DevToolsProtocolEventReceivedEventHandler,
    };
    use windows::core::{HSTRING, PWSTR};

    let label_for_clear = webview.label().to_string();
    let _ = webview.with_webview(move |platform_wv| {
        let Ok(core) = (unsafe { platform_wv.controller().CoreWebView2() }) else {
            return;
        };

        let enable_domain = |method: &str| {
            let m = HSTRING::from(method);
            let p = HSTRING::from("{}");
            let h = CallDevToolsProtocolMethodCompletedHandler::create(Box::new(|_, _| Ok(())));
            let _ = unsafe { core.CallDevToolsProtocolMethod(&m, &p, &h) };
        };

        // 1. Runtime.consoleAPICalled
        {
            let logs = Arc::clone(&console_logs);
            let ev_name = HSTRING::from("Runtime.consoleAPICalled");
            if let Ok(receiver) = unsafe { core.GetDevToolsProtocolEventReceiver(&ev_name) } {
                let mut token = 0i64;
                let handler = DevToolsProtocolEventReceivedEventHandler::create(Box::new(
                    move |_wv, args| {
                        let Some(args) = args else { return Ok(()) };
                        let mut raw = PWSTR::null();
                        if unsafe { args.ParameterObjectAsJson(&mut raw) }.is_ok() {
                            let text = take_pwstr(raw);
                            if let Ok(val) = serde_json::from_str::<Value>(&text) {
                                let raw_type = val
                                    .get("type")
                                    .and_then(Value::as_str)
                                    .unwrap_or("info");
                                let level = normalize_console_level(raw_type);
                                let msg = val
                                    .get("args")
                                    .and_then(Value::as_array)
                                    .map(|arr| {
                                        arr.iter()
                                            .map(|a| {
                                                a.get("value")
                                                    .map(|v| match v {
                                                        Value::String(s) => s.clone(),
                                                        other => other.to_string(),
                                                    })
                                                    .or_else(|| {
                                                        a.get("description")
                                                            .and_then(Value::as_str)
                                                            .map(str::to_string)
                                                    })
                                                    .unwrap_or_default()
                                            })
                                            .filter(|s| !s.is_empty())
                                            .collect::<Vec<_>>()
                                            .join(" ")
                                    })
                                    .unwrap_or_default();
                                let line = val
                                    .pointer("/stackTrace/callFrames/0/lineNumber")
                                    .and_then(Value::as_i64)
                                    .unwrap_or(0);
                                let source_id = val
                                    .pointer("/stackTrace/callFrames/0/url")
                                    .and_then(Value::as_str)
                                    .unwrap_or("")
                                    .chars()
                                    .take(300)
                                    .collect();
                                push_ring(
                                    &logs,
                                    ConsoleLogEntry {
                                        level,
                                        message: msg.chars().take(1000).collect(),
                                        line,
                                        source_id,
                                        timestamp: now_ms(),
                                    },
                                );
                            }
                        }
                        Ok(())
                    },
                ));
                let _ = unsafe { receiver.add_DevToolsProtocolEventReceived(&handler, &mut token) };
            }
        }

        // 2. Log.entryAdded
        {
            let logs = Arc::clone(&console_logs);
            let ev_name = HSTRING::from("Log.entryAdded");
            if let Ok(receiver) = unsafe { core.GetDevToolsProtocolEventReceiver(&ev_name) } {
                let mut token = 0i64;
                let handler = DevToolsProtocolEventReceivedEventHandler::create(Box::new(
                    move |_wv, args| {
                        let Some(args) = args else { return Ok(()) };
                        let mut raw = PWSTR::null();
                        if unsafe { args.ParameterObjectAsJson(&mut raw) }.is_ok() {
                            let text = take_pwstr(raw);
                            if let Ok(val) = serde_json::from_str::<Value>(&text) {
                                if let Some(entry) = val.get("entry") {
                                    let level = normalize_console_level(
                                        entry.get("level").and_then(Value::as_str).unwrap_or("info"),
                                    );
                                    let message = entry
                                        .get("text")
                                        .and_then(Value::as_str)
                                        .unwrap_or("")
                                        .chars()
                                        .take(1000)
                                        .collect();
                                    let line = entry
                                        .get("lineNumber")
                                        .and_then(Value::as_i64)
                                        .unwrap_or(0);
                                    let source_id = entry
                                        .get("url")
                                        .and_then(Value::as_str)
                                        .unwrap_or("")
                                        .chars()
                                        .take(300)
                                        .collect();
                                    push_ring(
                                        &logs,
                                        ConsoleLogEntry {
                                            level,
                                            message,
                                            line,
                                            source_id,
                                            timestamp: now_ms(),
                                        },
                                    );
                                }
                            }
                        }
                        Ok(())
                    },
                ));
                let _ = unsafe { receiver.add_DevToolsProtocolEventReceived(&handler, &mut token) };
            }
        }

        // 3. Network.requestWillBeSent
        {
            let logs = Arc::clone(&network_logs);
            let seq = Arc::clone(&req_seq);
            let ev_name = HSTRING::from("Network.requestWillBeSent");
            if let Ok(receiver) = unsafe { core.GetDevToolsProtocolEventReceiver(&ev_name) } {
                let mut token = 0i64;
                let handler = DevToolsProtocolEventReceivedEventHandler::create(Box::new(
                    move |_wv, args| {
                        let Some(args) = args else { return Ok(()) };
                        let mut raw = PWSTR::null();
                        if unsafe { args.ParameterObjectAsJson(&mut raw) }.is_ok() {
                            let text = take_pwstr(raw);
                            if let Ok(val) = serde_json::from_str::<Value>(&text) {
                                let cdp_id = val
                                    .get("requestId")
                                    .and_then(Value::as_str)
                                    .unwrap_or("")
                                    .to_string();
                                if cdp_id.is_empty() {
                                    return Ok(());
                                }
                                let req = val.get("request").cloned().unwrap_or(Value::Null);
                                let url = req
                                    .get("url")
                                    .and_then(Value::as_str)
                                    .unwrap_or("")
                                    .to_string();
                                if !url.starts_with("http://") && !url.starts_with("https://") {
                                    return Ok(());
                                }
                                let id_num = seq.fetch_add(1, Ordering::Relaxed) + 1;
                                let entry = NetworkLogEntry {
                                    id: format!("req-{id_num}"),
                                    cdp_request_id: cdp_id,
                                    method: req
                                        .get("method")
                                        .and_then(Value::as_str)
                                        .unwrap_or("GET")
                                        .to_string(),
                                    url,
                                    resource_type: val
                                        .get("type")
                                        .and_then(Value::as_str)
                                        .unwrap_or("other")
                                        .to_lowercase(),
                                    status_code: 0,
                                    ok: true,
                                    duration_ms: 0,
                                    error: String::new(),
                                    timestamp: now_ms(),
                                    content_type: String::new(),
                                    request_headers: req
                                        .get("headers")
                                        .cloned()
                                        .unwrap_or_else(|| json!({})),
                                    response_headers: json!({}),
                                    request_body: req
                                        .get("postData")
                                        .and_then(Value::as_str)
                                        .unwrap_or("")
                                        .chars()
                                        .take(8000)
                                        .collect(),
                                    response_body: String::new(),
                                    body_captured: false,
                                    body_length: 0,
                                };
                                push_ring(&logs, entry);
                            }
                        }
                        Ok(())
                    },
                ));
                let _ = unsafe { receiver.add_DevToolsProtocolEventReceived(&handler, &mut token) };
            }
        }

        // 4. Network.responseReceived
        {
            let logs = Arc::clone(&network_logs);
            let ev_name = HSTRING::from("Network.responseReceived");
            if let Ok(receiver) = unsafe { core.GetDevToolsProtocolEventReceiver(&ev_name) } {
                let mut token = 0i64;
                let handler = DevToolsProtocolEventReceivedEventHandler::create(Box::new(
                    move |_wv, args| {
                        let Some(args) = args else { return Ok(()) };
                        let mut raw = PWSTR::null();
                        if unsafe { args.ParameterObjectAsJson(&mut raw) }.is_ok() {
                            let text = take_pwstr(raw);
                            if let Ok(val) = serde_json::from_str::<Value>(&text) {
                                let cdp_id =
                                    val.get("requestId").and_then(Value::as_str).unwrap_or("");
                                if let Some(resp) = val.get("response") {
                                    let status =
                                        resp.get("status").and_then(Value::as_i64).unwrap_or(0);
                                    let mime = resp
                                        .get("mimeType")
                                        .and_then(Value::as_str)
                                        .unwrap_or("")
                                        .to_string();
                                    let headers = resp
                                        .get("headers")
                                        .cloned()
                                        .unwrap_or_else(|| json!({}));
                                    if let Ok(mut guard) = logs.lock() {
                                        if let Some(item) = guard
                                            .iter_mut()
                                            .rev()
                                            .find(|e| e.cdp_request_id == cdp_id)
                                        {
                                            item.status_code = status;
                                            item.ok = status > 0 && status < 400;
                                            item.content_type = mime;
                                            item.response_headers = headers;
                                            item.duration_ms = now_ms().saturating_sub(item.timestamp);
                                        }
                                    }
                                }
                            }
                        }
                        Ok(())
                    },
                ));
                let _ = unsafe { receiver.add_DevToolsProtocolEventReceived(&handler, &mut token) };
            }
        }

        // 5. Network.loadingFailed
        {
            let logs = Arc::clone(&network_logs);
            let ev_name = HSTRING::from("Network.loadingFailed");
            if let Ok(receiver) = unsafe { core.GetDevToolsProtocolEventReceiver(&ev_name) } {
                let mut token = 0i64;
                let handler = DevToolsProtocolEventReceivedEventHandler::create(Box::new(
                    move |_wv, args| {
                        let Some(args) = args else { return Ok(()) };
                        let mut raw = PWSTR::null();
                        if unsafe { args.ParameterObjectAsJson(&mut raw) }.is_ok() {
                            let text = take_pwstr(raw);
                            if let Ok(val) = serde_json::from_str::<Value>(&text) {
                                let cdp_id =
                                    val.get("requestId").and_then(Value::as_str).unwrap_or("");
                                let err_text = val
                                    .get("errorText")
                                    .and_then(Value::as_str)
                                    .unwrap_or("net::ERR_FAILED")
                                    .to_string();
                                if let Ok(mut guard) = logs.lock() {
                                    if let Some(item) = guard
                                        .iter_mut()
                                        .rev()
                                        .find(|e| e.cdp_request_id == cdp_id)
                                    {
                                        item.ok = false;
                                        item.error = err_text;
                                        item.duration_ms = now_ms().saturating_sub(item.timestamp);
                                    }
                                }
                            }
                        }
                        Ok(())
                    },
                ));
                let _ = unsafe { receiver.add_DevToolsProtocolEventReceived(&handler, &mut token) };
            }
        }

        // 6. Runtime.executionContextsCleared：主文档导航或刷新时立刻失效隔离世界缓存
        {
            let ev_name = HSTRING::from("Runtime.executionContextsCleared");
            if let Ok(receiver) = unsafe { core.GetDevToolsProtocolEventReceiver(&ev_name) } {
                let mut token = 0i64;
                let handler = DevToolsProtocolEventReceivedEventHandler::create(Box::new(
                    move |_wv, _args| {
                        clear_isolated_world(&label_for_clear);
                        Ok(())
                    },
                ));
                let _ = unsafe { receiver.add_DevToolsProtocolEventReceived(&handler, &mut token) };
            }
        }

        enable_domain("Runtime.enable");
        enable_domain("Log.enable");
        enable_domain("Network.enable");
    });
}

#[cfg(not(windows))]
pub fn attach_event_listeners(
    _webview: &tauri::Webview,
    _console_logs: Arc<Mutex<VecDeque<ConsoleLogEntry>>>,
    _network_logs: Arc<Mutex<VecDeque<NetworkLogEntry>>>,
    _req_seq: Arc<AtomicU64>,
) {
}

/// 通过 CDP `Page.javascriptDialogOpening` 拦截并按策略即时应答页面弹窗。
///
/// 保持 WebView2 默认弹窗开启（不调用 `SetAreDefaultScriptDialogsEnabled(false)`）：
/// 无 agent 控制时回调直接返回以保留原生弹窗；agent 控制期间通过 `Page.handleJavaScriptDialog`
/// 即时应答并写入记录，避免 `Runtime.evaluate` 或点击被模态框阻塞超时，且对已打开页面即时生效。
#[cfg(windows)]
pub fn attach_dialog_handler<F>(
    webview: &tauri::Webview,
    dialog_policy: Arc<Mutex<DialogPolicy>>,
    dialog_logs: Arc<Mutex<VecDeque<DialogLogEntry>>>,
    read_agent_state: F,
) where
    F: Fn() -> (u32, bool) + Send + Sync + 'static,
{
    use webview2_com::{
        take_pwstr, CallDevToolsProtocolMethodCompletedHandler,
        DevToolsProtocolEventReceivedEventHandler,
    };
    use windows::core::{HSTRING, PWSTR};

    let read_state = Arc::new(read_agent_state);
    let _ = webview.with_webview(move |platform_wv| {
        let Ok(core) = (unsafe { platform_wv.controller().CoreWebView2() }) else {
            return;
        };

        let ev_name = HSTRING::from("Page.javascriptDialogOpening");
        if let Ok(receiver) = unsafe { core.GetDevToolsProtocolEventReceiver(&ev_name) } {
            let policy_slot = Arc::clone(&dialog_policy);
            let logs = Arc::clone(&dialog_logs);
            let state_reader = Arc::clone(&read_state);
            let mut token = 0i64;
            let handler = DevToolsProtocolEventReceivedEventHandler::create(Box::new(
                move |sender, args| {
                    let (depth, busy) = state_reader();
                    let policy = policy_slot
                        .lock()
                        .map(|g| *g)
                        .unwrap_or(DialogPolicy::Unspecified);
                    let DialogDecision::Handle { accept } =
                        decide_dialog_handling(depth, busy, policy)
                    else {
                        return Ok(());
                    };

                    let (dialog_type, message) = args
                        .and_then(|a| {
                            let mut raw = PWSTR::null();
                            if unsafe { a.ParameterObjectAsJson(&mut raw) }.is_ok() {
                                let text = take_pwstr(raw);
                                serde_json::from_str::<Value>(&text).ok()
                            } else {
                                None
                            }
                        })
                        .map(|val| {
                            let dtype = val
                                .get("type")
                                .and_then(Value::as_str)
                                .unwrap_or("alert")
                                .to_string();
                            let msg: String = val
                                .get("message")
                                .and_then(Value::as_str)
                                .unwrap_or("")
                                .chars()
                                .take(1000)
                                .collect();
                            (dtype, msg)
                        })
                        .unwrap_or_else(|| ("alert".to_string(), String::new()));

                    push_ring(
                        &logs,
                        DialogLogEntry {
                            dialog_type,
                            message,
                            accepted: accept,
                        },
                    );

                    if let Some(core_wv) = sender {
                        let method = HSTRING::from("Page.handleJavaScriptDialog");
                        let params_json = json!({ "accept": accept }).to_string();
                        let params = HSTRING::from(params_json.as_str());
                        let done = CallDevToolsProtocolMethodCompletedHandler::create(Box::new(
                            |_, _| Ok(()),
                        ));
                        let _ = unsafe {
                            core_wv.CallDevToolsProtocolMethod(&method, &params, &done)
                        };
                    }
                    Ok(())
                },
            ));
            let _ = unsafe { receiver.add_DevToolsProtocolEventReceived(&handler, &mut token) };
        }

        let enable_method = HSTRING::from("Page.enable");
        let enable_params = HSTRING::from("{}");
        let enable_done =
            CallDevToolsProtocolMethodCompletedHandler::create(Box::new(|_, _| Ok(())));
        let _ = unsafe {
            core.CallDevToolsProtocolMethod(&enable_method, &enable_params, &enable_done)
        };
    });
}

#[cfg(not(windows))]
pub fn attach_dialog_handler<F>(
    _webview: &tauri::Webview,
    _dialog_policy: Arc<Mutex<DialogPolicy>>,
    _dialog_logs: Arc<Mutex<VecDeque<DialogLogEntry>>>,
    _read_agent_state: F,
) where
    F: Fn() -> (u32, bool) + Send + Sync + 'static,
{
}

/// 监听 WebView2 顶层文档的 `SourceChanged` 事件，同步 SPA 的 `history.pushState` / `replaceState`
/// 与 hash 路由变更（`on_page_load` 仅在整页导航时触发，不会感知单页路由变化）。
#[cfg(windows)]
pub fn attach_source_changed_listener<F>(webview: &tauri::Webview, on_url_changed: F)
where
    F: Fn(String) + Send + Sync + 'static,
{
    use webview2_com::{take_pwstr, SourceChangedEventHandler};
    use windows::core::PWSTR;

    let cb = Arc::new(on_url_changed);
    let _ = webview.with_webview(move |platform_wv| {
        let Ok(core) = (unsafe { platform_wv.controller().CoreWebView2() }) else {
            return;
        };
        let cb_inner = Arc::clone(&cb);
        let mut token = 0i64;
        let handler = SourceChangedEventHandler::create(Box::new(move |sender, _args| {
            let Some(core_wv) = sender else {
                return Ok(());
            };
            let mut raw = PWSTR::null();
            if unsafe { core_wv.Source(&mut raw) }.is_ok() {
                let url = take_pwstr(raw);
                if url.starts_with("http://") || url.starts_with("https://") {
                    cb_inner(url);
                }
            }
            Ok(())
        }));
        let _ = unsafe { core.add_SourceChanged(&handler, &mut token) };
    });
}

#[cfg(not(windows))]
pub fn attach_source_changed_listener<F>(_webview: &tauri::Webview, _on_url_changed: F)
where
    F: Fn(String) + Send + Sync + 'static,
{
}

/// 通过 CDP `Runtime.addBinding` 仅向隔离世界注入回调并监听 `Runtime.bindingCalled`，
/// 将内置浏览器悬浮互动卡的用户点击（完成 / 提交选择 / 批准 / 拒绝）安全回传给宿主，目标页主世界不可见。
#[cfg(windows)]
pub fn attach_hud_binding_handler<F>(webview: &tauri::Webview, on_payload: F)
where
    F: Fn(String) + Send + Sync + 'static,
{
    use webview2_com::{
        take_pwstr, CallDevToolsProtocolMethodCompletedHandler,
        DevToolsProtocolEventReceivedEventHandler,
    };
    use windows::core::{HSTRING, PWSTR};

    let cb = Arc::new(on_payload);
    let _ = webview.with_webview(move |platform_wv| {
        let Ok(core) = (unsafe { platform_wv.controller().CoreWebView2() }) else {
            return;
        };

        let ev_name = HSTRING::from("Runtime.bindingCalled");
        if let Ok(receiver) = unsafe { core.GetDevToolsProtocolEventReceiver(&ev_name) } {
            let cb_inner = Arc::clone(&cb);
            let mut token = 0i64;
            let handler = DevToolsProtocolEventReceivedEventHandler::create(Box::new(
                move |_wv, args| {
                    let Some(args) = args else { return Ok(()) };
                    let mut raw = PWSTR::null();
                    if unsafe { args.ParameterObjectAsJson(&mut raw) }.is_ok() {
                        let text = take_pwstr(raw);
                        if let Ok(val) = serde_json::from_str::<Value>(&text) {
                            if val.get("name").and_then(Value::as_str) == Some(HUD_BINDING_NAME) {
                                if let Some(payload) = val.get("payload").and_then(Value::as_str) {
                                    cb_inner(payload.to_string());
                                }
                            }
                        }
                    }
                    Ok(())
                },
            ));
            let _ = unsafe { receiver.add_DevToolsProtocolEventReceived(&handler, &mut token) };
        }

        let method = HSTRING::from("Runtime.addBinding");
        let params_json = json!({
            "name": HUD_BINDING_NAME,
            "executionContextName": ISOLATED_WORLD_NAME,
        })
        .to_string();
        let params = HSTRING::from(params_json.as_str());
        let done = CallDevToolsProtocolMethodCompletedHandler::create(Box::new(|hr, _| {
            if let Err(err) = hr {
                eprintln!("[webview2-cdp] Runtime.addBinding({HUD_BINDING_NAME}) 回调失败：{err}");
            }
            Ok(())
        }));
        if let Err(err) = unsafe { core.CallDevToolsProtocolMethod(&method, &params, &done) } {
            eprintln!("[webview2-cdp] 发起 Runtime.addBinding({HUD_BINDING_NAME}) 失败：{err}");
        }
    });
}

#[cfg(not(windows))]
pub fn attach_hud_binding_handler<F>(_webview: &tauri::Webview, _on_payload: F)
where
    F: Fn(String) + Send + Sync + 'static,
{
}

/// 注册 WebView2 右键请求处理器：默认菜单一律判掉，再把这次请求交给回调。
///
/// <p>沙箱 iframe 内部的事件冒不出宿主 document，前端监听管不到那种地方；
/// 要在宿主这一层统一判掉默认菜单，才盖得住所有嵌入的 iframe。</p>
#[cfg(windows)]
fn bind_context_menu_suppressor<F>(webview: &tauri::Webview, on_request: F)
where
    F: Fn(&webview2_com::Microsoft::Web::WebView2::Win32::ICoreWebView2ContextMenuRequestedEventArgs)
        + Send
        + Sync
        + 'static,
{
    use webview2_com::Microsoft::Web::WebView2::Win32::ICoreWebView2_11;
    use webview2_com::ContextMenuRequestedEventHandler;
    use windows::core::Interface;

    let cb = Arc::new(on_request);
    let _ = webview.with_webview(move |platform_wv| {
        let Ok(core) = (unsafe { platform_wv.controller().CoreWebView2() }) else {
            return;
        };
        let Ok(core11) = core.cast::<ICoreWebView2_11>() else {
            return;
        };
        let cb_inner = Arc::clone(&cb);
        let mut token = 0i64;
        let handler = ContextMenuRequestedEventHandler::create(Box::new(move |_wv, args| {
            if let Some(args) = args {
                let _ = unsafe { args.SetHandled(true) };
                cb_inner(&args);
            }
            Ok(())
        }));
        let _ = unsafe { core11.add_ContextMenuRequested(&handler, &mut token) };
    });
}

/// 拦截子 WebView2 默认右键菜单，改为回调宿主弹出自定义原生菜单（含选中文本）。
#[cfg(windows)]
pub fn attach_context_menu_handler<F>(webview: &tauri::Webview, on_request: F)
where
    F: Fn(String) + Send + Sync + 'static,
{
    use webview2_com::take_pwstr;
    use windows::core::PWSTR;

    bind_context_menu_suppressor(webview, move |args| {
        let selection = unsafe { args.ContextMenuTarget() }
            .ok()
            .and_then(|target| {
                let mut raw = PWSTR::null();
                if unsafe { target.SelectionText(&mut raw) }.is_ok() {
                    Some(take_pwstr(raw))
                } else {
                    None
                }
            })
            .unwrap_or_default();
        on_request(selection);
    });
}

/// 只判掉默认右键菜单，不回传任何内容。
///
/// <p>主窗口用它：右键菜单由前端 `ContextMenu.vue` 自己弹，宿主这层只负责让原生菜单
/// 在任何嵌入的 iframe（如聊天里的 HTML 预览）里都不露头。</p>
#[cfg(windows)]
pub fn suppress_context_menu(webview: &tauri::Webview) {
    bind_context_menu_suppressor(webview, |_| {});
}

#[cfg(not(windows))]
pub fn attach_context_menu_handler<F>(_webview: &tauri::Webview, _on_request: F)
where
    F: Fn(String) + Send + Sync + 'static,
{
}

#[cfg(not(windows))]
pub fn suppress_context_menu(_webview: &tauri::Webview) {}

pub fn normalize_console_level(raw: &str) -> String {
    match raw.trim().to_lowercase().as_str() {
        "error" | "assert" => "error".to_string(),
        "warning" | "warn" => "warning".to_string(),
        "debug" | "verbose" | "trace" => "verbose".to_string(),
        _ => "info".to_string(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stale_context_error_detection() {
        assert!(is_stale_context_error("Cannot find context with specified id"));
        assert!(is_stale_context_error("Execution context was destroyed."));
        assert!(is_stale_context_error("CDP 调用失败：-32000"));
        assert!(!is_stale_context_error("TypeError: Cannot read properties of null"));
    }

    #[test]
    fn isolated_world_cache_lifecycle() {
        let label = "test-isolated-world-tab-lifecycle";
        clear_isolated_world(label);
        assert_eq!(cached_isolated_world(label), None);
        store_isolated_world(label, 42);
        assert_eq!(cached_isolated_world(label), Some(42));
        clear_isolated_world(label);
        assert_eq!(cached_isolated_world(label), None);
    }

    #[test]
    fn dialog_decision_passthrough_when_not_agent_controlled() {
        assert_eq!(
            decide_dialog_handling(0, false, DialogPolicy::Unspecified),
            DialogDecision::PassThrough
        );
        assert_eq!(
            decide_dialog_handling(0, false, DialogPolicy::Dismiss),
            DialogDecision::PassThrough
        );
        assert_eq!(
            decide_dialog_handling(0, false, DialogPolicy::Accept),
            DialogDecision::PassThrough
        );
    }

    #[test]
    fn dialog_decision_accepts_when_agent_controlled_and_accept_policy() {
        assert_eq!(
            decide_dialog_handling(1, true, DialogPolicy::Accept),
            DialogDecision::Handle { accept: true }
        );
        assert_eq!(
            decide_dialog_handling(1, false, DialogPolicy::Accept),
            DialogDecision::Handle { accept: true }
        );
        assert_eq!(
            decide_dialog_handling(0, true, DialogPolicy::Accept),
            DialogDecision::Handle { accept: true }
        );
    }

    #[test]
    fn dialog_decision_dismisses_by_default_or_dismiss_policy_when_agent_controlled() {
        assert_eq!(
            decide_dialog_handling(1, true, DialogPolicy::Unspecified),
            DialogDecision::Handle { accept: false }
        );
        assert_eq!(
            decide_dialog_handling(1, true, DialogPolicy::Dismiss),
            DialogDecision::Handle { accept: false }
        );
        assert_eq!(
            decide_dialog_handling(0, true, DialogPolicy::Unspecified),
            DialogDecision::Handle { accept: false }
        );
    }
}
