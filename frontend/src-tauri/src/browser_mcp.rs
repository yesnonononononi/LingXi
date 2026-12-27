//! 内置浏览器与 Design 画布 MCP 服务。
//!
//! 复用 `mcp_server::LoopbackMcpServer` 暴露 13 个浏览器自动化工具 + 3 个 Design 画布工具，
//! 页面 DOM 脚本直接内嵌 `src-tauri/page-scripts/*.js` 保持单真源，所有页面交互与截图均走 WebView2 CDP。

use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, RwLock};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use base64::Engine as _;
use serde_json::{json, Map, Value};
use tauri::AppHandle;
use uuid::Uuid;

use crate::design_mcp::DesignMcpBridge;
use crate::mcp_server::{LoopbackMcpServer, LoopbackMcpStatus, McpToolDefinition};
use crate::project_page::{
    normalize_target_url, AgentCursorMove, ProjectPageManager, TabMeta,
};
use crate::webview2_cdp::{
    self, CdpScreenshotOptions, ConsoleLogEntry, DialogLogEntry, DialogPolicy, NetworkLogEntry,
};

// 内置页面 DOM 脚本（位于 src-tauri/page-scripts/）
const SCRIPT_COMMON: &str = include_str!("../page-scripts/common.js");
const SCRIPT_SNAPSHOT_LIB: &str = include_str!("../page-scripts/snapshot-lib.js");
const SCRIPT_QUERY: &str = include_str!("../page-scripts/query.js");
const SCRIPT_EVAL_SDK: &str = include_str!("../page-scripts/eval-sdk.js");
const SCRIPT_CLICK: &str = include_str!("../page-scripts/click.js");
const SCRIPT_FILL_PREPARE: &str = include_str!("../page-scripts/fill-prepare.js");
const SCRIPT_FILL_READ: &str = include_str!("../page-scripts/fill-read.js");
const SCRIPT_FILL_TYPE: &str = include_str!("../page-scripts/fill-type.js");
const SCRIPT_FOCUS: &str = include_str!("../page-scripts/focus.js");
const SCRIPT_SCROLL: &str = include_str!("../page-scripts/scroll.js");
const SCRIPT_SUBMIT: &str = include_str!("../page-scripts/submit.js");
const SCRIPT_WAIT_OBSERVE: &str = include_str!("../page-scripts/wait-observe.js");
const SCRIPT_ACTIVE_ELEMENT: &str = include_str!("../page-scripts/active-element.js");

const DEFAULT_INTERACTIVE_SELECTOR: &str = "a, button, input:not([type=\"hidden\"]), textarea, select, summary, [contenteditable=\"true\"], [contenteditable=\"\"], [role=\"button\"], [role=\"link\"], [role=\"tab\"], [role=\"menuitem\"], [role=\"option\"], [role=\"checkbox\"], [role=\"radio\"], [role=\"switch\"], [role=\"combobox\"], [role=\"textbox\"], [role=\"searchbox\"], [tabindex]:not([tabindex=\"-1\"])";
const DEFAULT_CLICK_SELECTOR: &str = "button, a, summary, input[type=\"button\"], input[type=\"submit\"], input[type=\"reset\"], input[type=\"checkbox\"], input[type=\"radio\"], [role=\"button\"], [role=\"link\"], [role=\"tab\"], [role=\"menuitem\"], [role=\"option\"], [role=\"checkbox\"], [role=\"radio\"], [role=\"switch\"], [tabindex]:not([tabindex=\"-1\"])";

pub struct BrowserMcpManager {
    server: LoopbackMcpServer,
}

#[derive(Clone)]
struct BrowserMcpContext {
    app: AppHandle,
    project_page: Arc<ProjectPageManager>,
    design_mcp: Arc<DesignMcpBridge>,
}

impl BrowserMcpManager {
    pub fn new(
        app: AppHandle,
        project_page: Arc<ProjectPageManager>,
        design_mcp: Arc<DesignMcpBridge>,
    ) -> Self {
        let tools = Arc::new(RwLock::new(build_tool_definitions()));
        let ctx = BrowserMcpContext {
            app,
            project_page,
            design_mcp,
        };
        let invoke = Arc::new(move |name: String, args: Value| {
            let ctx_clone = ctx.clone();
            Box::pin(async move { dispatch_tool(&ctx_clone, &name, args).await })
                as crate::mcp_server::ToolInvokeFuture
        });
        let server = LoopbackMcpServer::new("lingxi-browser-mcp", tools, invoke);
        Self { server }
    }

    pub fn get_status(&self) -> LoopbackMcpStatus {
        self.server.get_status()
    }

    pub async fn start(&self) -> Result<LoopbackMcpStatus, String> {
        self.server.start().await
    }

    pub fn stop(&self) -> LoopbackMcpStatus {
        self.server.stop();
        self.server.get_status()
    }
}

fn tool_err(code: &str, msg: impl AsRef<str>) -> String {
    format!("[{code}] {}", msg.as_ref())
}

/// 密码框填值闸门：开启「敏感操作前确认」后，任何自动向密码框输入都拒绝，只留给用户手动输入。
///
/// <p>判据单点：定位路径从 `fill-prepare` 回读 `isPassword`，无定位路径从当前焦点元素摘要取同一事实，
/// 两条路径都汇到这里，不再各自写一份判定。</p>
fn password_fill_blocked(confirm_sensitive_actions: bool, is_password: bool) -> bool {
    confirm_sensitive_actions && is_password
}

fn password_fill_error() -> String {
    tool_err(
        "CONFIRMATION_REQUIRED",
        "安全策略已开启「敏感操作前确认」：禁止自动填写密码框，请调用 browser_wait_user 提示用户在页面中手动输入密码。",
    )
}

fn arg_str(args: &Value, key: &str) -> String {
    args.get(key)
        .and_then(|v| match v {
            Value::String(s) => Some(s.trim().to_string()),
            Value::Number(n) => Some(n.to_string()),
            _ => None,
        })
        .unwrap_or_default()
}

fn arg_bool(args: &Value, key: &str, default: bool) -> bool {
    args.get(key).and_then(Value::as_bool).unwrap_or(default)
}

fn arg_i64(args: &Value, key: &str, default: i64, min: i64, max: i64) -> i64 {
    args.get(key)
        .and_then(|v| v.as_i64().or_else(|| v.as_f64().map(|f| f.round() as i64)))
        .map(|n| n.clamp(min, max))
        .unwrap_or(default)
}

fn build_page_script(body: &str, args: &Value) -> String {
    let serialized = serde_json::to_string(args)
        .unwrap_or_else(|_| "{}".to_string())
        .replace('\u{2028}', "\\u2028")
        .replace('\u{2029}', "\\u2029");
    format!("(async function (args) {{\n{SCRIPT_COMMON}\n{body}\n}})({serialized})")
}

async fn run_page_script(
    wv: &tauri::Webview,
    body: &str,
    args: &Value,
    timeout_ms: u64,
) -> Result<Value, String> {
    let expr = build_page_script(body, args);
    webview2_cdp::eval_js_isolated(wv, &expr, timeout_ms).await
}

async fn run_snapshot_script(
    wv: &tauri::Webview,
    args: &Value,
    timeout_ms: u64,
) -> Result<Value, String> {
    let body = format!("{SCRIPT_SNAPSHOT_LIB}\n{SCRIPT_QUERY}");
    run_page_script(wv, &body, args, timeout_ms).await
}

async fn capture_snapshot(
    wv: &tauri::Webview,
    limit: i64,
    changed_only: bool,
) -> Option<Value> {
    let args = json!({
        "customSelector": "",
        "maxItems": limit,
        "defaultSelector": DEFAULT_INTERACTIVE_SELECTOR,
        "includeDetails": false,
        "format": "tree",
        "changedOnly": changed_only,
    });
    match run_snapshot_script(wv, &args, 2500).await {
        Ok(val) if val.get("tree").is_some() || val.get("elements").is_some() => Some(val),
        _ => None,
    }
}

fn count_errors_baseline(meta: &TabMeta) -> (usize, usize) {
    let c = meta
        .console_logs
        .lock()
        .map(|g| g.len())
        .unwrap_or(0);
    let n = meta
        .network_logs
        .lock()
        .map(|g| g.len())
        .unwrap_or(0);
    (c, n)
}

fn extract_url_host(raw: &str) -> Option<&str> {
    let rest = raw
        .strip_prefix("https://")
        .or_else(|| raw.strip_prefix("http://"))?;
    let authority = rest.split('/').next().unwrap_or("");
    let host_port = authority.rsplit('@').next().unwrap_or(authority);
    let host = host_port.split(':').next().unwrap_or("");
    if host.is_empty() { None } else { Some(host) }
}

fn is_third_party_transport_noise(page_host: Option<&str>, target_url: &str, status_code: i64, error_text: &str) -> bool {
    if status_code >= 400 {
        return false;
    }
    let Some(p_host) = page_host else { return false };
    let Some(t_host) = extract_url_host(target_url) else { return false };
    if p_host.eq_ignore_ascii_case(t_host) {
        return false;
    }
    error_text.contains("ERR_CONNECTION_RESET")
        || error_text.contains("ERR_CONNECTION_CLOSED")
        || error_text.contains("ERR_ABORTED")
        || error_text.contains("ERR_BLOCKED_BY_CLIENT")
}

fn collect_new_errors(meta: &TabMeta, baseline: (usize, usize)) -> Option<Value> {
    let page_host = extract_url_host(&meta.url);
    let mut suppressed_third_party = 0usize;
    let console_errs: Vec<Value> = meta
        .console_logs
        .lock()
        .map(|g| {
            let mut out = Vec::new();
            for e in g.iter().skip(baseline.0).filter(|e| e.level == "error") {
                if is_third_party_transport_noise(page_host, &e.source_id, 0, &e.message) {
                    suppressed_third_party += 1;
                    continue;
                }
                if out.len() < 5 {
                    out.push(json!({ "message": e.message, "sourceId": e.source_id, "line": e.line }));
                }
            }
            out
        })
        .unwrap_or_default();
    let network_errs: Vec<Value> = meta
        .network_logs
        .lock()
        .map(|g| {
            let mut out = Vec::new();
            for e in g.iter().skip(baseline.1).filter(|e| !e.ok || e.status_code >= 400 || !e.error.is_empty()) {
                if is_third_party_transport_noise(page_host, &e.url, e.status_code, &e.error) {
                    suppressed_third_party += 1;
                    continue;
                }
                if out.len() < 5 {
                    out.push(json!({
                        "id": e.id,
                        "method": e.method,
                        "url": e.url,
                        "statusCode": e.status_code,
                        "error": e.error,
                    }));
                }
            }
            out
        })
        .unwrap_or_default();
    if console_errs.is_empty() && network_errs.is_empty() {
        None
    } else {
        let mut out = json!({
            "console": console_errs,
            "network": network_errs,
        });
        if suppressed_third_party > 0 {
            out["suppressedThirdPartyErrors"] = json!(suppressed_third_party);
        }
        Some(out)
    }
}

fn dispatch_tool<'a>(
    ctx: &'a BrowserMcpContext,
    name: &'a str,
    args: Value,
) -> std::pin::Pin<Box<dyn std::future::Future<Output = Result<Value, String>> + Send + 'a>> {
    Box::pin(async move {
        match name {
            "browser_navigate" => tool_navigate(ctx, &args).await,
            "browser_click" => tool_click(ctx, &args).await,
            "browser_fill" => tool_fill(ctx, &args).await,
            "browser_query" => tool_query(ctx, &args).await,
            "browser_screenshot" => tool_screenshot(ctx, &args).await,
            "browser_tabs" => tool_tabs(ctx, &args).await,
            "browser_wait" => tool_wait(ctx, &args).await,
            "browser_scroll" => tool_scroll(ctx, &args).await,
            "browser_console" => tool_console(ctx, &args).await,
            "browser_network" => tool_network(ctx, &args).await,
            "browser_evaluate" => tool_evaluate(ctx, &args).await,
            "browser_press_key" => tool_press_key(ctx, &args).await,
            "browser_batch" => tool_batch(ctx, &args).await,
            "design_get_state" => tool_design_get_state(ctx).await,
            "design_capture" => tool_design_capture(ctx, &args).await,
            "design_resolve_comment" => tool_design_resolve_comment(ctx, &args).await,
            _ => Err(tool_err("INVALID_ARGUMENT", format!("未知 MCP 工具：{name}"))),
        }
    })
}

/// 解析 `dialogAction` 可选参数；缺失或空串视为未指定（控制期间默认取消弹窗）。
fn parse_dialog_policy(raw: &str) -> Result<DialogPolicy, String> {
    match raw.trim().to_ascii_lowercase().as_str() {
        "" => Ok(DialogPolicy::Unspecified),
        "dismiss" => Ok(DialogPolicy::Dismiss),
        "accept" => Ok(DialogPolicy::Accept),
        other => Err(tool_err(
            "INVALID_ARGUMENT",
            format!("dialogAction 取值无效：{other}，仅支持 dismiss 或 accept"),
        )),
    }
}

/// 在单次工具调用退出（含错误或 Future 取消）时把弹窗策略复位为未指定。
struct DialogPolicyGuard {
    policy: Arc<Mutex<DialogPolicy>>,
}

impl Drop for DialogPolicyGuard {
    fn drop(&mut self) {
        if let Ok(mut guard) = self.policy.lock() {
            *guard = DialogPolicy::Unspecified;
        }
    }
}

fn collect_new_dialogs(meta: &TabMeta, baseline: usize) -> Vec<DialogLogEntry> {
    meta.dialog_logs
        .lock()
        .map(|g| g.iter().skip(baseline).cloned().collect())
        .unwrap_or_default()
}

async fn with_agent_tab<F, Fut>(
    ctx: &BrowserMcpContext,
    tab_id: &str,
    dialog_policy: DialogPolicy,
    f: F,
) -> Result<Value, String>
where
    F: FnOnce() -> Fut,
    Fut: std::future::Future<Output = Result<Value, String>>,
{
    ctx.project_page
        .begin_agent_control(&ctx.app, tab_id)
        .await
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
    let meta = ctx.project_page.get_tab_meta(tab_id).ok();
    let dialog_baseline = meta
        .as_ref()
        .and_then(|m| m.dialog_logs.lock().ok().map(|g| g.len()))
        .unwrap_or(0);
    let policy_guard = meta.as_ref().map(|m| {
        if let Ok(mut guard) = m.dialog_policy.lock() {
            *guard = dialog_policy;
        }
        DialogPolicyGuard {
            policy: Arc::clone(&m.dialog_policy),
        }
    });
    let mut res = f().await;
    drop(policy_guard);
    if let (Ok(ref mut val), Some(ref m)) = (res.as_mut(), meta.as_ref()) {
        let dialogs = collect_new_dialogs(m, dialog_baseline);
        if !dialogs.is_empty() {
            if let Some(obj) = val.as_object_mut() {
                obj.insert("dialogs".to_string(), json!(dialogs));
            }
        }
    }
    ctx.project_page.end_agent_control(&ctx.app, tab_id);
    res
}

// =============================================================================
// 浏览器工具实现
// =============================================================================

