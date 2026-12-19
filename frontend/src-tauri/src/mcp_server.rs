//! 本机回环 MCP 服务底座（Streamable HTTP）。
//!
//! 仅监听 `127.0.0.1:0`，使用一次性随机 Bearer Token 鉴权，实现 JSON-RPC 2.0
//!（`initialize` / `ping` / `tools/list` / `tools/call`）、会话表（上限 64）与图片/文本 content 组装。

use std::collections::VecDeque;
use std::future::Future;
use std::pin::Pin;
use std::sync::{Arc, Mutex, RwLock};

use rand::RngCore;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use tokio::io::{AsyncBufReadExt, AsyncReadExt, AsyncWriteExt, BufReader};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::oneshot;
use uuid::Uuid;

const DEFAULT_PROTOCOL_VERSION: &str = "2025-11-25";
const SUPPORTED_PROTOCOL_VERSIONS: &[&str] = &["2025-11-25", "2025-03-26", "2024-11-05"];
const MAX_BODY_BYTES: usize = 1024 * 1024;
const MAX_SESSIONS: usize = 64;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct McpToolDefinition {
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default = "default_input_schema")]
    pub input_schema: Value,
}

fn default_input_schema() -> Value {
    json!({ "type": "object" })
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LoopbackMcpStatus {
    pub running: bool,
    pub port: u16,
    pub url: String,
    pub token: String,
}

pub type ToolInvokeFuture = Pin<Box<dyn Future<Output = Result<Value, String>> + Send>>;
pub type ToolInvokeFn = Arc<dyn Fn(String, Value) -> ToolInvokeFuture + Send + Sync>;

struct ServerRuntime {
    port: u16,
    token: String,
    shutdown_tx: Option<oneshot::Sender<()>>,
}

struct SharedState {
    server_name: String,
    server_version: String,
    port: u16,
    token: String,
    tools: Arc<RwLock<Vec<McpToolDefinition>>>,
    invoke: ToolInvokeFn,
    sessions: Mutex<VecDeque<String>>,
}

pub struct LoopbackMcpServer {
    server_name: String,
    server_version: String,
    tools: Arc<RwLock<Vec<McpToolDefinition>>>,
    invoke: ToolInvokeFn,
    runtime: Mutex<Option<ServerRuntime>>,
}

impl LoopbackMcpServer {
    pub fn new(
        server_name: impl Into<String>,
        tools: Arc<RwLock<Vec<McpToolDefinition>>>,
        invoke: ToolInvokeFn,
    ) -> Self {
        Self {
            server_name: server_name.into(),
            server_version: "1.0.0".to_string(),
            tools,
            invoke,
            runtime: Mutex::new(None),
        }
    }

    pub fn get_status(&self) -> LoopbackMcpStatus {
        if let Ok(guard) = self.runtime.lock() {
            if let Some(rt) = guard.as_ref() {
                return LoopbackMcpStatus {
                    running: true,
                    port: rt.port,
                    url: format!("http://127.0.0.1:{}/mcp", rt.port),
                    token: rt.token.clone(),
                };
            }
        }
        LoopbackMcpStatus {
            running: false,
            port: 0,
            url: String::new(),
            token: String::new(),
        }
    }

    pub async fn start(&self) -> Result<LoopbackMcpStatus, String> {
        {
            if let Ok(guard) = self.runtime.lock() {
                if let Some(rt) = guard.as_ref() {
                    return Ok(LoopbackMcpStatus {
                        running: true,
                        port: rt.port,
                        url: format!("http://127.0.0.1:{}/mcp", rt.port),
                        token: rt.token.clone(),
                    });
                }
            }
        }

        let listener = TcpListener::bind("127.0.0.1:0")
            .await
            .map_err(|e| format!("绑定本机 MCP 端口失败：{e}"))?;
        let port = listener
            .local_addr()
            .map_err(|e| format!("读取本机 MCP 端口失败：{e}"))?
            .port();
        let token = generate_token();
        let (shutdown_tx, mut shutdown_rx) = oneshot::channel::<()>();

        let shared = Arc::new(SharedState {
            server_name: self.server_name.clone(),
            server_version: self.server_version.clone(),
            port,
            token: token.clone(),
            tools: Arc::clone(&self.tools),
            invoke: Arc::clone(&self.invoke),
            sessions: Mutex::new(VecDeque::new()),
        });

        tokio::spawn(async move {
            loop {
                tokio::select! {
                    _ = &mut shutdown_rx => {
                        break;
                    }
                    accepted = listener.accept() => {
                        let Ok((stream, _)) = accepted else {
                            break;
                        };
                        let ctx = Arc::clone(&shared);
                        tokio::spawn(async move {
                            let _ = handle_connection(stream, ctx).await;
                        });
                    }
                }
            }
        });

        if let Ok(mut guard) = self.runtime.lock() {
            *guard = Some(ServerRuntime {
                port,
                token: token.clone(),
                shutdown_tx: Some(shutdown_tx),
            });
        }

        Ok(LoopbackMcpStatus {
            running: true,
            port,
            url: format!("http://127.0.0.1:{port}/mcp"),
            token,
        })
    }

    pub fn stop(&self) {
        if let Ok(mut guard) = self.runtime.lock() {
            if let Some(mut rt) = guard.take() {
                if let Some(tx) = rt.shutdown_tx.take() {
                    let _ = tx.send(());
                }
            }
        }
    }
}

impl Drop for LoopbackMcpServer {
    fn drop(&mut self) {
        self.stop();
    }
}

fn generate_token() -> String {
    let mut bytes = [0u8; 32];
    rand::thread_rng().fill_bytes(&mut bytes);
    hex::encode(bytes)
}

fn constant_time_eq(a: &str, b: &str) -> bool {
    let ab = a.as_bytes();
    let bb = b.as_bytes();
    if ab.len() != bb.len() {
        return false;
    }
    let mut diff = 0u8;
    for (x, y) in ab.iter().zip(bb.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

fn is_allowed_host(host: &str, port: u16) -> bool {
    let h = host.trim().to_ascii_lowercase();
    h == format!("127.0.0.1:{port}") || h == format!("localhost:{port}")
}

async fn handle_connection(stream: TcpStream, ctx: Arc<SharedState>) -> Result<(), ()> {
    let (read_half, mut write_half) = stream.into_split();
    let mut reader = BufReader::new(read_half);

    let mut request_line = String::new();
    let n = reader.read_line(&mut request_line).await.map_err(|_| ())?;
    if n == 0 {
        return Ok(());
    }
    let parts: Vec<&str> = request_line.trim_end().split_whitespace().collect();
    if parts.len() < 2 {
        write_json_response(&mut write_half, 400, None, &json!({"error": "Bad request"})).await;
        return Ok(());
    }
    let method = parts[0];
    let raw_target = parts[1];
    let path = raw_target.split('?').next().unwrap_or("/");

    let mut host = String::new();
    let mut authorization = String::new();
    let mut session_id: Option<String> = None;
    let mut content_length: usize = 0;
    let mut is_chunked = false;

    loop {
        let mut line = String::new();
        let read = reader.read_line(&mut line).await.map_err(|_| ())?;
        if read == 0 || line == "\r\n" || line == "\n" {
            break;
        }
        if let Some((k, v)) = line.split_once(':') {
            let key = k.trim().to_ascii_lowercase();
            let val = v.trim();
            match key.as_str() {
                "host" => host = val.to_string(),
                "authorization" => authorization = val.to_string(),
                "mcp-session-id" => session_id = Some(val.to_string()),
                "content-length" => {
                    content_length = val.parse::<usize>().unwrap_or(0);
                }
                "transfer-encoding" => {
                    if val.to_ascii_lowercase().contains("chunked") {
                        is_chunked = true;
                    }
                }
                _ => {}
            }
        }
    }

    if !is_allowed_host(&host, ctx.port) {
        write_json_response(&mut write_half, 403, None, &json!({"error": "Forbidden host"})).await;
        return Ok(());
    }

    let bearer = authorization
        .strip_prefix("Bearer ")
        .map(str::trim)
        .unwrap_or("");
    if !constant_time_eq(bearer, &ctx.token) {
        write_json_response(&mut write_half, 401, None, &json!({"error": "Unauthorized"})).await;
        return Ok(());
    }

    if path != "/mcp" {
        write_json_response(&mut write_half, 404, None, &json!({"error": "Not found"})).await;
        return Ok(());
    }

    if method == "DELETE" {
        if let Some(sid) = session_id {
            if let Ok(mut guard) = ctx.sessions.lock() {
                guard.retain(|s| s != &sid);
            }
        }
        write_empty_response(&mut write_half, 204, None).await;
        return Ok(());
    }

    if method != "POST" {
        write_json_response(
            &mut write_half,
            405,
            Some(("Allow", "POST, DELETE")),
            &json!({"error": "Method not allowed"}),
        )
        .await;
        return Ok(());
    }

    let body_bytes = match read_request_body(&mut reader, content_length, is_chunked).await {
        Ok(b) => b,
        Err(BodyReadError::TooLarge) => {
            write_json_response(
                &mut write_half,
                413,
                None,
                &json!({
                    "jsonrpc": "2.0",
                    "id": Value::Null,
                    "error": { "code": -32700, "message": "Payload too large" }
                }),
            )
            .await;
            return Ok(());
        }
        Err(BodyReadError::Io) => {
            write_json_response(
                &mut write_half,
                400,
                None,
                &json!({
                    "jsonrpc": "2.0",
                    "id": Value::Null,
                    "error": { "code": -32700, "message": "读取请求体失败" }
                }),
            )
            .await;
            return Ok(());
        }
    };

    let body_text = String::from_utf8_lossy(&body_bytes).trim().to_string();
    let payload: Value = if body_text.is_empty() {
        json!({})
    } else {
        match serde_json::from_str(&body_text) {
            Ok(v) => v,
            Err(_) => {
                write_json_response(
                    &mut write_half,
                    400,
                    None,
                    &json!({
                        "jsonrpc": "2.0",
                        "id": Value::Null,
                        "error": { "code": -32700, "message": "JSON 请求体格式不正确" }
                    }),
                )
                .await;
                return Ok(());
            }
        }
    };

    let rpc_method = payload.get("method").and_then(Value::as_str);
    if rpc_method != Some("initialize") {
        if let Some(sid) = session_id.as_deref().filter(|s| !s.is_empty()) {
            let exists = ctx
                .sessions
                .lock()
                .map(|g| g.iter().any(|s| s == sid))
                .unwrap_or(false);
            if !exists {
                write_json_response(
                    &mut write_half,
                    404,
                    None,
                    &json!({"error": "Session not found"}),
                )
                .await;
                return Ok(());
            }
        }
    }

    let (status, extra_header, body) = handle_rpc(&ctx, payload).await;
    match body {
        None => {
            write_empty_response(&mut write_half, status, extra_header.as_ref().map(|(k, v)| (*k, v.as_str()))).await;
        }
        Some(val) => {
            write_json_response(
                &mut write_half,
                status,
                extra_header.as_ref().map(|(k, v)| (*k, v.as_str())),
                &val,
            )
            .await;
        }
    }
    Ok(())
}

enum BodyReadError {
    TooLarge,
    Io,
}

async fn read_request_body<R: AsyncBufReadExt + AsyncReadExt + Unpin>(
    reader: &mut R,
    content_length: usize,
    is_chunked: bool,
) -> Result<Vec<u8>, BodyReadError> {
    if is_chunked {
        let mut out = Vec::new();
        loop {
            let mut size_line = String::new();
            let n = reader.read_line(&mut size_line).await.map_err(|_| BodyReadError::Io)?;
            if n == 0 {
                break;
            }
            let hex_part = size_line.trim().split(';').next().unwrap_or("").trim();
            let chunk_size = usize::from_str_radix(hex_part, 16).map_err(|_| BodyReadError::Io)?;
            if chunk_size == 0 {
                let mut trailer = String::new();
                let _ = reader.read_line(&mut trailer).await;
                break;
            }
            if out.len().saturating_add(chunk_size) > MAX_BODY_BYTES {
                return Err(BodyReadError::TooLarge);
            }
            let start = out.len();
            out.resize(start + chunk_size, 0);
            reader
                .read_exact(&mut out[start..])
                .await
                .map_err(|_| BodyReadError::Io)?;
            let mut crlf = [0u8; 2];
            let _ = reader.read_exact(&mut crlf).await;
        }
        return Ok(out);
    }

    if content_length > MAX_BODY_BYTES {
        return Err(BodyReadError::TooLarge);
    }
    if content_length == 0 {
        return Ok(Vec::new());
    }
    let mut buf = vec![0u8; content_length];
    reader
        .read_exact(&mut buf)
        .await
        .map_err(|_| BodyReadError::Io)?;
    Ok(buf)
}

async fn handle_rpc(
    ctx: &SharedState,
    payload: Value,
) -> (u16, Option<(&'static str, String)>, Option<Value>) {
    let jsonrpc = payload.get("jsonrpc").and_then(Value::as_str);
    let method = payload.get("method").and_then(Value::as_str);
    let id = payload.get("id").cloned();

    if jsonrpc != Some("2.0") || method.is_none() {
        return (
            400,
            None,
            Some(json!({
                "jsonrpc": "2.0",
                "id": id.unwrap_or(Value::Null),
                "error": { "code": -32600, "message": "Invalid JSON-RPC request" }
            })),
        );
    }

    let Some(id_val) = id.filter(|v| !v.is_null()) else {
        return (202, None, None);
    };
    let method_name = method.unwrap_or("");
    let params = payload.get("params").cloned().unwrap_or(Value::Null);

    match method_name {
        "initialize" => {
            let requested = params.get("protocolVersion").and_then(Value::as_str);
            let negotiated = match requested {
                Some(ver) if SUPPORTED_PROTOCOL_VERSIONS.contains(&ver) => ver,
                _ => DEFAULT_PROTOCOL_VERSION,
            };
            let sid = Uuid::new_v4().to_string();
            if let Ok(mut guard) = ctx.sessions.lock() {
                guard.push_back(sid.clone());
                while guard.len() > MAX_SESSIONS {
                    guard.pop_front();
                }
            }
            (
                200,
                Some(("Mcp-Session-Id", sid)),
                Some(json!({
                    "jsonrpc": "2.0",
                    "id": id_val,
                    "result": {
                        "protocolVersion": negotiated,
                        "capabilities": { "tools": {} },
                        "serverInfo": {
                            "name": ctx.server_name,
                            "version": ctx.server_version
                        }
                    }
                })),
            )
        }
        "ping" => (
            200,
            None,
            Some(json!({
                "jsonrpc": "2.0",
                "id": id_val,
                "result": {}
            })),
        ),
        "tools/list" => {
            let defs: Vec<McpToolDefinition> = ctx
                .tools
                .read()
                .map(|g| g.clone())
                .unwrap_or_default();
            (
                200,
                None,
                Some(json!({
                    "jsonrpc": "2.0",
                    "id": id_val,
                    "result": { "tools": defs }
                })),
            )
        }
        "tools/call" => {
            let tool_name = params
                .get("name")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();
            let tool_args = match params.get("arguments") {
                Some(v) if v.is_object() => v.clone(),
                _ => json!({}),
            };
            let known = ctx
                .tools
                .read()
                .map(|g| g.iter().any(|t| t.name == tool_name))
                .unwrap_or(false);
            let call_result = if !known {
                json!({
                    "content": [{ "type": "text", "text": format!("未知工具: {tool_name}") }],
                    "isError": true
                })
            } else {
                match (ctx.invoke)(tool_name, tool_args).await {
                    Ok(val) => json!({
                        "content": to_mcp_content(val),
                        "isError": false
                    }),
                    Err(err) => json!({
                        "content": [{ "type": "text", "text": err }],
                        "isError": true
                    }),
                }
            };
            (
                200,
                None,
                Some(json!({
                    "jsonrpc": "2.0",
                    "id": id_val,
                    "result": call_result
                })),
            )
        }
        other => (
            200,
            None,
            Some(json!({
                "jsonrpc": "2.0",
                "id": id_val,
                "error": { "code": -32601, "message": format!("Method not found: {other}") }
            })),
        ),
    }
}

fn to_mcp_content(result: Value) -> Vec<Value> {
    if let Value::Object(mut map) = result {
        if let Some(Value::Array(images)) = map.get("images").cloned() {
            if !images.is_empty() {
                map.remove("images");
                let mut blocks = Vec::with_capacity(images.len() + 1);
                for img in images {
                    let data = img.get("data").and_then(Value::as_str).unwrap_or("");
                    let mime = img
                        .get("mimeType")
                        .and_then(Value::as_str)
                        .unwrap_or("image/png");
                    blocks.push(json!({
                        "type": "image",
                        "data": data,
                        "mimeType": mime
                    }));
                }
                blocks.push(json!({
                    "type": "text",
                    "text": Value::Object(map).to_string()
                }));
                return blocks;
            }
        }
        return vec![json!({ "type": "text", "text": Value::Object(map).to_string() })];
    }
    vec![json!({ "type": "text", "text": result.to_string() })]
}

fn status_reason(code: u16) -> &'static str {
    match code {
        200 => "OK",
        202 => "Accepted",
        204 => "No Content",
        400 => "Bad Request",
        401 => "Unauthorized",
        403 => "Forbidden",
        404 => "Not Found",
        405 => "Method Not Allowed",
        413 => "Payload Too Large",
        _ => "Internal Server Error",
    }
}

async fn write_empty_response<W: AsyncWriteExt + Unpin>(
    writer: &mut W,
    status: u16,
    extra_header: Option<(&str, &str)>,
) {
    let mut header = format!(
        "HTTP/1.1 {} {}\r\nContent-Length: 0\r\nConnection: close\r\n",
        status,
        status_reason(status)
    );
    if let Some((k, v)) = extra_header {
        header.push_str(&format!("{k}: {v}\r\n"));
    }
    header.push_str("\r\n");
    let _ = writer.write_all(header.as_bytes()).await;
    let _ = writer.flush().await;
}

async fn write_json_response<W: AsyncWriteExt + Unpin>(
    writer: &mut W,
    status: u16,
    extra_header: Option<(&str, &str)>,
    body: &Value,
) {
    let bytes = serde_json::to_vec(body).unwrap_or_else(|_| b"{}".to_vec());
    let mut header = format!(
        "HTTP/1.1 {} {}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n",
        status,
        status_reason(status),
        bytes.len()
    );
    if let Some((k, v)) = extra_header {
        header.push_str(&format!("{k}: {v}\r\n"));
    }
    header.push_str("\r\n");
    let _ = writer.write_all(header.as_bytes()).await;
    let _ = writer.write_all(&bytes).await;
    let _ = writer.flush().await;
}