async fn tool_tabs(ctx: &BrowserMcpContext, args: &Value) -> Result<Value, String> {
    ctx.project_page
        .ensure_automation_ready(&ctx.app)
        .await
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
    let session_id = arg_str(args, "sessionId");
    let action = arg_str(args, "action").to_lowercase();
    let action = if action.is_empty() { "list" } else { action.as_str() };

    match action {
        "list" => {
            let snap = ctx.project_page.list_tabs_for_session(&session_id);
            Ok(serde_json::to_value(snap).unwrap_or(Value::Null))
        }
        "activate" => {
            let tab_id = arg_str(args, "tabId");
            if tab_id.is_empty() {
                return Err(tool_err("INVALID_ARGUMENT", "action=activate 时必须提供 tabId"));
            }
            let snap = ctx
                .project_page
                .activate_tab_for_session(&ctx.app, &tab_id, &session_id)
                .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
            Ok(serde_json::to_value(snap).unwrap_or(Value::Null))
        }
        "close" => {
            let tab_id = arg_str(args, "tabId");
            if tab_id.is_empty() {
                return Err(tool_err("INVALID_ARGUMENT", "action=close 时必须提供 tabId"));
            }
            let snap = ctx
                .project_page
                .close_tab_for_session(&ctx.app, &tab_id, &session_id)
                .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
            Ok(serde_json::to_value(snap).unwrap_or(Value::Null))
        }
        _ => Err(tool_err("INVALID_ARGUMENT", format!("不支持的 action：{action}"))),
    }
}

async fn tool_navigate(ctx: &BrowserMcpContext, args: &Value) -> Result<Value, String> {
    ctx.project_page
        .ensure_automation_ready(&ctx.app)
        .await
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
    let session_id = arg_str(args, "sessionId");
    let action = arg_str(args, "action").to_lowercase();
    let action = if action.is_empty() { "goto" } else { action.as_str() };
    let tab_id_arg = arg_str(args, "tabId");
    let wait_until_load = arg_bool(args, "waitUntilLoad", true);
    let default_timeout_ms = ctx.project_page.browser_settings().action_timeout_ms() as i64;
    let wait_timeout_ms = arg_i64(args, "waitTimeoutMs", default_timeout_ms, 1, 120_000) as u64;
    let return_snapshot = arg_bool(args, "returnSnapshot", wait_until_load);

    if action != "goto" {
        let meta = ctx
            .project_page
            .resolve_automation_tab(&ctx.app, Some(&tab_id_arg), &session_id)
            .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
        let baseline = count_errors_baseline(&meta);
        return with_agent_tab(ctx, &meta.id, DialogPolicy::Unspecified, || async {
            ctx.project_page
                .navigate_history_for_automation(&ctx.app, &meta.id, action)
                .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
            let load_state = if wait_until_load {
                tokio::time::sleep(Duration::from_millis(120)).await;
                ctx.project_page
                    .wait_for_tab_load(&meta.id, wait_timeout_ms)
                    .await
            } else {
                "loading".to_string()
            };
            let latest = ctx.project_page.get_tab_meta(&meta.id).unwrap_or(meta.clone());
            let snap = if return_snapshot && load_state != "failed" {
                if let Ok((wv, _)) = ctx.project_page.get_tab_webview(&ctx.app, &latest.id) {
                    capture_snapshot(&wv, 40, false).await
                } else {
                    None
                }
            } else {
                None
            };
            let mut out = json!({
                "ok": load_state != "failed",
                "action": action,
                "tabId": latest.id,
                "url": latest.url,
                "title": latest.title,
                "loadState": load_state,
            });
            if let Some(s) = snap {
                out["snapshot"] = s;
            }
            if let Some(errs) = collect_new_errors(&latest, baseline) {
                out["newErrors"] = errs;
            }
            Ok(out)
        })
        .await;
    }

    let raw_url = arg_str(args, "url");
    if raw_url.is_empty() {
        return Err(tool_err("INVALID_ARGUMENT", "action=goto 时必须提供 url"));
    }
    let normalized = normalize_target_url(&raw_url)
        .map_err(|e| tool_err("INVALID_ARGUMENT", e))?;
    ctx.project_page
        .browser_settings()
        .validate_automation_url(&normalized)
        .map_err(|e| tool_err("DOMAIN_BLOCKED", e))?;
    let new_tab = arg_bool(args, "newTab", false);

    let meta = if !tab_id_arg.is_empty() {
        ctx.project_page
            .resolve_automation_tab(&ctx.app, Some(&tab_id_arg), &session_id)
    } else if new_tab {
        ctx.project_page.create_automation_tab(&ctx.app, &session_id)
    } else {
        ctx.project_page
            .resolve_open_target_for_automation(&ctx.app, &normalized, &session_id)
    }
    .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;

    let baseline = count_errors_baseline(&meta);
    with_agent_tab(ctx, &meta.id, DialogPolicy::Unspecified, || async {
        ctx.project_page.push_agent_cursor(
            &ctx.app,
            &meta.id,
            None,
            None,
            "navigate",
            "打开页面",
            false,
        );
        ctx.project_page
            .navigate_tab_for_automation(&ctx.app, &meta.id, &normalized)
            .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
        let load_state = if wait_until_load {
            ctx.project_page
                .wait_for_tab_load(&meta.id, wait_timeout_ms)
                .await
        } else {
            "loading".to_string()
        };
        let latest = ctx.project_page.get_tab_meta(&meta.id).unwrap_or(meta.clone());
        let snap = if return_snapshot && load_state != "failed" {
            if let Ok((wv, _)) = ctx.project_page.get_tab_webview(&ctx.app, &latest.id) {
                capture_snapshot(&wv, 40, false).await
            } else {
                None
            }
        } else {
            None
        };
        let mut out = json!({
            "ok": load_state != "failed",
            "action": "goto",
            "tabId": latest.id,
            "url": latest.url,
            "title": latest.title,
            "loadState": load_state,
        });
        if let Some(s) = snap {
            out["snapshot"] = s;
        }
        if let Some(errs) = collect_new_errors(&latest, baseline) {
            out["newErrors"] = errs;
        }
        Ok(out)
    })
    .await
}

async fn tool_query(ctx: &BrowserMcpContext, args: &Value) -> Result<Value, String> {
    ctx.project_page
        .ensure_automation_ready(&ctx.app)
        .await
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
    let session_id = arg_str(args, "sessionId");
    let tab_id_arg = arg_str(args, "tabId");
    let meta = ctx
        .project_page
        .resolve_automation_tab(&ctx.app, Some(&tab_id_arg), &session_id)
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;

    with_agent_tab(ctx, &meta.id, DialogPolicy::Unspecified, || async {
        let (wv, _) = ctx
            .project_page
            .get_tab_webview(&ctx.app, &meta.id)
            .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
        let raw_format = arg_str(args, "format").to_lowercase();
        let format = if raw_format == "json" { "json" } else { "tree" };
        let script_args = json!({
            "customSelector": arg_str(args, "selector"),
            "within": arg_str(args, "within"),
            "onlyInViewport": arg_bool(args, "onlyInViewport", false),
            "format": format,
            "maxItems": arg_i64(args, "limit", 60, 1, 100),
            "defaultSelector": DEFAULT_INTERACTIVE_SELECTOR,
            "includeDetails": arg_bool(args, "includeDetails", false),
        });
        let mut res = run_snapshot_script(&wv, &script_args, 10000)
            .await
            .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
        if res.get("ok").and_then(Value::as_bool) == Some(false) {
            let code = if res.get("staleRef").and_then(Value::as_bool).unwrap_or(false) {
                "REF_STALE"
            } else {
                "TARGET_NOT_FOUND"
            };
            let msg = res.get("error").and_then(Value::as_str).unwrap_or("页面快照失败");
            return Err(tool_err(code, msg));
        }
        if let Some(obj) = res.as_object_mut() {
            obj.insert("tabId".to_string(), json!(meta.id));
        }
        Ok(res)
    })
    .await
}

/// 单次 CDP 鼠标交互参数，与虚拟指针到位动画保持同步派发。
struct MouseAction<'a> {
    x: i64,
    y: i64,
    button: &'a str,
    click_count: i64,
    hover_only: bool,
    drag_to: Option<(i64, i64)>,
    hud_label: &'a str,
}

async fn dispatch_mouse_cdp(
    ctx: &BrowserMcpContext,
    wv: &tauri::Webview,
    tab_id: &str,
    action: &MouseAction<'_>,
) -> Result<Value, String> {
    ctx.project_page
        .move_agent_cursor_and_wait(
            wv,
            AgentCursorMove {
                tab_id,
                x: action.x as f64,
                y: action.y as f64,
                phase: "click",
                label: action.hud_label,
                pulse: !action.hover_only,
            },
        )
        .await;
    webview2_cdp::call_cdp(
        wv,
        "Input.dispatchMouseEvent",
        json!({ "type": "mouseMoved", "x": action.x, "y": action.y, "button": "none" }),
        5000,
    )
    .await?;
    if !action.hover_only {
        if let Some((ex, ey)) = action.drag_to {
            webview2_cdp::call_cdp(
                wv,
                "Input.dispatchMouseEvent",
                json!({ "type": "mousePressed", "x": action.x, "y": action.y, "button": action.button, "clickCount": 1 }),
                5000,
            )
            .await?;
            ctx.project_page
                .move_agent_cursor_and_wait(
                    wv,
                    AgentCursorMove {
                        tab_id,
                        x: ex as f64,
                        y: ey as f64,
                        phase: "click",
                        label: "拖拽完成",
                        pulse: false,
                    },
                )
                .await;
            webview2_cdp::call_cdp(
                wv,
                "Input.dispatchMouseEvent",
                json!({ "type": "mouseMoved", "x": ex, "y": ey, "button": action.button }),
                5000,
            )
            .await?;
            webview2_cdp::call_cdp(
                wv,
                "Input.dispatchMouseEvent",
                json!({ "type": "mouseReleased", "x": ex, "y": ey, "button": action.button, "clickCount": 1 }),
                5000,
            )
            .await?;
        } else {
            for i in 1..=action.click_count.clamp(1, 3) {
                webview2_cdp::call_cdp(
                    wv,
                    "Input.dispatchMouseEvent",
                    json!({ "type": "mousePressed", "x": action.x, "y": action.y, "button": action.button, "clickCount": i }),
                    5000,
                )
                .await?;
                webview2_cdp::call_cdp(
                    wv,
                    "Input.dispatchMouseEvent",
                    json!({ "type": "mouseReleased", "x": action.x, "y": action.y, "button": action.button, "clickCount": i }),
                    5000,
                )
                .await?;
            }
        }
    }
    Ok(json!({
        "ok": true,
        "channel": "cdp",
        "x": action.x,
        "y": action.y,
        "button": action.button,
        "clickCount": action.click_count,
        "hoverOnly": action.hover_only,
        "dragged": action.drag_to.is_some(),
    }))
}

async fn tool_click(ctx: &BrowserMcpContext, args: &Value) -> Result<Value, String> {
    ctx.project_page
        .ensure_automation_ready(&ctx.app)
        .await
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
    let raw_ref = arg_str(args, "ref");
    let raw_selector = arg_str(args, "selector");
    let raw_role = arg_str(args, "role");
    let raw_text = arg_str(args, "text");
    let within = arg_str(args, "within");
    let has_coords = args.get("x").and_then(Value::as_f64).is_some()
        && args.get("y").and_then(Value::as_f64).is_some();
    if raw_ref.is_empty() && raw_selector.is_empty() && raw_role.is_empty() && raw_text.is_empty() && !has_coords {
        return Err(tool_err(
            "INVALID_ARGUMENT",
            "ref、selector、role、text 与坐标 (x, y) 不能同时为空",
        ));
    }

    let hover_only = arg_bool(args, "hoverOnly", false);
    let wait_nav = arg_bool(args, "waitForNavigation", true);
    let return_snapshot = arg_bool(args, "returnSnapshot", true);
    let button = match arg_str(args, "button").to_lowercase().as_str() {
        "right" => "right",
        "middle" => "middle",
        _ => "left",
    };
    let click_count = arg_i64(args, "clickCount", 1, 1, 3);
    let drag_to = args.get("dragTo").and_then(|d| {
        let dx = d.get("x").and_then(Value::as_f64)?;
        let dy = d.get("y").and_then(Value::as_f64)?;
        Some((dx.round().max(0.0) as i64, dy.round().max(0.0) as i64))
    });

    let session_id = arg_str(args, "sessionId");
    let dialog_policy = parse_dialog_policy(&arg_str(args, "dialogAction"))?;
    let tab_id_arg = arg_str(args, "tabId");
    let meta = ctx
        .project_page
        .resolve_automation_tab(&ctx.app, Some(&tab_id_arg), &session_id)
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
    let baseline = count_errors_baseline(&meta);
    let prev_url = meta.url.clone();

    with_agent_tab(ctx, &meta.id, dialog_policy, || async {
        let (wv, _) = ctx
            .project_page
            .get_tab_webview(&ctx.app, &meta.id)
            .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;

        let mut res = if has_coords && raw_ref.is_empty() && raw_selector.is_empty() && raw_role.is_empty() && raw_text.is_empty() {
            let x = args["x"].as_f64().unwrap_or(0.0).round().max(0.0) as i64;
            let y = args["y"].as_f64().unwrap_or(0.0).round().max(0.0) as i64;
            let action_label = if hover_only {
                "悬停"
            } else if drag_to.is_some() {
                "拖拽"
            } else {
                "点击"
            };
            let mut m = dispatch_mouse_cdp(
                ctx,
                &wv,
                &meta.id,
                &MouseAction {
                    x,
                    y,
                    button,
                    click_count,
                    hover_only,
                    drag_to,
                    hud_label: action_label,
                },
            )
            .await?;
            if let Ok(active_el) = run_page_script(&wv, SCRIPT_ACTIVE_ELEMENT, &json!({}), 500).await {
                if !active_el.is_null() {
                    m["activeElement"] = active_el;
                }
            }
            if let Some((pw, ph)) = ctx.project_page.get_panel_viewport() {
                m["panelViewport"] = json!({ "width": pw, "height": ph });
            }
            m
        } else {
            let script_args = json!({
                "rawRef": raw_ref,
                "rawSelector": raw_selector,
                "rawRole": raw_role,
                "rawText": raw_text,
                "within": within,
                "targetIndex": arg_i64(args, "index", 0, 0, 10000),
                "defaultClickSelector": DEFAULT_CLICK_SELECTOR,
                "hoverOnly": hover_only,
            });
            let mut click_res = run_page_script(&wv, SCRIPT_CLICK, &script_args, 8000)
                .await
                .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
            if !click_res.get("ok").and_then(Value::as_bool).unwrap_or(false) {
                let code = if click_res
                    .get("staleRef")
                    .and_then(Value::as_bool)
                    .unwrap_or(false)
                {
                    "REF_STALE"
                } else {
                    "TARGET_NOT_FOUND"
                };
                let msg = click_res
                    .get("error")
                    .and_then(Value::as_str)
                    .unwrap_or("点击元素失败");
                return Err(tool_err(code, msg));
            }
            // 统一通过 CDP 派发真实鼠标事件（isTrusted: true），不再依赖 DOM 合成点击
            let (Some(x), Some(y)) = (
                click_res.get("centerX").and_then(Value::as_f64),
                click_res.get("centerY").and_then(Value::as_f64),
            ) else {
                return Err(tool_err("TARGET_NOT_FOUND", "未能获取目标元素的点击坐标"));
            };
            let target_hint = click_res
                .get("text")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .or_else(|| click_res.get("tag").and_then(Value::as_str))
                .unwrap_or("");
            let prefix = if hover_only {
                "悬停"
            } else if drag_to.is_some() {
                "拖拽"
            } else {
                "点击"
            };
            let hud_label = if target_hint.is_empty() {
                prefix.to_string()
            } else {
                let short: String = target_hint.chars().take(16).collect();
                format!("{prefix} · {short}")
            };
            dispatch_mouse_cdp(
                ctx,
                &wv,
                &meta.id,
                &MouseAction {
                    x: x.round().max(0.0) as i64,
                    y: y.round().max(0.0) as i64,
                    button,
                    click_count,
                    hover_only,
                    drag_to,
                    hud_label: &hud_label,
                },
            )
            .await
            .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
            if let Some(obj) = click_res.as_object_mut() {
                obj.insert("channel".to_string(), json!("cdp"));
                obj.insert("button".to_string(), json!(button));
                obj.insert("clickCount".to_string(), json!(click_count));
                obj.insert("dragged".to_string(), json!(drag_to.is_some()));
            }
            click_res
        };

        if wait_nav && !hover_only {
            tokio::time::sleep(Duration::from_millis(160)).await;
            let cur = ctx.project_page.get_tab_meta(&meta.id).unwrap_or(meta.clone());
            if cur.is_loading || cur.url != prev_url {
                let _ = ctx.project_page.wait_for_tab_load(&meta.id, 5000).await;
            }
        }

        let latest = ctx.project_page.get_tab_meta(&meta.id).unwrap_or(meta.clone());
        if let Some(obj) = res.as_object_mut() {
            obj.insert("tabId".to_string(), json!(latest.id));
            obj.insert("url".to_string(), json!(latest.url));
            obj.insert("title".to_string(), json!(latest.title));
            obj.insert("loadState".to_string(), json!(latest.load_state));
            obj.insert("navigated".to_string(), json!(latest.url != prev_url));
            if return_snapshot {
                if let Some(snap) = capture_snapshot(&wv, 40, true).await {
                    obj.insert("snapshot".to_string(), snap);
                }
            }
            if let Some(errs) = collect_new_errors(&latest, baseline) {
                obj.insert("newErrors".to_string(), errs);
            }
        }
        Ok(res)
    })
    .await
}

fn value_as_string(val: Option<&Value>) -> String {
    match val {
        Some(Value::String(s)) => s.clone(),
        Some(Value::Null) | None => String::new(),
        Some(other) => other.to_string(),
    }
}

async fn type_into_focused_cdp(
    wv: &tauri::Webview,
    text: &str,
    delay_ms: u64,
) -> Result<(), String> {
    if text.is_empty() {
        return Ok(());
    }
    if delay_ms == 0 {
        webview2_cdp::call_cdp(wv, "Input.insertText", json!({ "text": text }), 5000)
            .await
            .map(|_| ())
    } else {
        for ch in text.chars() {
            webview2_cdp::call_cdp(
                wv,
                "Input.insertText",
                json!({ "text": ch.to_string() }),
                5000,
            )
            .await?;
            tokio::time::sleep(Duration::from_millis(delay_ms)).await;
        }
        Ok(())
    }
}

/** 单次 fill 的目标与策略参数：参数过多时收成结构体，避免继续往签名里加位。 */
struct FillTarget<'a> {
    item: &'a Value,
    default_within: &'a str,
    default_clear: bool,
    submit: bool,
    delay_ms: u64,
    hud_label: &'a str,
    /// 未带 sessionId 的外部 MCP 客户端：本地确认闸门在此生效；会话调用由 Java 审批卡把关。
    external_client: bool,
}

async fn fill_single_target(
    ctx: &BrowserMcpContext,
    wv: &tauri::Webview,
    tab_id: &str,
    req: &FillTarget<'_>,
) -> Result<Value, String> {
    let item = req.item;
    let default_within = req.default_within;
    let default_clear = req.default_clear;
    let submit = req.submit;
    let delay_ms = req.delay_ms;
    let hud_label = req.hud_label;
    let external_client = req.external_client;
    let raw_ref = arg_str(item, "ref");
    let selector = arg_str(item, "selector");
    let label = arg_str(item, "label");
    let placeholder = arg_str(item, "placeholder");
    let item_within = arg_str(item, "within");
    let within = if item_within.is_empty() {
        default_within.to_string()
    } else {
        item_within
    };
    let text_value = value_as_string(item.get("value"));
    let clear = arg_bool(item, "clear", default_clear);
    let index = arg_i64(item, "index", 0, 0, 10000);

    // 自动提交属于敏感操作，必须在页面脚本产生副作用之前拦截。
    // 会话调用（带 sessionId）的自动提交由后端审批卡把关；未带 sessionId 的外部客户端走本地闸门。
    if external_client && ctx.project_page.browser_settings().confirm_sensitive_actions && submit {
        return Err(tool_err(
            "CONFIRMATION_REQUIRED",
            "安全策略已开启「敏感操作前确认」：自动提交当前表单前请先向用户确认，或请用户在页面中手动操作。",
        ));
    }

    let target = json!({
        "rawRef": raw_ref,
        "selector": selector,
        "label": label,
        "placeholder": placeholder,
        "within": within,
        "index": index,
        "textValue": text_value,
        "clear": clear,
        "submit": submit,
    });

    let prepared = run_page_script(wv, SCRIPT_FILL_PREPARE, &target, 8000)
        .await
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
    if !prepared.get("ok").and_then(Value::as_bool).unwrap_or(false) {
        let code = if prepared
            .get("staleRef")
            .and_then(Value::as_bool)
            .unwrap_or(false)
        {
            "REF_STALE"
        } else {
            "TARGET_NOT_FOUND"
        };
        let msg = prepared
            .get("error")
            .and_then(Value::as_str)
            .unwrap_or("填充元素失败");
        return Err(tool_err(code, msg));
    }

    let is_password = prepared
        .get("isPassword")
        .and_then(Value::as_bool)
        .unwrap_or(false);
    // 密码框只能由页面 DOM 认出来，后端策略在调用前看不到这个事实，所以这一条对会话调用同样生效。
    if password_fill_blocked(
        ctx.project_page.browser_settings().confirm_sensitive_actions,
        is_password,
    ) {
        return Err(password_fill_error());
    }

    let fill_x = prepared.get("centerX").and_then(Value::as_f64);
    let fill_y = prepared.get("centerY").and_then(Value::as_f64);
    if let (Some(x), Some(y)) = (fill_x, fill_y) {
        ctx.project_page
            .move_agent_cursor_and_wait(
                wv,
                AgentCursorMove {
                    tab_id,
                    x,
                    y,
                    phase: "fill",
                    label: hud_label,
                    pulse: false,
                },
            )
            .await;
    } else {
        ctx.project_page.push_agent_cursor(
            &ctx.app,
            tab_id,
            fill_x,
            fill_y,
            "fill",
            hud_label,
            false,
        );
    }

    let resolved_ref = prepared
        .get("resolvedRef")
        .and_then(Value::as_str)
        .unwrap_or("");
    let followup_target = if !resolved_ref.is_empty() {
        json!({
            "rawRef": resolved_ref,
            "selector": "",
            "index": 0,
            "textValue": text_value,
            "clear": clear,
            "submit": submit,
        })
    } else {
        target.clone()
    };

    let res = if prepared
        .get("handled")
        .and_then(Value::as_bool)
        .unwrap_or(false)
    {
        prepared
    } else {
        // 优先使用 CDP Input.insertText（对 React/Vue 受控组件与非可见视图均有效）
        if clear && text_value.is_empty() {
            if !prepared
                .get("isEmptyBefore")
                .and_then(Value::as_bool)
                .unwrap_or(false)
            {
                let _ = dispatch_key_cdp(wv, "Backspace", &[]).await;
            }
        } else if !text_value.is_empty() {
            let _ = type_into_focused_cdp(wv, &text_value, delay_ms).await;
        }
        let read = run_page_script(wv, SCRIPT_FILL_READ, &followup_target, 5000)
            .await
            .unwrap_or(Value::Null);
        let actual_len = read
            .get("valueLength")
            .and_then(Value::as_u64)
            .unwrap_or(0) as usize;
        if !text_value.is_empty() && actual_len == 0 {
            // 回退到页面脚本直接填值
            run_page_script(wv, SCRIPT_FILL_TYPE, &followup_target, 5000)
                .await
                .unwrap_or(read)
        } else {
            read
        }
    };

    if submit {
        let _ = dispatch_key_cdp(wv, "Enter", &[]).await;
        let _ = run_page_script(wv, SCRIPT_SUBMIT, &followup_target, 5000).await;
    }

    Ok(res)
}

/// 无定位输入的焦点元素摘要；开启「敏感操作前确认」时读不到焦点就明确失败——
/// 那时无法证明焦点不在密码框上，放行等于给密码框开洞。
async fn focused_element_summary(
    ctx: &BrowserMcpContext,
    wv: &tauri::Webview,
) -> Result<Value, String> {
    let confirm = ctx.project_page.browser_settings().confirm_sensitive_actions;
    match run_page_script(wv, SCRIPT_ACTIVE_ELEMENT, &json!({}), 1000).await {
        Ok(summary) => Ok(summary),
        Err(_) if !confirm => Ok(Value::Null),
        Err(e) => Err(tool_err(
            "TAB_UNAVAILABLE",
            format!("无法读取当前焦点元素，已拒绝自动输入：{e}"),
        )),
    }
}

async fn tool_fill(ctx: &BrowserMcpContext, args: &Value) -> Result<Value, String> {
    ctx.project_page
        .ensure_automation_ready(&ctx.app)
        .await
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;

    let clear = arg_bool(args, "clear", true);
    let submit = arg_bool(args, "submit", false);
    let return_snapshot = arg_bool(args, "returnSnapshot", true);
    let delay_ms = arg_i64(args, "delayMs", 0, 0, 500) as u64;
    let within = arg_str(args, "within");

    let fields = args.get("fields").and_then(Value::as_array).cloned();
    if let Some(ref list) = fields {
        if list.is_empty() {
            return Err(tool_err("INVALID_ARGUMENT", "fields 不能为空数组"));
        }
        if list.len() > 20 {
            return Err(tool_err("INVALID_ARGUMENT", "fields 单次最多包含 20 个字段"));
        }
    }

    let has_locator = !arg_str(args, "ref").is_empty()
        || !arg_str(args, "selector").is_empty()
        || !arg_str(args, "label").is_empty()
        || !arg_str(args, "placeholder").is_empty();
    let text_value = value_as_string(args.get("value"));

    if fields.is_none() && !has_locator && text_value.is_empty() && !submit {
        return Err(tool_err(
            "INVALID_ARGUMENT",
            "请提供定位参数(ref/selector/label/placeholder)、fields 批量字段，或向当前焦点输入的 value",
        ));
    }

    let session_id = arg_str(args, "sessionId");
    let dialog_policy = parse_dialog_policy(&arg_str(args, "dialogAction"))?;
    // 会话调用（带 sessionId）的敏感操作由后端审批卡把关；未带 sessionId 的外部客户端仍由本地闸门拦截。
    let external_client = session_id.is_empty();
    let tab_id_arg = arg_str(args, "tabId");
    let meta = ctx
        .project_page
        .resolve_automation_tab(&ctx.app, Some(&tab_id_arg), &session_id)
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
    let baseline = count_errors_baseline(&meta);

    with_agent_tab(ctx, &meta.id, dialog_policy, || async {
        let (wv, _) = ctx
            .project_page
            .get_tab_webview(&ctx.app, &meta.id)
            .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;

        let mut res = if let Some(list) = fields {
            let total = list.len();
            let mut results = Vec::with_capacity(total);
            for (idx, item) in list.iter().enumerate() {
                let is_last = idx + 1 == total;
                let item_has_locator = !arg_str(item, "ref").is_empty()
                    || !arg_str(item, "selector").is_empty()
                    || !arg_str(item, "label").is_empty()
                    || !arg_str(item, "placeholder").is_empty();
                if !item_has_locator {
                    return Err(tool_err(
                        "INVALID_ARGUMENT",
                        format!("fields[{idx}] 缺少定位参数 (ref/selector/label/placeholder)"),
                    ));
                }
                let label_text = if is_last && submit {
                    "批量填入并提交"
                } else {
                    "批量填入表单"
                };
                let item_res = fill_single_target(
                    ctx,
                    &wv,
                    &meta.id,
                    &FillTarget {
                        item,
                        default_within: &within,
                        default_clear: clear,
                        submit: is_last && submit,
                        delay_ms,
                        hud_label: label_text,
                        external_client,
                    },
                )
                .await
                .map_err(|e| format!("fields[{idx}] 失败: {e}"))?;
                results.push(item_res);
            }
            json!({
                "ok": true,
                "mode": "batch",
                "filledCount": results.len(),
                "results": results,
            })
        } else if has_locator {
            fill_single_target(
                ctx,
                &wv,
                &meta.id,
                &FillTarget {
                    item: args,
                    default_within: &within,
                    default_clear: clear,
                    submit,
                    delay_ms,
                    hud_label: if submit { "填入并提交" } else { "填入内容" },
                    external_client,
                },
            )
            .await?
        } else {
            // 无定位参数：直接向当前焦点元素通过 CDP 键入文本（吸收原 browser_type）。
            // 焦点元素同样可能是密码框，键入前先取同一份 DOM 事实并走同一条密码闸门。
            let active_el = focused_element_summary(ctx, &wv).await?;
            if password_fill_blocked(
                ctx.project_page.browser_settings().confirm_sensitive_actions,
                active_el
                    .get("isPassword")
                    .and_then(Value::as_bool)
                    .unwrap_or(false),
            ) {
                return Err(password_fill_error());
            }
            ctx.project_page.push_agent_cursor(
                &ctx.app,
                &meta.id,
                None,
                None,
                "fill",
                if submit { "输入并提交" } else { "输入文本" },
                false,
            );
            type_into_focused_cdp(&wv, &text_value, delay_ms)
                .await
                .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
            if submit {
                let _ = dispatch_key_cdp(&wv, "Enter", &[]).await;
            }
            let mut obj = json!({
                "ok": true,
                "mode": "focused",
                "typedLength": text_value.chars().count(),
            });
            if !active_el.is_null() {
                obj["activeElement"] = active_el;
            }
            obj
        };

        if submit {
            tokio::time::sleep(Duration::from_millis(160)).await;
            let cur = ctx.project_page.get_tab_meta(&meta.id).unwrap_or(meta.clone());
            if cur.is_loading {
                let _ = ctx.project_page.wait_for_tab_load(&meta.id, 5000).await;
            }
        }

        let latest = ctx.project_page.get_tab_meta(&meta.id).unwrap_or(meta.clone());
        if let Some(obj) = res.as_object_mut() {
            obj.insert("ok".to_string(), json!(true));
            obj.insert("tabId".to_string(), json!(latest.id));
            obj.insert("url".to_string(), json!(latest.url));
            obj.insert("title".to_string(), json!(latest.title));
            if return_snapshot {
                if let Some(snap) = capture_snapshot(&wv, 40, true).await {
                    obj.insert("snapshot".to_string(), snap);
                }
            }
            if submit {
                if let Some(errs) = collect_new_errors(&latest, baseline) {
                    obj.insert("newErrors".to_string(), errs);
                }
            }
        }
        Ok(res)
    })
    .await
}

/// 判断标签页是否仍为空白/新建标签页（尚未加载任何实际网页）。
/// 空白标签不会展示子 WebView2（或仅挂载隐藏的 1x1 `about:blank` 视图），
/// 直接调 `Page.captureScreenshot` 会在 WebView2 合成器上干等直至 15s 超时。
fn is_blank_tab_url(url: &str) -> bool {
    let trimmed = url.trim();
    if trimmed.is_empty() {
        return true;
    }
    let lower = trimmed.to_ascii_lowercase();
    lower == "about:blank" || lower.starts_with("about:blank#") || lower.starts_with("about:blank?")
}

fn validate_screenshot_tab_url(tab_id: &str, url: &str) -> Result<(), String> {
    if is_blank_tab_url(url) {
        return Err(tool_err(
            "TAB_BLANK",
            format!(
                "当前标签页（{tab_id}）是空白/新建标签页，尚未加载网页，无法截图；请先调用 browser_navigate 打开目标网址，或调用 browser_tabs 切换到已有网页标签"
            ),
        ));
    }
    Ok(())
}

async fn tool_screenshot(ctx: &BrowserMcpContext, args: &Value) -> Result<Value, String> {
    ctx.project_page
        .ensure_automation_ready(&ctx.app)
        .await
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
    let session_id = arg_str(args, "sessionId");
    let tab_id_arg = arg_str(args, "tabId");
    let meta = ctx
        .project_page
        .resolve_automation_tab(&ctx.app, Some(&tab_id_arg), &session_id)
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
    // 空白/新建标签页提前快速失败，避免无意义创建隐藏 about:blank 子视图并干等 15s CDP 超时
    validate_screenshot_tab_url(&meta.id, &meta.url)?;

    let save_path = arg_str(args, "savePath");
    let raw_fmt = arg_str(args, "format").to_lowercase();
    let format = if !raw_fmt.is_empty() {
        match raw_fmt.as_str() {
            "png" => "png",
            "webp" => "webp",
            _ => "jpeg",
        }
    } else if save_path.to_lowercase().ends_with(".png") {
        "png"
    } else if save_path.to_lowercase().ends_with(".webp") {
        "webp"
    } else {
        "jpeg"
    }
    .to_string();

    let quality = arg_i64(args, "quality", 80, 1, 100) as u8;
    let max_width = arg_i64(args, "maxWidth", 1280, 1, 4096) as u32;
    let viewport_width = arg_i64(args, "viewportWidth", 1280, 0, 4096) as u32;
    let viewport_height = arg_i64(args, "viewportHeight", 800, 1, 4096) as u32;
    let full_page = arg_bool(args, "fullPage", false);

    with_agent_tab(ctx, &meta.id, DialogPolicy::Unspecified, || async {
        let (wv, latest) = ctx
            .project_page
            .get_tab_webview(&ctx.app, &meta.id)
            .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
        validate_screenshot_tab_url(&latest.id, &latest.url)?;
        if !latest.is_loading {
            if let Ok(live_url) = wv.url() {
                validate_screenshot_tab_url(&latest.id, live_url.as_str())?;
            }
        }

        ctx.project_page
            .set_agent_hud_screenshot_hidden(&wv, true)
            .await;
        let shot_res = webview2_cdp::capture_screenshot(
            &wv,
            CdpScreenshotOptions {
                viewport_width,
                viewport_height,
                max_width,
                full_page,
                format: format.clone(),
                quality,
            },
        )
        .await;
        ctx.project_page
            .set_agent_hud_screenshot_hidden(&wv, false)
            .await;
        let shot = shot_res.map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;

        let saved_path = save_screenshot_file(&shot.bytes, &save_path, &shot.format)?;
        let b64 = base64::engine::general_purpose::STANDARD.encode(&shot.bytes);
        let mut out = json!({
            "images": [{ "data": b64, "mimeType": shot.mime_type }],
            "tabId": latest.id,
            "url": latest.url,
            "title": latest.title,
            "width": shot.width,
            "height": shot.height,
            "format": shot.format,
            "filePath": saved_path,
        });
        if let Some((pw, ph)) = ctx.project_page.get_panel_viewport() {
            out["panelViewport"] = json!({ "width": pw, "height": ph });
        }
        Ok(out)
    })
    .await
}

fn save_screenshot_file(bytes: &[u8], save_path: &str, format: &str) -> Result<String, String> {
    let target = if !save_path.trim().is_empty() {
        let p = Path::new(save_path.trim());
        if !p.is_absolute() {
            return Err(tool_err("INVALID_ARGUMENT", "savePath 必须是绝对路径"));
        }
        if let Some(parent) = p.parent() {
            std::fs::create_dir_all(parent)
                .map_err(|e| tool_err("INVALID_ARGUMENT", format!("创建截图目录失败：{e}")))?;
        }
        p.to_path_buf()
    } else {
        let ext = match format {
            "jpeg" => "jpg",
            "webp" => "webp",
            _ => "png",
        };
        let dir = std::env::var("PUBLIC")
            .ok()
            .filter(|s| !s.trim().is_empty())
            .map(|p| PathBuf::from(p).join("lingxi-browser-mcp"))
            .unwrap_or_else(|| std::env::temp_dir().join("lingxi-browser-mcp"));
        std::fs::create_dir_all(&dir)
            .map_err(|e| tool_err("TAB_UNAVAILABLE", format!("创建临时截图目录失败：{e}")))?;
        let ts = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_millis())
            .unwrap_or(0);
        let short = &Uuid::new_v4().to_string()[..8];
        dir.join(format!("shot-{ts}-{short}.{ext}"))
    };
    std::fs::write(&target, bytes)
        .map_err(|e| tool_err("TAB_UNAVAILABLE", format!("写入截图文件失败：{e}")))?;
    Ok(target.to_string_lossy().to_string())
}

async fn tool_wait(ctx: &BrowserMcpContext, args: &Value) -> Result<Value, String> {
    ctx.project_page
        .ensure_automation_ready(&ctx.app)
        .await
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
    let raw_selector = arg_str(args, "selector");
    let raw_text = arg_str(args, "text");
    let fixed_ms = arg_i64(args, "ms", 0, 1, 15000) as u64;
    let stable_ms = arg_i64(args, "stableMs", 0, 0, 10000) as u64;
    let default_wait_ms = ctx.project_page.browser_settings().action_timeout_ms() as i64;
    let fallback_wait = if stable_ms > 0 {
        default_wait_ms.max(20000)
    } else {
        default_wait_ms
    };
    let max_wait = arg_i64(args, "timeoutMs", fallback_wait, 1, 120_000) as u64;
    let return_text = arg_bool(args, "returnText", stable_ms > 0);

    let session_id = arg_str(args, "sessionId");
    let tab_id_arg = arg_str(args, "tabId");
    let meta = ctx
        .project_page
        .resolve_automation_tab(&ctx.app, Some(&tab_id_arg), &session_id)
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;

    with_agent_tab(ctx, &meta.id, DialogPolicy::Unspecified, || async {
        if raw_selector.is_empty() && raw_text.is_empty() && stable_ms == 0 {
            let delay = if fixed_ms > 0 { fixed_ms } else { 1000 };
            tokio::time::sleep(Duration::from_millis(delay)).await;
            let latest = ctx.project_page.get_tab_meta(&meta.id).unwrap_or(meta.clone());
            return Ok(json!({
                "ok": true,
                "waitedMs": delay,
                "tabId": latest.id,
                "url": latest.url,
                "title": latest.title,
            }));
        }

        let (wv, _) = ctx
            .project_page
            .get_tab_webview(&ctx.app, &meta.id)
            .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;

        let started = tokio::time::Instant::now();
        let deadline = started + Duration::from_millis(max_wait);
        while tokio::time::Instant::now() < deadline {
            let remaining = deadline
                .saturating_duration_since(tokio::time::Instant::now())
                .as_millis()
                .max(1) as u64;
            let script_args = json!({
                "rawSelector": raw_selector,
                "rawText": raw_text,
                "stableMs": stable_ms,
                "returnText": return_text,
                "timeoutMs": remaining,
            });
            match run_page_script(&wv, SCRIPT_WAIT_OBSERVE, &script_args, remaining + 1500).await {
                Ok(status) => {
                    if let Some(err) = status.get("error").and_then(Value::as_str) {
                        return Err(tool_err("INVALID_ARGUMENT", err));
                    }
                    if status.get("matched").and_then(Value::as_bool).unwrap_or(false) {
                        let latest = ctx.project_page.get_tab_meta(&meta.id).unwrap_or(meta.clone());
                        let live_url = status
                            .get("url")
                            .and_then(Value::as_str)
                            .filter(|s| !s.is_empty())
                            .unwrap_or(&latest.url);
                        let live_title = status
                            .get("title")
                            .and_then(Value::as_str)
                            .filter(|s| !s.is_empty())
                            .unwrap_or(&latest.title);
                        let mut out = json!({
                            "ok": true,
                            "matched": true,
                            "waitedMs": started.elapsed().as_millis() as u64,
                            "tabId": latest.id,
                            "url": live_url,
                            "title": live_title,
                        });
                        if stable_ms > 0 {
                            out["settled"] = json!(status.get("settled").and_then(Value::as_bool).unwrap_or(true));
                        }
                        if let Some(excerpt) = status.get("textExcerpt").and_then(Value::as_str) {
                            out["textExcerpt"] = json!(excerpt);
                            out["textTruncated"] = json!(status.get("textTruncated").and_then(Value::as_bool).unwrap_or(false));
                        }
                        return Ok(out);
                    }
                }
                Err(_) => {
                    tokio::time::sleep(Duration::from_millis(120)).await;
                }
            }
        }
        Err(tool_err(
            "WAIT_TIMEOUT",
            format!("等待目标超时（{max_wait}ms）"),
        ))
    })
    .await
}

async fn tool_scroll(ctx: &BrowserMcpContext, args: &Value) -> Result<Value, String> {
    ctx.project_page
        .ensure_automation_ready(&ctx.app)
        .await
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
    let session_id = arg_str(args, "sessionId");
    let tab_id_arg = arg_str(args, "tabId");
    let meta = ctx
        .project_page
        .resolve_automation_tab(&ctx.app, Some(&tab_id_arg), &session_id)
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
    let direction = match arg_str(args, "direction").to_lowercase().as_str() {
        "up" => "up",
        "top" => "top",
        "bottom" => "bottom",
        _ => "down",
    };
    let px = arg_i64(args, "amount", 0, 1, 100000);
    let selector = arg_str(args, "selector");
    let return_snapshot = arg_bool(args, "returnSnapshot", true);

    with_agent_tab(ctx, &meta.id, DialogPolicy::Unspecified, || async {
        let (wv, _) = ctx
            .project_page
            .get_tab_webview(&ctx.app, &meta.id)
            .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
        let scroll_label = match direction {
            "up" => "向上滚动",
            "top" => "滚回顶部",
            "bottom" => "滚到底部",
            _ => "向下滚动",
        };
        ctx.project_page.push_agent_cursor(
            &ctx.app,
            &meta.id,
            None,
            None,
            "scroll",
            scroll_label,
            false,
        );
        let mut res = run_page_script(
            &wv,
            SCRIPT_SCROLL,
            &json!({ "direction": direction, "px": px, "selector": selector }),
            5000,
        )
        .await
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
        if !res.get("ok").and_then(Value::as_bool).unwrap_or(false) {
            let msg = res
                .get("error")
                .and_then(Value::as_str)
                .unwrap_or("滚动页面失败");
            return Err(tool_err("TARGET_NOT_FOUND", msg));
        }
        if let Some(obj) = res.as_object_mut() {
            obj.insert("tabId".to_string(), json!(meta.id));
            if return_snapshot {
                if let Some(snap) = capture_snapshot(&wv, 40, true).await {
                    obj.insert("snapshot".to_string(), snap);
                }
            }
        }
        Ok(res)
    })
    .await
}

async fn tool_console(ctx: &BrowserMcpContext, args: &Value) -> Result<Value, String> {
    ctx.project_page
        .ensure_automation_ready(&ctx.app)
        .await
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
    let session_id = arg_str(args, "sessionId");
    let tab_id_arg = arg_str(args, "tabId");
    let meta = ctx
        .project_page
        .resolve_automation_tab(&ctx.app, Some(&tab_id_arg), &session_id)
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;

    let limit = arg_i64(args, "limit", 50, 1, 200) as usize;
    let raw_level = arg_str(args, "level").to_lowercase();
    let filter_level = if raw_level.is_empty() || raw_level == "all" {
        String::new()
    } else {
        webview2_cdp::normalize_console_level(&raw_level)
    };
    let clear = arg_bool(args, "clear", false);

    let (total_count, entries): (usize, Vec<ConsoleLogEntry>) = {
        let Ok(mut guard) = meta.console_logs.lock() else {
            return Err(tool_err("TAB_UNAVAILABLE", "日志锁异常"));
        };
        let filtered: Vec<ConsoleLogEntry> = guard
            .iter()
            .filter(|e| filter_level.is_empty() || e.level == filter_level)
            .cloned()
            .collect();
        let total = filtered.len();
        let start = total.saturating_sub(limit);
        let slice = filtered[start..].to_vec();
        if clear {
            guard.clear();
        }
        (total, slice)
    };

    Ok(json!({
        "tabId": meta.id,
        "url": meta.url,
        "title": meta.title,
        "totalCount": total_count,
        "entries": entries,
        "truncated": total_count > entries.len(),
    }))
}

async fn read_network_detail_inner(
    ctx: &BrowserMcpContext,
    meta: &TabMeta,
    request_id: &str,
    args: &Value,
) -> Result<Value, String> {
    let mut entry = {
        let Ok(guard) = meta.network_logs.lock() else {
            return Err(tool_err("TAB_UNAVAILABLE", "网络日志锁异常"));
        };
        guard
            .iter()
            .find(|e| e.id == request_id)
            .cloned()
            .ok_or_else(|| {
                tool_err(
                    "TARGET_NOT_FOUND",
                    format!("未找到请求记录: {request_id}，可能已被 clear 清掉"),
                )
            })?
    };

    if !entry.body_captured && !entry.cdp_request_id.is_empty() {
        if let Ok((wv, _)) = ctx.project_page.get_tab_webview(&ctx.app, &meta.id) {
            if let Ok((body, is_b64)) =
                webview2_cdp::get_network_response_body(&wv, &entry.cdp_request_id).await
            {
                if !is_b64 {
                    entry.body_length = body.len();
                    entry.response_body = body;
                    entry.body_captured = true;
                }
            }
        }
    }

    let offset = arg_i64(args, "offset", 0, 0, i64::MAX) as usize;
    let max_len = arg_i64(args, "maxLength", 8000, 1, 32000) as usize;
    let chars: Vec<char> = entry.response_body.chars().collect();
    let total_len = chars.len();
    let slice: String = chars.into_iter().skip(offset).take(max_len).collect();

    Ok(json!({
        "tabId": meta.id,
        "id": entry.id,
        "method": entry.method,
        "url": entry.url,
        "resourceType": entry.resource_type,
        "statusCode": entry.status_code,
        "ok": entry.ok,
        "durationMs": entry.duration_ms,
        "error": entry.error,
        "timestamp": entry.timestamp,
        "contentType": entry.content_type,
        "requestHeaders": entry.request_headers,
        "responseHeaders": entry.response_headers,
        "requestBody": entry.request_body,
        "bodyCaptured": entry.body_captured,
        "responseBody": slice,
        "bodyLength": total_len,
        "offset": offset,
        "hasMore": offset + max_len < total_len,
    }))
}

async fn tool_network(ctx: &BrowserMcpContext, args: &Value) -> Result<Value, String> {
    ctx.project_page
        .ensure_automation_ready(&ctx.app)
        .await
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
    let session_id = arg_str(args, "sessionId");
    let tab_id_arg = arg_str(args, "tabId");
    let meta = ctx
        .project_page
        .resolve_automation_tab(&ctx.app, Some(&tab_id_arg), &session_id)
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;

    let request_id = arg_str(args, "requestId");
    if !request_id.is_empty() {
        return read_network_detail_inner(ctx, &meta, &request_id, args).await;
    }

    let only_errors = arg_bool(args, "onlyErrors", false);
    let needle = arg_str(args, "urlContains").to_lowercase();
    let limit = arg_i64(args, "limit", 50, 1, 200) as usize;
    let include_headers = arg_bool(args, "includeHeaders", true);
    let preview_len = arg_i64(args, "bodyPreviewLength", 300, 0, 32000) as usize;
    let clear = arg_bool(args, "clear", false);

    let (total_count, mut selected): (usize, Vec<NetworkLogEntry>) = {
        let Ok(mut guard) = meta.network_logs.lock() else {
            return Err(tool_err("TAB_UNAVAILABLE", "网络日志锁异常"));
        };
        let filtered: Vec<NetworkLogEntry> = guard
            .iter()
            .filter(|e| {
                if only_errors && e.ok && e.status_code < 400 && e.error.is_empty() {
                    return false;
                }
                if !needle.is_empty() && !e.url.to_lowercase().contains(&needle) {
                    return false;
                }
                true
            })
            .cloned()
            .collect();
        let total = filtered.len();
        let start = total.saturating_sub(limit);
        let slice = filtered[start..].to_vec();
        if clear {
            guard.clear();
        }
        (total, slice)
    };

    if preview_len > 0 {
        if let Ok((wv, _)) = ctx.project_page.get_tab_webview(&ctx.app, &meta.id) {
            for entry in &mut selected {
                if !entry.body_captured && !entry.cdp_request_id.is_empty() {
                    if let Ok((body, is_b64)) =
                        webview2_cdp::get_network_response_body(&wv, &entry.cdp_request_id).await
                    {
                        if !is_b64 {
                            entry.body_length = body.len();
                            entry.response_body = body;
                            entry.body_captured = true;
                        }
                    }
                }
            }
        }
    }

    let entries: Vec<Value> = selected
        .into_iter()
        .map(|e| {
            let mut obj = json!({
                "id": e.id,
                "method": e.method,
                "url": e.url,
                "resourceType": e.resource_type,
                "statusCode": e.status_code,
                "ok": e.ok,
                "durationMs": e.duration_ms,
                "error": e.error,
                "timestamp": e.timestamp,
                "contentType": e.content_type,
                "bodyCaptured": e.body_captured,
                "bodyLength": e.body_length,
            });
            if include_headers {
                obj["requestHeaders"] = e.request_headers;
                obj["responseHeaders"] = e.response_headers;
            }
            if preview_len > 0 && !e.response_body.is_empty() {
                let preview: String = e.response_body.chars().take(preview_len).collect();
                obj["bodyPreview"] = json!(preview);
            }
            obj
        })
        .collect();

    Ok(json!({
        "tabId": meta.id,
        "url": meta.url,
        "title": meta.title,
        "cdpNetworkEnabled": true,
        "totalCount": total_count,
        "entries": entries,
        "truncated": total_count > entries.len(),
    }))
}

/// `browser_evaluate` 的执行世界。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum EvalWorld {
    Isolated,
    Main,
}

impl EvalWorld {
    fn as_str(self) -> &'static str {
        match self {
            Self::Isolated => "isolated",
            Self::Main => "main",
        }
    }
}

/// 解析 `world` 字符串取值；空串默认隔离世界，非法值明确报错。
fn parse_eval_world(raw: &str) -> Result<EvalWorld, String> {
    match raw.trim().to_ascii_lowercase().as_str() {
        "" | "isolated" => Ok(EvalWorld::Isolated),
        "main" => Ok(EvalWorld::Main),
        other => Err(tool_err(
            "INVALID_ARGUMENT",
            format!("world 取值无效：{other}，仅支持 isolated 或 main"),
        )),
    }
}

/// 从工具入参提取并校验 `world`；非字符串类型按 `INVALID_ARGUMENT` 拒绝。
fn parse_eval_world_arg(args: &Value) -> Result<EvalWorld, String> {
    match args.get("world") {
        None | Some(Value::Null) => Ok(EvalWorld::Isolated),
        Some(Value::String(s)) => parse_eval_world(s),
        Some(other) => Err(tool_err(
            "INVALID_ARGUMENT",
            format!("world 必须是字符串（isolated 或 main），实际为：{other}"),
        )),
    }
}

fn build_evaluate_script(code: &str, as_function_body: bool, inject_sdk: bool) -> String {
    let runner = if as_function_body {
        format!("await (async function () {{\n{code}\n}})()")
    } else {
        format!("await (async () => (\n{code}\n))()")
    };
    let sdk_prefix = if inject_sdk {
        format!("{SCRIPT_COMMON}\n{SCRIPT_SNAPSHOT_LIB}\n{SCRIPT_EVAL_SDK}\n")
    } else {
        String::new()
    };
    format!(
        r#"(async function () {{
{sdk_prefix}  try {{
    const value = {runner};
    let json;
    try {{ json = JSON.stringify(value); }} catch {{ json = JSON.stringify(String(value)); }}
    if (json === undefined) json = 'undefined';
    const truncated = json.length > 16000;
    return {{
      ok: true,
      valueType: value === null ? 'null' : typeof value,
      json: truncated ? json.slice(0, 16000) + '...(truncated)' : json,
      truncated,
      url: window.location.href,
      title: document.title,
    }};
  }} catch (error) {{
    return {{ ok: false, error: error && error.message ? error.message : String(error), url: window.location.href, title: document.title }};
  }}
}})()"#
    )
}

async fn eval_script_in_world(
    wv: &tauri::Webview,
    world: EvalWorld,
    script: &str,
    timeout_ms: u64,
) -> Result<Value, String> {
    match world {
        EvalWorld::Isolated => webview2_cdp::eval_js_isolated(wv, script, timeout_ms).await,
        EvalWorld::Main => webview2_cdp::eval_js(wv, script, timeout_ms).await,
    }
}

async fn tool_evaluate(ctx: &BrowserMcpContext, args: &Value) -> Result<Value, String> {
    ctx.project_page
        .ensure_automation_ready(&ctx.app)
        .await
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
    let code = arg_str(args, "expression");
    if code.is_empty() {
        return Err(tool_err("INVALID_ARGUMENT", "expression 不能为空"));
    }
    let world = parse_eval_world_arg(args)?;
    let dialog_policy = parse_dialog_policy(&arg_str(args, "dialogAction"))?;
    let inject_sdk = matches!(world, EvalWorld::Isolated);
    let settings = ctx.project_page.browser_settings();
    let session_id = arg_str(args, "sessionId");
    if session_id.is_empty() && settings.confirm_sensitive_actions {
        return Err(tool_err(
            "CONFIRMATION_REQUIRED",
            "安全策略已开启「敏感操作前确认」：在页面中执行自定义脚本（browser_evaluate）前请先向用户确认。",
        ));
    }
    let eval_timeout_ms = settings.action_timeout_ms();
    let tab_id_arg = arg_str(args, "tabId");
    let meta = ctx
        .project_page
        .resolve_automation_tab(&ctx.app, Some(&tab_id_arg), &session_id)
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;

    with_agent_tab(ctx, &meta.id, dialog_policy, || async {
        let (wv, _) = ctx
            .project_page
            .get_tab_webview(&ctx.app, &meta.id)
            .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;

        // 先尝试按表达式求值，若包含多条语句则回退为 async 函数体；仅隔离世界注入 lx SDK，避免污染主世界全局
        let expr_wrapped = build_evaluate_script(&code, false, inject_sdk);
        let res = match eval_script_in_world(&wv, world, &expr_wrapped, eval_timeout_ms).await {
            Ok(v) => v,
            Err(_) => {
                let fn_wrapped = build_evaluate_script(&code, true, inject_sdk);
                eval_script_in_world(&wv, world, &fn_wrapped, eval_timeout_ms)
                    .await
                    .map_err(|e| tool_err("INVALID_ARGUMENT", e))?
            }
        };

        if !res.get("ok").and_then(Value::as_bool).unwrap_or(false) {
            let msg = res
                .get("error")
                .and_then(Value::as_str)
                .unwrap_or("脚本求值失败");
            return Err(tool_err("INVALID_ARGUMENT", msg));
        }

        let raw_json = res.get("json").and_then(Value::as_str).unwrap_or("null");
        let parsed_val: Value =
            serde_json::from_str(raw_json).unwrap_or_else(|_| Value::String(raw_json.to_string()));
        Ok(json!({
            "ok": true,
            "type": res.get("valueType").and_then(Value::as_str).unwrap_or("unknown"),
            "value": parsed_val,
            "truncated": res.get("truncated").and_then(Value::as_bool).unwrap_or(false),
            "world": world.as_str(),
            "lxAvailable": inject_sdk,
            "tabId": meta.id,
            "url": res.get("url").and_then(Value::as_str).unwrap_or(&meta.url),
            "title": res.get("title").and_then(Value::as_str).unwrap_or(&meta.title),
        }))
    })
    .await
}

fn cdp_key_spec(raw_key: &str) -> Result<(String, String, i64, Option<String>), String> {
    let k = raw_key.trim();
    if k.is_empty() {
        return Err(tool_err("UNSUPPORTED_KEY", "key 不能为空"));
    }
    let spec = match k {
        "Enter" | "Return" => ("Enter", "Enter", 13, Some("\r")),
        "Escape" | "Esc" => ("Escape", "Escape", 27, None),
        "Tab" => ("Tab", "Tab", 9, None),
        "Backspace" => ("Backspace", "Backspace", 8, None),
        "Delete" | "Del" => ("Delete", "Delete", 46, None),
        "ArrowUp" | "Up" => ("ArrowUp", "ArrowUp", 38, None),
        "ArrowDown" | "Down" => ("ArrowDown", "ArrowDown", 40, None),
        "ArrowLeft" | "Left" => ("ArrowLeft", "ArrowLeft", 37, None),
        "ArrowRight" | "Right" => ("ArrowRight", "ArrowRight", 39, None),
        "Home" => ("Home", "Home", 36, None),
        "End" => ("End", "End", 35, None),
        "PageUp" => ("PageUp", "PageUp", 33, None),
        "PageDown" => ("PageDown", "PageDown", 34, None),
        "Space" | " " => (" ", "Space", 32, Some(" ")),
        _ if k.starts_with('F') && k[1..].parse::<i64>().is_ok() => {
            let n = k[1..].parse::<i64>().unwrap_or(1);
            if (1..=24).contains(&n) {
                return Ok((k.to_string(), k.to_string(), 111 + n, None));
            }
            return Err(tool_err("UNSUPPORTED_KEY", format!("不支持的键名：{k}")));
        }
        _ if k.chars().count() == 1 => {
            let ch = k.chars().next().unwrap();
            let vk = ch.to_ascii_uppercase() as i64;
            let code = if ch.is_ascii_alphabetic() {
                format!("Key{}", ch.to_ascii_uppercase())
            } else if ch.is_ascii_digit() {
                format!("Digit{ch}")
            } else {
                String::new()
            };
            return Ok((k.to_string(), code, vk, Some(k.to_string())));
        }
        _ => return Err(tool_err("UNSUPPORTED_KEY", format!("不支持的键名：{k}"))),
    };
    Ok((
        spec.0.to_string(),
        spec.1.to_string(),
        spec.2,
        spec.3.map(str::to_string),
    ))
}

fn modifiers_mask(modifiers: &[String]) -> i64 {
    let mut mask = 0i64;
    for m in modifiers {
        match m.trim().to_lowercase().as_str() {
            "alt" => mask |= 1,
            "control" | "ctrl" => mask |= 2,
            "meta" | "cmd" | "command" | "super" => mask |= 4,
            "shift" => mask |= 8,
            _ => {}
        }
    }
    mask
}

async fn dispatch_key_cdp(
    wv: &tauri::Webview,
    raw_key: &str,
    modifiers: &[String],
) -> Result<(), String> {
    let (key, code, vk, text) = cdp_key_spec(raw_key)?;
    let mask = modifiers_mask(modifiers);
    let mut down = json!({
        "type": if text.is_some() && mask == 0 { "keyDown" } else { "rawKeyDown" },
        "key": key,
        "code": code,
        "windowsVirtualKeyCode": vk,
        "nativeVirtualKeyCode": vk,
        "modifiers": mask,
    });
    if let Some(ref t) = text {
        if mask == 0 {
            down["text"] = json!(t);
            down["unmodifiedText"] = json!(t);
        }
    }
    webview2_cdp::call_cdp(wv, "Input.dispatchKeyEvent", down, 5000).await?;
    let up = json!({
        "type": "keyUp",
        "key": key,
        "code": code,
        "windowsVirtualKeyCode": vk,
        "nativeVirtualKeyCode": vk,
        "modifiers": mask,
    });
    webview2_cdp::call_cdp(wv, "Input.dispatchKeyEvent", up, 5000).await?;
    Ok(())
}

async fn tool_press_key(ctx: &BrowserMcpContext, args: &Value) -> Result<Value, String> {
    ctx.project_page
        .ensure_automation_ready(&ctx.app)
        .await
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
    let raw_key = arg_str(args, "key");
    let _ = cdp_key_spec(&raw_key)?;
    let modifiers: Vec<String> = args
        .get("modifiers")
        .and_then(Value::as_array)
        .map(|arr| {
            arr.iter()
                .filter_map(Value::as_str)
                .map(str::to_string)
                .collect()
        })
        .unwrap_or_default();
    let raw_ref = arg_str(args, "ref");
    let raw_selector = arg_str(args, "selector");

    let session_id = arg_str(args, "sessionId");
    let tab_id_arg = arg_str(args, "tabId");
    let meta = ctx
        .project_page
        .resolve_automation_tab(&ctx.app, Some(&tab_id_arg), &session_id)
        .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;

    with_agent_tab(ctx, &meta.id, DialogPolicy::Unspecified, || async {
        let (wv, _) = ctx
            .project_page
            .get_tab_webview(&ctx.app, &meta.id)
            .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
        if !raw_ref.is_empty() || !raw_selector.is_empty() {
            let focused = run_page_script(
                &wv,
                SCRIPT_FOCUS,
                &json!({ "rawRef": raw_ref, "rawSelector": raw_selector }),
                5000,
            )
            .await
            .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
            if !focused.get("ok").and_then(Value::as_bool).unwrap_or(false) {
                let code = if focused
                    .get("staleRef")
                    .and_then(Value::as_bool)
                    .unwrap_or(false)
                {
                    "REF_STALE"
                } else {
                    "TARGET_NOT_FOUND"
                };
                return Err(tool_err(
                    code,
                    focused
                        .get("error")
                        .and_then(Value::as_str)
                        .unwrap_or("聚焦元素失败"),
                ));
            }
        }
        dispatch_key_cdp(&wv, &raw_key, &modifiers).await?;
        let latest = ctx.project_page.get_tab_meta(&meta.id).unwrap_or(meta.clone());
        Ok(json!({
            "ok": true,
            "key": raw_key,
            "modifiers": modifiers,
            "channel": "cdp",
            "tabId": latest.id,
            "url": latest.url,
            "title": latest.title,
        }))
    })
    .await
}



/// 子步骤自己写的文本参数（缺失与空串同义）。
///
/// batch 只在这些值为空时才补顶层默认值：子步骤显式给的值一律优先。
fn step_arg_str<'a>(step: &'a Value, key: &str) -> &'a str {
    step.get("args")
        .and_then(|args| args.get(key))
        .and_then(Value::as_str)
        .map(str::trim)
        .unwrap_or("")
}

const MAX_BATCH_PLAIN_STEPS: usize = 100;
const MAX_BATCH_TEMPLATE_STEPS: usize = 30;
const MAX_BATCH_ITEMS: usize = 100;
const MAX_BATCH_EXPANDED_STEPS: usize = 300;
const MAX_ITEM_RESULT_CHARS: usize = 400;

/// 只要有一个子步骤没写 `tabId`，batch 开头就要解析一次默认标签页。
fn batch_needs_default_tab(actions: &[Value]) -> bool {
    actions.iter().any(|step| step_arg_str(step, "tabId").is_empty())
}

/// 把 batch 顶层的默认标签页、会话、弹窗策略与观察开关补到单个子步骤入参上。
fn bind_step_defaults(
    step: &Value,
    default_tab_id: &str,
    session_id: &str,
    dialog_action: &str,
) -> Map<String, Value> {
    let mut step_args = step
        .get("args")
        .and_then(Value::as_object)
        .cloned()
        .unwrap_or_default();
    if !default_tab_id.is_empty() && step_arg_str(step, "tabId").is_empty() {
        step_args.insert("tabId".to_string(), json!(default_tab_id));
    }
    if !session_id.is_empty() && step_arg_str(step, "sessionId").is_empty() {
        step_args.insert("sessionId".to_string(), json!(session_id));
    }
    if !dialog_action.is_empty() && step_arg_str(step, "dialogAction").is_empty() {
        step_args.insert("dialogAction".to_string(), json!(dialog_action));
    }
    if !step_args.contains_key("returnSnapshot") {
        step_args.insert("returnSnapshot".to_string(), json!(false));
    }
    step_args
}

fn validate_batch_step_tool(idx: usize, step: &Value) -> Result<String, String> {
    let tool_name = arg_str(step, "tool");
    if tool_name.is_empty()
        || tool_name == "browser_batch"
        || tool_name == "browser_tabs"
        || !tool_name.starts_with("browser_")
    {
        return Err(tool_err(
            "INVALID_ARGUMENT",
            format!("第 {} 步工具名无效或不允许在 batch 中调用：{tool_name}", idx + 1),
        ));
    }
    Ok(tool_name)
}

/// 仅允许 `index`、`item`、`json:item`、`key`、`json:key` 及点分路径，避免误匹配 JS 代码中的花括号。
fn is_valid_placeholder_key(raw: &str) -> bool {
    let key = raw.strip_prefix("json:").unwrap_or(raw);
    !key.is_empty()
        && key
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'_' | b'-' | b'.'))
}

fn lookup_item_key<'a>(item: &'a Value, key: &str) -> Option<&'a Value> {
    if let Some(direct) = item.as_object().and_then(|obj| obj.get(key)) {
        return Some(direct);
    }
    if !key.contains('.') {
        return None;
    }
    let mut cur = item;
    for seg in key.split('.') {
        cur = cur.as_object()?.get(seg)?;
    }
    Some(cur)
}

fn resolve_placeholder_value(
    expr: &str,
    item: &Value,
    index: usize,
) -> Result<(Value, bool), String> {
    let (as_json, key) = match expr.strip_prefix("json:") {
        Some(k) => (true, k),
        None => (false, expr),
    };
    let resolved = match key {
        "index" => json!(index),
        "item" => item.clone(),
        _ => lookup_item_key(item, key).cloned().ok_or_else(|| {
            tool_err(
                "INVALID_ARGUMENT",
                format!("第 {} 项缺少模板变量：{key}", index + 1),
            )
        })?,
    };
    Ok((resolved, as_json))
}

fn format_embedded_placeholder(val: &Value, as_json: bool) -> String {
    if as_json {
        return serde_json::to_string(val).unwrap_or_else(|_| "null".to_string());
    }
    match val {
        Value::String(s) => s.clone(),
        Value::Null => String::new(),
        other => other.to_string(),
    }
}

fn render_batch_template_str(s: &str, item: &Value, index: usize) -> Result<Value, String> {
    if let Some(inner) = s.strip_prefix("{{").and_then(|rest| rest.strip_suffix("}}")) {
        if !inner.contains("{{") && !inner.contains("}}") {
            let trimmed = inner.trim();
            if is_valid_placeholder_key(trimmed) {
                let (val, as_json) = resolve_placeholder_value(trimmed, item, index)?;
                return if as_json {
                    Ok(Value::String(
                        serde_json::to_string(&val).unwrap_or_else(|_| "null".to_string()),
                    ))
                } else {
                    Ok(val)
                };
            }
        }
    }

    let mut out = String::with_capacity(s.len());
    let mut cursor = 0;
    while let Some(rel_start) = s[cursor..].find("{{") {
        let start = cursor + rel_start;
        out.push_str(&s[cursor..start]);
        let after_open = start + 2;
        let Some(rel_end) = s[after_open..].find("}}") else {
            out.push_str(&s[start..]);
            cursor = s.len();
            break;
        };
        let end = after_open + rel_end;
        let inner = s[after_open..end].trim();
        if is_valid_placeholder_key(inner) {
            let (val, as_json) = resolve_placeholder_value(inner, item, index)?;
            out.push_str(&format_embedded_placeholder(&val, as_json));
            cursor = end + 2;
        } else {
            out.push_str("{{");
            cursor = after_open;
        }
    }
    if cursor < s.len() {
        out.push_str(&s[cursor..]);
    }
    Ok(Value::String(out))
}

fn render_batch_template(val: &Value, item: &Value, index: usize) -> Result<Value, String> {
    match val {
        Value::String(s) => render_batch_template_str(s, item, index),
        Value::Array(arr) => arr
            .iter()
            .map(|v| render_batch_template(v, item, index))
            .collect::<Result<Vec<_>, _>>()
            .map(Value::Array),
        Value::Object(map) => map
            .iter()
            .map(|(k, v)| Ok((k.clone(), render_batch_template(v, item, index)?)))
            .collect::<Result<Map<String, Value>, String>>()
            .map(Value::Object),
        other => Ok(other.clone()),
    }
}

fn expand_batch_items(
    actions: &[Value],
    items: &[Value],
    default_tab_id: &str,
    session_id: &str,
    dialog_action: &str,
) -> Result<Vec<Vec<(String, Value)>>, String> {
    if items.is_empty() {
        return Err(tool_err("INVALID_ARGUMENT", "items 不能为空"));
    }
    if items.len() > MAX_BATCH_ITEMS {
        return Err(tool_err(
            "INVALID_ARGUMENT",
            format!("items 最多支持 {MAX_BATCH_ITEMS} 项"),
        ));
    }
    if actions.len() > MAX_BATCH_TEMPLATE_STEPS {
        return Err(tool_err(
            "INVALID_ARGUMENT",
            format!("使用 items 时 actions 模板最多支持 {MAX_BATCH_TEMPLATE_STEPS} 步"),
        ));
    }
    let total_steps = items.len().saturating_mul(actions.len());
    if total_steps > MAX_BATCH_EXPANDED_STEPS {
        return Err(tool_err(
            "INVALID_ARGUMENT",
            format!("items × actions 展开后最多支持 {MAX_BATCH_EXPANDED_STEPS} 步，当前为 {total_steps} 步"),
        ));
    }

    let mut template_tools = Vec::with_capacity(actions.len());
    for (idx, step) in actions.iter().enumerate() {
        template_tools.push(validate_batch_step_tool(idx, step)?);
    }

    let mut expanded = Vec::with_capacity(items.len());
    for (item_idx, item) in items.iter().enumerate() {
        let mut item_steps = Vec::with_capacity(actions.len());
        for (step_idx, step) in actions.iter().enumerate() {
            let rendered_step = render_batch_template(step, item, item_idx)?;
            let step_args =
                bind_step_defaults(&rendered_step, default_tab_id, session_id, dialog_action);
            item_steps.push((template_tools[step_idx].clone(), Value::Object(step_args)));
        }
        expanded.push(item_steps);
    }
    Ok(expanded)
}

fn truncate_chars(s: &str, max_chars: usize) -> String {
    if s.chars().count() <= max_chars {
        return s.to_string();
    }
    let mut out: String = s.chars().take(max_chars).collect();
    out.push_str("...");
    out
}

/// 数据驱动模式下只提取每项最有意义的结果摘要，避免 100 项重复回传 URL/title 撑爆上下文。
fn summarize_item_step_value(res: &Value) -> Option<Value> {
    let candidate = res
        .get("value")
        .or_else(|| res.get("textExcerpt"))
        .or_else(|| res.get("valueLength"))?;
    if candidate.is_null() {
        return None;
    }
    match candidate {
        Value::String(s) => Some(Value::String(truncate_chars(s, MAX_ITEM_RESULT_CHARS))),
        other => {
            let serialized = serde_json::to_string(other).unwrap_or_default();
            if serialized.chars().count() > MAX_ITEM_RESULT_CHARS {
                Some(Value::String(truncate_chars(&serialized, MAX_ITEM_RESULT_CHARS)))
            } else {
                Some(other.clone())
            }
        }
    }
}

async fn tool_batch(ctx: &BrowserMcpContext, args: &Value) -> Result<Value, String> {
    let Some(actions) = args.get("actions").and_then(Value::as_array) else {
        return Err(tool_err("INVALID_ARGUMENT", "actions 不能为空"));
    };
    if actions.is_empty() {
        return Err(tool_err("INVALID_ARGUMENT", "actions 不能为空"));
    }

    let items_opt = match args.get("items") {
        None | Some(Value::Null) => None,
        Some(Value::Array(arr)) => Some(arr.as_slice()),
        Some(_) => return Err(tool_err("INVALID_ARGUMENT", "items 必须是数组")),
    };
    if items_opt.is_none() && actions.len() > MAX_BATCH_PLAIN_STEPS {
        return Err(tool_err(
            "INVALID_ARGUMENT",
            format!("actions 最多支持 {MAX_BATCH_PLAIN_STEPS} 步"),
        ));
    }

    let stop_on_error = arg_bool(args, "stopOnError", true);
    let default_delay = arg_i64(args, "defaultDelayMs", 30, 0, 5000) as u64;
    let snapshot_at_end = arg_bool(args, "snapshotAtEnd", true);
    let explicit_tab_id = arg_str(args, "tabId");
    let session_id = arg_str(args, "sessionId");
    let dialog_action = arg_str(args, "dialogAction");
    // 顶层取值先校验：非法值就在动手前明确失败，不等子步骤逐个报错。
    parse_dialog_policy(&dialog_action)?;
    // 默认标签页只在 batch 开头解析一次：子步骤各自解析会各自开空白页，
    // 顶层 `tabId` 也会以空串返回，模型无从知道自己在哪个页面上。
    let default_tab_id = if batch_needs_default_tab(actions) {
        ctx.project_page
            .ensure_automation_ready(&ctx.app)
            .await
            .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?;
        ctx.project_page
            .resolve_automation_tab(&ctx.app, Some(&explicit_tab_id), &session_id)
            .map_err(|e| tool_err("TAB_UNAVAILABLE", e))?
            .id
    } else {
        explicit_tab_id
    };

    if let Some(items) = items_opt {
        let expanded = expand_batch_items(
            actions,
            items,
            &default_tab_id,
            &session_id,
            &dialog_action,
        )?;
        let total_items = expanded.len();
        let mut item_results = Vec::with_capacity(total_items);
        let mut succeeded_items = 0usize;
        let mut failed_items = 0usize;
        let mut completed_steps = 0usize;
        let mut latest_images: Option<Value> = None;
        let mut last_tab_id = default_tab_id;

        'outer: for (item_idx, steps) in expanded.into_iter().enumerate() {
            let mut last_value: Option<Value> = None;
            let mut item_failed: Option<(usize, String, String)> = None;
            for (step_idx, (tool_name, step_args)) in steps.into_iter().enumerate() {
                match dispatch_tool(ctx, &tool_name, step_args).await {
                    Ok(mut res) => {
                        completed_steps += 1;
                        if let Some(tid) = res.get("tabId").and_then(Value::as_str) {
                            last_tab_id = tid.to_string();
                        }
                        if let Some(imgs) = res.as_object_mut().and_then(|o| o.remove("images")) {
                            latest_images = Some(imgs);
                        }
                        if let Some(val) = summarize_item_step_value(&res) {
                            last_value = Some(val);
                        }
                    }
                    Err(err) => {
                        item_failed = Some((step_idx + 1, tool_name, err));
                        break;
                    }
                }
                if default_delay > 0 {
                    tokio::time::sleep(Duration::from_millis(default_delay)).await;
                }
            }

            if let Some((failed_step, failed_tool, err)) = item_failed {
                failed_items += 1;
                item_results.push(json!({
                    "index": item_idx,
                    "ok": false,
                    "failedStep": failed_step,
                    "tool": failed_tool,
                    "error": err,
                }));
                if stop_on_error {
                    break 'outer;
                }
            } else {
                succeeded_items += 1;
                let mut entry = json!({
                    "index": item_idx,
                    "ok": true,
                });
                if let Some(val) = last_value {
                    entry["value"] = val;
                }
                item_results.push(entry);
            }
        }

        let all_ok = failed_items == 0;
        let mut out = json!({
            "ok": all_ok,
            "mode": "items",
            "totalItems": total_items,
            "succeededItems": succeeded_items,
            "failedItems": failed_items,
            "completedSteps": completed_steps,
            "itemResults": item_results,
            "tabId": last_tab_id,
        });
        if let Some(imgs) = latest_images {
            out["images"] = imgs;
        }
        if snapshot_at_end && all_ok && !last_tab_id.is_empty() {
            if let Ok((wv, _)) = ctx.project_page.get_tab_webview(&ctx.app, &last_tab_id) {
                if let Some(snap) = capture_snapshot(&wv, 40, true).await {
                    out["snapshot"] = snap;
                }
            }
        }
        return Ok(out);
    }

    let mut validated = Vec::with_capacity(actions.len());
    for (idx, step) in actions.iter().enumerate() {
        let tool_name = validate_batch_step_tool(idx, step)?;
        let step_args = bind_step_defaults(step, &default_tab_id, &session_id, &dialog_action);
        validated.push((tool_name, Value::Object(step_args)));
    }

    let mut results = Vec::new();
    let mut latest_images: Option<Value> = None;
    let mut last_tab_id = default_tab_id;

    for (idx, (tool_name, step_args)) in validated.into_iter().enumerate() {
        match dispatch_tool(ctx, &tool_name, step_args).await {
            Ok(mut res) => {
                if let Some(tid) = res.get("tabId").and_then(Value::as_str) {
                    last_tab_id = tid.to_string();
                }
                if let Some(imgs) = res.as_object_mut().and_then(|o| o.remove("images")) {
                    latest_images = Some(imgs);
                }
                results.push(json!({
                    "step": idx + 1,
                    "tool": tool_name,
                    "ok": true,
                    "result": res,
                }));
            }
            Err(err) => {
                results.push(json!({
                    "step": idx + 1,
                    "tool": tool_name,
                    "ok": false,
                    "error": err,
                }));
                if stop_on_error {
                    break;
                }
            }
        }
        if default_delay > 0 {
            tokio::time::sleep(Duration::from_millis(default_delay)).await;
        }
    }

    let all_ok = results
        .iter()
        .all(|r| r.get("ok").and_then(Value::as_bool).unwrap_or(false));
    let mut out = json!({
        "ok": all_ok,
        "completedSteps": results.len(),
        "results": results,
        "tabId": last_tab_id,
    });
    if let Some(imgs) = latest_images {
        out["images"] = imgs;
    }
    if snapshot_at_end && all_ok && !last_tab_id.is_empty() {
        if let Ok((wv, _)) = ctx.project_page.get_tab_webview(&ctx.app, &last_tab_id) {
            if let Some(snap) = capture_snapshot(&wv, 40, true).await {
                out["snapshot"] = snap;
            }
        }
    }
    Ok(out)
}

// =============================================================================
// Design 画布工具实现
// =============================================================================

async fn tool_design_get_state(ctx: &BrowserMcpContext) -> Result<Value, String> {
    ctx.design_mcp
        .get_state(&ctx.app)
        .await
        .map_err(|e| tool_err(e.code.as_deref().unwrap_or("DESIGN_UNAVAILABLE"), e.message))
}

async fn tool_design_capture(ctx: &BrowserMcpContext, args: &Value) -> Result<Value, String> {
    let full_page = arg_bool(args, "fullPage", false);
    let save_dir = arg_str(args, "saveDir");
    let save_dir_opt = if save_dir.is_empty() {
        None
    } else {
        Some(save_dir.as_str())
    };
    ctx.design_mcp
        .capture(&ctx.app, args.get("viewports"), full_page, save_dir_opt)
        .await
        .map_err(|e| tool_err(e.code.as_deref().unwrap_or("DESIGN_UNAVAILABLE"), e.message))
}

async fn tool_design_resolve_comment(
    ctx: &BrowserMcpContext,
    args: &Value,
) -> Result<Value, String> {
    let comment_id = arg_str(args, "commentId");
    let all = arg_bool(args, "all", false);
    let cid = if comment_id.is_empty() {
        None
    } else {
        Some(comment_id.as_str())
    };
    ctx.design_mcp
        .resolve_comment(&ctx.app, cid, all)
        .await
        .map_err(|e| tool_err(e.code.as_deref().unwrap_or("DESIGN_UNAVAILABLE"), e.message))
}

// =============================================================================
// 16 个内置浏览器（13）与 Design 画布（3）MCP 工具定义
// =============================================================================

fn dialog_action_schema() -> Value {
    json!({
        "type": "string",
        "enum": ["dismiss", "accept"],
        "description": "How to handle JS alert/confirm/prompt/beforeunload dialogs during this call. Defaults to dismiss."
    })
}

fn build_tool_definitions() -> Vec<McpToolDefinition> {
    vec![
        McpToolDefinition {
            name: "browser_navigate".to_string(),
            description: "Navigate the built-in desktop browser (goto/back/forward/reload). Waits for load and returns a compact hierarchical tree snapshot with refs by default; do not follow with redundant browser_query or browser_wait.".to_string(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "action": { "type": "string", "enum": ["goto", "back", "forward", "reload"], "description": "Navigation action. Defaults to goto." },
                    "url": { "type": "string", "description": "Target http/https URL (required when action is goto)." },
                    "tabId": { "type": "string", "description": "Optional tab ID. Defaults to the active tab." },
                    "newTab": { "type": "boolean", "description": "Force opening a brand-new tab. Defaults to false." },
                    "waitUntilLoad": { "type": "boolean", "description": "Wait for page load completion. Defaults to true." },
                    "waitTimeoutMs": { "type": "integer", "minimum": 1, "maximum": 120000, "description": "Load wait timeout in milliseconds (defaults to the configured action timeout, max 120000)." },
                    "returnSnapshot": { "type": "boolean", "description": "Include a compact tree snapshot with refs after load completes. Defaults to true." }
                }
            }),
        },
        McpToolDefinition {
            name: "browser_click".to_string(),
            description: "Click, hover, or drag an element in the built-in browser (penetrates open Shadow DOM and same-origin iframes) by ref, semantic role/text/within scope, CSS selector, or viewport coordinates (x, y).".to_string(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "ref": { "type": "string", "description": "Element ref from any snapshot (e.g. \"e3\"). Preferred when available." },
                    "selector": { "type": "string", "description": "Optional CSS selector." },
                    "role": { "type": "string", "description": "Optional semantic role filter (e.g. button, tab, link, menuitem, checkbox)." },
                    "text": { "type": "string", "description": "Optional visible text/label substring to match clickable elements." },
                    "within": { "type": "string", "description": "Optional container ref (e.g. \"e8\") or CSS selector to scope matching (e.g. a dialog or table row)." },
                    "x": { "type": "integer", "minimum": 0, "description": "Optional viewport X coordinate (pixels)." },
                    "y": { "type": "integer", "minimum": 0, "description": "Optional viewport Y coordinate (pixels)." },
                    "button": { "type": "string", "enum": ["left", "right", "middle"], "description": "Mouse button. Defaults to left." },
                    "clickCount": { "type": "integer", "minimum": 1, "maximum": 3, "description": "Number of clicks (1-3). Defaults to 1." },
                    "dragTo": {
                        "type": "object",
                        "properties": {
                            "x": { "type": "integer", "minimum": 0 },
                            "y": { "type": "integer", "minimum": 0 }
                        },
                        "required": ["x", "y"]
                    },
                    "index": { "type": "integer", "minimum": 0, "description": "Zero-based index when multiple visible elements match." },
                    "hoverOnly": { "type": "boolean", "description": "Move mouse over the element without clicking." },
                    "waitForNavigation": { "type": "boolean", "description": "Wait briefly for a navigation started by this click." },
                    "returnSnapshot": { "type": "boolean", "description": "Include a delta tree snapshot of elements changed since the last snapshot." },
                    "dialogAction": dialog_action_schema(),
                    "tabId": { "type": "string", "description": "Optional tab ID. Defaults to the active tab." }
                }
            }),
        },
        McpToolDefinition {
            name: "browser_fill".to_string(),
            description: "Fill one input/textarea/contenteditable/select (by ref, label, placeholder, or selector), batch-fill an entire form via fields[], or omit locators to type directly into the currently focused element/canvas.".to_string(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "ref": { "type": "string", "description": "Element ref from a snapshot." },
                    "selector": { "type": "string", "description": "Optional CSS selector." },
                    "label": { "type": "string", "description": "Optional accessible label substring (matches <label>, aria-label, aria-labelledby)." },
                    "placeholder": { "type": "string", "description": "Optional placeholder substring." },
                    "within": { "type": "string", "description": "Optional container ref or CSS selector to scope form matching." },
                    "value": { "type": "string", "description": "Text value to fill (or option value/label for <select>). When no locator is provided, types into the currently focused element." },
                    "fields": {
                        "type": "array",
                        "minItems": 1,
                        "maxItems": 20,
                        "description": "Batch-fill multiple form fields in a single call.",
                        "items": {
                            "type": "object",
                            "properties": {
                                "ref": { "type": "string" },
                                "selector": { "type": "string" },
                                "label": { "type": "string" },
                                "placeholder": { "type": "string" },
                                "within": { "type": "string" },
                                "index": { "type": "integer", "minimum": 0 },
                                "value": { "type": "string" },
                                "clear": { "type": "boolean" }
                            },
                            "required": ["value"]
                        }
                    },
                    "index": { "type": "integer", "minimum": 0 },
                    "clear": { "type": "boolean", "description": "Clear existing content before filling. Defaults to true." },
                    "delayMs": { "type": "integer", "minimum": 0, "maximum": 500, "description": "Optional per-character typing delay in milliseconds." },
                    "submit": { "type": "boolean", "description": "Dispatch Enter key and submit enclosing form after filling." },
                    "returnSnapshot": { "type": "boolean" },
                    "dialogAction": dialog_action_schema(),
                    "tabId": { "type": "string" }
                }
            }),
        },
        McpToolDefinition {
            name: "browser_query".to_string(),
            description: "Capture a compact hierarchical semantic snapshot (default format=\"tree\", penetrating open Shadow DOM and same-origin iframes) with stable ref IDs, container hierarchy (dialog/form/table/row), states, scroll info, and text excerpt.".to_string(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "format": { "type": "string", "enum": ["tree", "json"], "description": "Output format. Defaults to compact indented \"tree\"; use \"json\" for raw structured element objects." },
                    "within": { "type": "string", "description": "Optional container ref or CSS selector to scope the snapshot (e.g. a dialog or form)." },
                    "selector": { "type": "string", "description": "Optional CSS selector filter." },
                    "onlyInViewport": { "type": "boolean", "description": "Only include elements currently intersecting the viewport." },
                    "limit": { "type": "integer", "minimum": 1, "maximum": 100, "description": "Maximum elements to return (1-100). Defaults to 60." },
                    "includeDetails": { "type": "boolean", "description": "Include raw className and full selectorHint (switches output to json)." },
                    "tabId": { "type": "string" }
                }
            }),
        },
        McpToolDefinition {
            name: "browser_screenshot".to_string(),
            description: "Capture a screenshot of the current built-in browser tab (JPEG quality 80 by default; supports png/webp).".to_string(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "tabId": { "type": "string" },
                    "maxWidth": { "type": "integer", "minimum": 1, "maximum": 4096 },
                    "viewportWidth": { "type": "integer", "minimum": 0, "maximum": 4096 },
                    "viewportHeight": { "type": "integer", "minimum": 1, "maximum": 4096 },
                    "fullPage": { "type": "boolean" },
                    "format": { "type": "string", "enum": ["jpeg", "png", "webp"] },
                    "quality": { "type": "integer", "minimum": 1, "maximum": 100 },
                    "savePath": { "type": "string" }
                }
            }),
        },
        McpToolDefinition {
            name: "browser_tabs".to_string(),
            description: "List, activate, or close tabs in the built-in browser.".to_string(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "action": { "type": "string", "enum": ["list", "activate", "close"] },
                    "tabId": { "type": "string" }
                }
            }),
        },
        McpToolDefinition {
            name: "browser_wait".to_string(),
            description: "Wait for a visible selector, page text, DOM text stability (stableMs for streaming/SPA replies), or a fixed delay.".to_string(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "selector": { "type": "string" },
                    "text": { "type": "string" },
                    "ms": { "type": "integer", "minimum": 1, "maximum": 15000 },
                    "stableMs": { "type": "integer", "minimum": 100, "maximum": 10000, "description": "Wait until matched element (or page body) text stops changing for this many ms. Ideal for streaming AI replies." },
                    "returnText": { "type": "boolean", "description": "Include deduplicated textExcerpt from matched element or body (defaults to true when stableMs is set)." },
                    "timeoutMs": { "type": "integer", "minimum": 1, "maximum": 120000 },
                    "tabId": { "type": "string" }
                }
            }),
        },
        McpToolDefinition {
            name: "browser_scroll".to_string(),
            description: "Scroll the page or a specific scrollable container (down, up, top, bottom, or by pixel amount).".to_string(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "direction": { "type": "string", "enum": ["down", "up", "top", "bottom"] },
                    "amount": { "type": "integer", "minimum": 1, "maximum": 100000 },
                    "selector": { "type": "string" },
                    "returnSnapshot": { "type": "boolean" },
                    "tabId": { "type": "string" }
                }
            }),
        },
        McpToolDefinition {
            name: "browser_console".to_string(),
            description: "Read captured browser console logs (errors, warnings, info) from the built-in browser tab.".to_string(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "level": { "type": "string", "enum": ["all", "error", "warning", "info", "verbose"] },
                    "limit": { "type": "integer", "minimum": 1, "maximum": 200 },
                    "clear": { "type": "boolean" },
                    "tabId": { "type": "string" }
                }
            }),
        },
        McpToolDefinition {
            name: "browser_network".to_string(),
            description: "Read captured HTTP/XHR/Fetch requests from the built-in browser tab, or pass requestId to inspect full headers and response body for a single request.".to_string(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "requestId": { "type": "string", "description": "Optional request ID from a previous browser_network list to fetch full headers/body." },
                    "offset": { "type": "integer", "minimum": 0, "description": "Character offset when reading responseBody via requestId." },
                    "maxLength": { "type": "integer", "minimum": 1, "maximum": 32000, "description": "Maximum responseBody characters when using requestId." },
                    "onlyErrors": { "type": "boolean" },
                    "urlContains": { "type": "string" },
                    "limit": { "type": "integer", "minimum": 1, "maximum": 200 },
                    "clear": { "type": "boolean" },
                    "includeHeaders": { "type": "boolean" },
                    "bodyPreviewLength": { "type": "integer", "minimum": 0, "maximum": 32000 },
                    "tabId": { "type": "string" }
                }
            }),
        },
        McpToolDefinition {
            name: "browser_evaluate".to_string(),
            description: "Run an async JavaScript expression or multi-statement script in the page. Defaults to world=\"isolated\" with built-in `lx` helpers (`lx.ref`, `lx.find`, `lx.findAll`, `lx.click`, `lx.fill`, `lx.waitFor`, `lx.snapshot`, `lx.text`) penetrating Shadow DOM & same-origin iframes; pass world=\"main\" to inspect or invoke page globals without injecting `lx`.".to_string(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "expression": { "type": "string", "description": "JavaScript expression or async function body (can use `await`; `lx.*` helpers are only available when world=\"isolated\")." },
                    "world": { "type": "string", "enum": ["isolated", "main"], "description": "Execution world. Defaults to isolated; main runs in the page global scope without injecting `lx`." },
                    "dialogAction": dialog_action_schema(),
                    "tabId": { "type": "string" }
                },
                "required": ["expression"]
            }),
        },
        McpToolDefinition {
            name: "browser_press_key".to_string(),
            description: "Press a keyboard key (with optional modifiers like control, shift, alt, meta) in the built-in browser page.".to_string(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "key": { "type": "string" },
                    "modifiers": { "type": "array", "items": { "type": "string" } },
                    "ref": { "type": "string" },
                    "selector": { "type": "string" },
                    "tabId": { "type": "string" }
                },
                "required": ["key"]
            }),
        },
        McpToolDefinition {
            name: "browser_batch".to_string(),
            description: "Execute up to 100 sequential browser actions in a single call, or pass `items` (up to 100 rows, max 300 expanded steps) to run `actions` as a parameterized template with `{{key}}`, `{{json:key}}`, `{{index}}`, and `{{item}}` placeholders and compact per-item results.".to_string(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "items": {
                        "type": "array",
                        "minItems": 1,
                        "maxItems": MAX_BATCH_ITEMS,
                        "description": "Optional data rows. When provided, `actions` runs once per item with `{{key}}` / `{{json:key}}` / `{{index}}` / `{{item}}` placeholder substitution (total expanded steps <= 300)."
                    },
                    "actions": {
                        "type": "array",
                        "minItems": 1,
                        "maxItems": MAX_BATCH_PLAIN_STEPS,
                        "items": {
                            "type": "object",
                            "properties": {
                                "tool": {
                                    "type": "string",
                                    "enum": [
                                        "browser_navigate", "browser_click", "browser_fill", "browser_query",
                                        "browser_screenshot", "browser_wait", "browser_scroll",
                                        "browser_console", "browser_network", "browser_evaluate", "browser_press_key"
                                    ]
                                },
                                "args": { "type": "object" }
                            },
                            "required": ["tool"]
                        }
                    },
                    "stopOnError": { "type": "boolean" },
                    "defaultDelayMs": { "type": "integer", "minimum": 0, "maximum": 5000 },
                    "snapshotAtEnd": { "type": "boolean" },
                    "dialogAction": dialog_action_schema(),
                    "tabId": { "type": "string" }
                },
                "required": ["actions"]
            }),
        },
        McpToolDefinition {
            name: "design_get_state".to_string(),
            description: "Read the active Design Canvas state: bound workspace HTML file path, current viewport, selected element selector & computed layout/style summary, CSS tweak variables, and unresolved design comments.".to_string(),
            input_schema: json!({ "type": "object", "properties": {} }),
        },
        McpToolDefinition {
            name: "design_capture".to_string(),
            description: "Capture rendered PNG screenshots of the active Design Canvas across one or more viewports (defaults to desktop 1280x800 and mobile 390x844) for visual self-check after editing.".to_string(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "viewports": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "name": { "type": "string" },
                                "width": { "type": "integer", "minimum": 320, "maximum": 2560 },
                                "height": { "type": "integer", "minimum": 400, "maximum": 2400 }
                            }
                        }
                    },
                    "fullPage": { "type": "boolean" },
                    "saveDir": { "type": "string" }
                }
            }),
        },
        McpToolDefinition {
            name: "design_resolve_comment".to_string(),
            description: "Mark a Design Canvas comment (by commentId) or all unresolved comments (all: true) as resolved after applying design changes.".to_string(),
            input_schema: json!({
                "type": "object",
                "properties": {
                    "commentId": { "type": "string" },
                    "all": { "type": "boolean" }
                }
            }),
        },
    ]
}

#[cfg(test)]
mod tests {
    use super::*;

    /// 本文件源码：用于锁定「两条填值路径都过同一条密码闸门」这一不变量。
    const MODULE_SOURCE: &str = include_str!(concat!(env!("CARGO_MANIFEST_DIR"), "/src/browser_mcp.rs"));

    /// 无定位填值分支的源码片断（从分支注释到结果组装），源码文本断言只在片断内比对，避开测试自身的自指。
    fn focused_fill_branch_source() -> &'static str {
        MODULE_SOURCE
            .split("// 无定位参数")
            .nth(1)
            .and_then(|rest| rest.split("let mut obj = json!").next())
            .expect("应能找到无定位填值分支")
    }

    #[test]
    fn password_fill_gate_needs_switch_and_password_target() {
        assert!(password_fill_blocked(true, true), "开关开启 + 密码框 = 拦截");
        assert!(!password_fill_blocked(true, false), "普通输入框不受拦截");
        assert!(!password_fill_blocked(false, true), "开关关闭时放行");
        assert!(!password_fill_blocked(false, false));
    }

    #[test]
    fn password_criterion_is_one_page_side_fact_for_both_fill_paths() {
        // 定位路径（fill-prepare）与无定位路径（当前焦点摘要）取同一份页面判据，不允许各写一遍
        assert!(SCRIPT_COMMON.contains("function lxIsPasswordInput(el)"));
        assert!(SCRIPT_FILL_PREPARE.contains("const isPassword = lxIsPasswordInput(el);"));
        assert!(SCRIPT_ACTIVE_ELEMENT.contains("isPassword: lxIsPasswordInput(el),"));
    }

    #[test]
    fn focused_fill_path_reads_focus_and_passes_the_same_password_gate() {
        // 无定位填值不经过 fill-prepare，焦点元素摘要与闸门必须自己调；删掉任何一句都等于放开密码框输入
        let branch = focused_fill_branch_source();
        assert!(branch.contains(concat!("focused_element_", "summary(ctx, &wv)")));
        assert!(branch.contains(concat!("password_fill_", "blocked(")));
    }

    #[test]
    fn screenshot_rejects_blank_and_about_blank_tabs_immediately() {
        for blank in ["", "   ", "about:blank", "ABOUT:BLANK", "about:blank#top", "about:blank?x=1"] {
            assert!(is_blank_tab_url(blank), "应识别为空白页: {blank}");
            let err = validate_screenshot_tab_url("tab-1", blank).unwrap_err();
            assert!(err.starts_with("[TAB_BLANK]"), "应快速返回 TAB_BLANK: {err}");
        }
        for loaded in ["https://example.com", "http://localhost:3000", "file:///D:/demo.html"] {
            assert!(!is_blank_tab_url(loaded), "不应误判已加载页面: {loaded}");
            assert!(validate_screenshot_tab_url("tab-1", loaded).is_ok());
        }
    }

    #[test]
    fn batch_resolves_default_tab_when_any_step_omits_tab_id() {
        let explicit = json!({"tool": "browser_click", "args": {"tabId": "tab-a"}});
        assert!(!batch_needs_default_tab(&[explicit.clone()]));

        let omitted = json!({"tool": "browser_wait", "args": {"selector": "#ok"}});
        assert!(batch_needs_default_tab(&[explicit.clone(), omitted]));

        let blank = json!({"tool": "browser_click", "args": {"tabId": "  "}});
        assert!(batch_needs_default_tab(&[blank]));

        let no_args = json!({"tool": "browser_query"});
        assert!(batch_needs_default_tab(&[no_args]));
    }

    #[test]
    fn step_defaults_fill_tab_session_and_snapshot_without_overriding_explicit_args() {
        let adopted = json!({"tool": "browser_click", "args": {"selector": "#q"}});
        let bound = bind_step_defaults(&adopted, "tab-a", "s-1", "accept");
        assert_eq!(bound.get("tabId").and_then(Value::as_str), Some("tab-a"));
        assert_eq!(bound.get("sessionId").and_then(Value::as_str), Some("s-1"));
        assert_eq!(bound.get("dialogAction").and_then(Value::as_str), Some("accept"));
        assert_eq!(bound.get("returnSnapshot"), Some(&json!(false)));

        let own = json!({"tool": "browser_click", "args": {
            "selector": "#q", "tabId": "tab-b", "sessionId": "s-2", "dialogAction": "dismiss", "returnSnapshot": true
        }});
        let bound = bind_step_defaults(&own, "tab-a", "s-1", "accept");
        assert_eq!(bound.get("tabId").and_then(Value::as_str), Some("tab-b"));
        assert_eq!(bound.get("sessionId").and_then(Value::as_str), Some("s-2"));
        assert_eq!(bound.get("dialogAction").and_then(Value::as_str), Some("dismiss"));
        assert_eq!(bound.get("returnSnapshot"), Some(&json!(true)));

        let blank_tab = json!({"tool": "browser_click", "args": {"tabId": "", "dialogAction": "  "}});
        let bound = bind_step_defaults(&blank_tab, "tab-a", "s-1", "accept");
        assert_eq!(bound.get("tabId").and_then(Value::as_str), Some("tab-a"));
        assert_eq!(bound.get("dialogAction").and_then(Value::as_str), Some("accept"));
    }

    #[test]
    fn evaluate_script_injects_sdk_only_for_isolated_world() {
        let isolated = build_evaluate_script("lx.text()", false, true);
        assert!(isolated.contains("__lx_isolated_refs__"));
        assert!(isolated.contains("const lx = Object.freeze"));

        let main_expr = build_evaluate_script("typeof window.saveData", false, false);
        assert!(!main_expr.contains("__lx_isolated_refs__"));
        assert!(!main_expr.contains("const lx = Object.freeze"));
        assert!(main_expr.contains("JSON.stringify"));
        assert!(main_expr.contains("16000"));

        let main_fn = build_evaluate_script("return window.saveData();", true, false);
        assert!(!main_fn.contains("__lx_isolated_refs__"));
        assert!(!main_fn.contains("const lx = Object.freeze"));
        assert!(main_fn.contains("JSON.stringify"));
        assert!(main_fn.contains("16000"));
    }

    #[test]
    fn parse_eval_world_and_dialog_policy_reject_invalid_values() {
        assert_eq!(parse_eval_world(""), Ok(EvalWorld::Isolated));
        assert_eq!(parse_eval_world("isolated"), Ok(EvalWorld::Isolated));
        assert_eq!(parse_eval_world("main"), Ok(EvalWorld::Main));
        assert_eq!(parse_eval_world_arg(&json!({})), Ok(EvalWorld::Isolated));
        assert_eq!(
            parse_eval_world_arg(&json!({"world": "main"})),
            Ok(EvalWorld::Main)
        );
        let bad_world = parse_eval_world("page").unwrap_err();
        assert!(bad_world.starts_with("[INVALID_ARGUMENT]"));
        let non_str_world = parse_eval_world_arg(&json!({"world": 123})).unwrap_err();
        assert!(non_str_world.starts_with("[INVALID_ARGUMENT]"));

        assert_eq!(parse_dialog_policy(""), Ok(DialogPolicy::Unspecified));
        assert_eq!(parse_dialog_policy("dismiss"), Ok(DialogPolicy::Dismiss));
        assert_eq!(parse_dialog_policy("accept"), Ok(DialogPolicy::Accept));
        let bad_dialog = parse_dialog_policy("confirm").unwrap_err();
        assert!(bad_dialog.starts_with("[INVALID_ARGUMENT]"));
    }

    #[test]
    fn tool_schemas_expose_dialog_action_and_evaluate_world() {
        let defs = build_tool_definitions();
        for name in [
            "browser_click",
            "browser_fill",
            "browser_evaluate",
            "browser_batch",
        ] {
            let def = defs
                .iter()
                .find(|d| d.name == name)
                .unwrap_or_else(|| panic!("缺少工具定义：{name}"));
            let enum_vals = def
                .input_schema
                .pointer("/properties/dialogAction/enum")
                .expect("缺少 dialogAction schema");
            assert_eq!(enum_vals, &json!(["dismiss", "accept"]));
        }
        let eval_def = defs
            .iter()
            .find(|d| d.name == "browser_evaluate")
            .expect("缺少 browser_evaluate 定义");
        assert_eq!(
            eval_def.input_schema.pointer("/properties/world/enum"),
            Some(&json!(["isolated", "main"]))
        );
        let batch_def = defs
            .iter()
            .find(|d| d.name == "browser_batch")
            .expect("缺少 browser_batch 定义");
        assert_eq!(
            batch_def.input_schema.pointer("/properties/actions/maxItems"),
            Some(&json!(MAX_BATCH_PLAIN_STEPS))
        );
        assert_eq!(
            batch_def.input_schema.pointer("/properties/items/maxItems"),
            Some(&json!(MAX_BATCH_ITEMS))
        );
    }

    #[test]
    fn wait_observe_script_normalizes_whitespace_for_text_matching() {
        assert!(SCRIPT_WAIT_OBSERVE.contains("function normalizeText"));
        assert!(SCRIPT_WAIT_OBSERVE.contains("function compactText"));
        assert!(SCRIPT_WAIT_OBSERVE.contains("replace(/\\s+/g, ' ')"));
    }

    #[test]
    fn batch_template_renders_exact_embedded_and_json_placeholders() {
        let item = json!({
            "nav": 12,
            "ans": "line1\n\"quoted\"",
            "nested": {"flag": true}
        });
        let tpl = json!({
            "tool": "browser_evaluate",
            "args": {
                "index": "{{index}}",
                "nav": "{{nav}}",
                "flag": "{{nested.flag}}",
                "selector": "#nav-{{nav}}",
                "expression": "if (ok) {{ fill({{nav}}, {{json:ans}}, {{index}}); }}"
            }
        });
        let rendered = render_batch_template(&tpl, &item, 3).expect("模板渲染应成功");
        assert_eq!(rendered.pointer("/args/index"), Some(&json!(3)));
        assert_eq!(rendered.pointer("/args/nav"), Some(&json!(12)));
        assert_eq!(rendered.pointer("/args/flag"), Some(&json!(true)));
        assert_eq!(rendered.pointer("/args/selector"), Some(&json!("#nav-12")));
        assert_eq!(
            rendered.pointer("/args/expression"),
            Some(&json!("if (ok) {{ fill(12, \"line1\\n\\\"quoted\\\"\", 3); }}"))
        );

        let missing = render_batch_template(&json!("{{missing}}"), &item, 0).unwrap_err();
        assert!(missing.starts_with("[INVALID_ARGUMENT]"));
    }

    #[test]
    fn expand_batch_items_validates_limits_and_binds_defaults() {
        let actions = vec![
            json!({"tool": "browser_click", "args": {"selector": "#q-{{id}}"}}),
            json!({"tool": "browser_fill", "args": {"selector": "#a", "value": "{{ans}}"}}),
        ];
        let items = vec![
            json!({"id": 1, "ans": "A"}),
            json!({"id": 2, "ans": "B"}),
        ];
        let expanded = expand_batch_items(&actions, &items, "tab-1", "s-1", "dismiss")
            .expect("展开应成功");
        assert_eq!(expanded.len(), 2);
        assert_eq!(expanded[1][0].0, "browser_click");
        assert_eq!(expanded[1][0].1.get("selector"), Some(&json!("#q-2")));
        assert_eq!(expanded[1][0].1.get("tabId"), Some(&json!("tab-1")));
        assert_eq!(expanded[1][1].1.get("value"), Some(&json!("B")));
        assert_eq!(expanded[1][1].1.get("returnSnapshot"), Some(&json!(false)));

        let too_many_items = vec![json!({"id": 1, "ans": "A"}); MAX_BATCH_ITEMS + 1];
        let err = expand_batch_items(&actions, &too_many_items, "tab-1", "", "").unwrap_err();
        assert!(err.starts_with("[INVALID_ARGUMENT]"));

        let four_steps = vec![json!({"tool": "browser_wait", "args": {"ms": 10}}); 4];
        let eighty_items = vec![json!({}); 80];
        let err = expand_batch_items(&four_steps, &eighty_items, "tab-1", "", "").unwrap_err();
        assert!(err.contains("300"));
    }
}
