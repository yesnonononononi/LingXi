//! 插件 MCP 网关。
//!
//! 每个发布 MCP 工具的插件独占一条 127.0.0.1 回环 MCP 服务与一次性 Bearer Token；
//! 工具调用经 `plugin-mcp:request` / `plugin_mcp_respond` 往返主窗口渲染层执行。

use std::collections::{HashMap, HashSet};
use std::sync::{Arc, Mutex, RwLock};
use std::time::Duration;

use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use tauri::{AppHandle, Emitter};
use tokio::sync::oneshot;
use uuid::Uuid;

use crate::mcp_server::{LoopbackMcpServer, McpToolDefinition};

const SERVER_NAME_PREFIX: &str = "lx-plugin-";
const MAX_SERVER_NAME: usize = 64;
const DISPATCH_TIMEOUT_SECS: u64 = 60;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginMcpEndpoint {
    pub running: bool,
    pub port: u16,
    pub url: String,
    pub token: String,
    pub server_name: String,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginMcpSyncResult {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub data: Option<PluginMcpEndpoint>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginMcpRespondPayload {
    pub request_id: String,
    pub ok: bool,
    pub result: Option<Value>,
    pub error: Option<String>,
}

struct GatewayEntry {
    server: Arc<LoopbackMcpServer>,
    tools: Arc<RwLock<Vec<McpToolDefinition>>>,
}

pub struct PluginMcpGateway {
    entries: Mutex<HashMap<String, GatewayEntry>>,
    pending: Arc<Mutex<HashMap<String, oneshot::Sender<Result<Value, String>>>>>,
}

impl PluginMcpGateway {
    pub fn new() -> Self {
        Self {
            entries: Mutex::new(HashMap::new()),
            pending: Arc::new(Mutex::new(HashMap::new())),
        }
    }

    pub async fn sync(
        &self,
        app: AppHandle,
        plugin_id: String,
        tools: Vec<McpToolDefinition>,
    ) -> PluginMcpSyncResult {
        let plugin_id = plugin_id.trim().to_string();
        if plugin_id.is_empty() {
            return err_sync("插件标识不能为空");
        }

        let normalized = match normalize_tools(tools) {
            Ok(list) => list,
            Err(msg) => return err_sync(&msg),
        };

        let server_name = server_name_of(&plugin_id);
        if normalized.is_empty() {
            self.clear(&plugin_id);
            return PluginMcpSyncResult {
                ok: true,
                data: Some(PluginMcpEndpoint {
                    running: false,
                    port: 0,
                    url: String::new(),
                    token: String::new(),
                    server_name,
                }),
                error: None,
            };
        }

        let server = {
            let Ok(mut guard) = self.entries.lock() else {
                return err_sync("插件 MCP 网关锁异常");
            };
            if let Some(existing) = guard.get(&plugin_id) {
                if let Ok(mut w) = existing.tools.write() {
                    *w = normalized;
                }
                Arc::clone(&existing.server)
            } else {
                let tools_holder = Arc::new(RwLock::new(normalized));
                let pending = Arc::clone(&self.pending);
                let pid = plugin_id.clone();
                let app_clone = app.clone();
                let invoke = Arc::new(move |name: String, args: Value| {
                    let pending = Arc::clone(&pending);
                    let pid = pid.clone();
                    let app_handle = app_clone.clone();
                    Box::pin(async move {
                        dispatch_to_renderer(&app_handle, &pending, &pid, &name, args).await
                    })
                        as std::pin::Pin<
                            Box<dyn std::future::Future<Output = Result<Value, String>> + Send>,
                        >
                });
                let srv = Arc::new(LoopbackMcpServer::new(
                    server_name.clone(),
                    Arc::clone(&tools_holder),
                    invoke,
                ));
                guard.insert(
                    plugin_id.clone(),
                    GatewayEntry {
                        server: Arc::clone(&srv),
                        tools: tools_holder,
                    },
                );
                srv
            }
        };

        match server.start().await {
            Ok(status) => PluginMcpSyncResult {
                ok: true,
                data: Some(PluginMcpEndpoint {
                    running: status.running,
                    port: status.port,
                    url: status.url,
                    token: status.token,
                    server_name,
                }),
                error: None,
            },
            Err(err) => err_sync(&err),
        }
    }

    pub fn respond(&self, payload: PluginMcpRespondPayload) {
        let tx = self
            .pending
            .lock()
            .ok()
            .and_then(|mut g| g.remove(&payload.request_id));
        if let Some(sender) = tx {
            if payload.ok {
                let _ = sender.send(Ok(payload.result.unwrap_or(Value::Null)));
            } else {
                let msg = payload
                    .error
                    .filter(|s| !s.trim().is_empty())
                    .unwrap_or_else(|| "插件工具执行失败".to_string());
                let _ = sender.send(Err(msg));
            }
        }
    }

    pub fn clear(&self, plugin_id: &str) {
        let removed = self
            .entries
            .lock()
            .ok()
            .and_then(|mut g| g.remove(plugin_id));
        if let Some(entry) = removed {
            entry.server.stop();
        }
    }

    pub fn stop_all(&self) {
        let entries: Vec<GatewayEntry> = self
            .entries
            .lock()
            .map(|mut g| g.drain().map(|(_, v)| v).collect())
            .unwrap_or_default();
        for entry in entries {
            entry.server.stop();
        }
        if let Ok(mut pending) = self.pending.lock() {
            for (_, tx) in pending.drain() {
                let _ = tx.send(Err("插件 MCP 网关已关闭".to_string()));
            }
        }
    }
}

async fn dispatch_to_renderer(
    app: &AppHandle,
    pending: &Arc<Mutex<HashMap<String, oneshot::Sender<Result<Value, String>>>>>,
    plugin_id: &str,
    name: &str,
    args: Value,
) -> Result<Value, String> {
    let request_id = Uuid::new_v4().to_string();
    let (tx, rx) = oneshot::channel();
    if let Ok(mut guard) = pending.lock() {
        guard.insert(request_id.clone(), tx);
    }
    let _ = app.emit_to(
        "main",
        "plugin-mcp:request",
        json!({
            "requestId": request_id,
            "pluginId": plugin_id,
            "name": name,
            "args": args,
        }),
    );

    match tokio::time::timeout(Duration::from_secs(DISPATCH_TIMEOUT_SECS), rx).await {
        Ok(Ok(res)) => res,
        Ok(Err(_)) => {
            if let Ok(mut guard) = pending.lock() {
                guard.remove(&request_id);
            }
            Err("插件工具调用通道已中断".to_string())
        }
        Err(_) => {
            if let Ok(mut guard) = pending.lock() {
                guard.remove(&request_id);
            }
            Err(format!("插件工具 {name} 响应超时（{DISPATCH_TIMEOUT_SECS}s）"))
        }
    }
}

fn normalize_tools(tools: Vec<McpToolDefinition>) -> Result<Vec<McpToolDefinition>, String> {
    let mut seen = HashSet::new();
    let mut out = Vec::with_capacity(tools.len());
    for tool in tools {
        let name = tool.name.trim().to_string();
        if name.is_empty() {
            return Err("工具名不能为空".to_string());
        }
        if !seen.insert(name.clone()) {
            return Err(format!("工具名重复：{name}"));
        }
        let schema = if tool.input_schema.is_object() {
            tool.input_schema
        } else {
            json!({ "type": "object" })
        };
        out.push(McpToolDefinition {
            name,
            description: tool.description,
            input_schema: schema,
        });
    }
    Ok(out)
}

/// 32 位 FNV-1a 稳定短哈希。
fn short_hash(value: &str) -> String {
    let mut hash: u32 = 0x811c_9dc5;
    for unit in value.encode_utf16() {
        hash ^= unit as u32;
        hash = hash.wrapping_mul(0x0100_0193);
    }
    format!("{hash:08x}")
}

pub fn server_name_of(plugin_id: &str) -> String {
    let raw = format!("{SERVER_NAME_PREFIX}{plugin_id}");
    if raw.chars().count() <= MAX_SERVER_NAME {
        return raw;
    }
    let tail = format!("-{}", short_hash(plugin_id));
    let head_len = MAX_SERVER_NAME
        .saturating_sub(SERVER_NAME_PREFIX.len())
        .saturating_sub(tail.len());
    let head: String = plugin_id.chars().take(head_len).collect();
    format!("{SERVER_NAME_PREFIX}{head}{tail}")
}

fn err_sync(msg: &str) -> PluginMcpSyncResult {
    PluginMcpSyncResult {
        ok: false,
        data: None,
        error: Some(msg.to_string()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn server_name_of_caps_length_and_stays_deterministic() {
        assert_eq!(server_name_of("demo-widget"), "lx-plugin-demo-widget");

        let long_id = "very-long-plugin-identifier-for-testing-fnv1a-truncation-behavior-123456";
        let name1 = server_name_of(long_id);
        let name2 = server_name_of(long_id);
        assert_eq!(name1, name2);
        assert!(name1.starts_with("lx-plugin-"));
        assert!(name1.chars().count() <= MAX_SERVER_NAME);
        assert_eq!(short_hash(long_id).len(), 8);
    }

    #[test]
    fn normalize_tools_validates_names_and_defaults_schema() {
        let valid = normalize_tools(vec![McpToolDefinition {
            name: " ping ".to_string(),
            description: "Ping".to_string(),
            input_schema: Value::Null,
        }])
        .unwrap();
        assert_eq!(valid.len(), 1);
        assert_eq!(valid[0].name, "ping");
        assert_eq!(valid[0].input_schema, json!({ "type": "object" }));

        assert!(normalize_tools(vec![McpToolDefinition {
            name: "   ".to_string(),
            description: String::new(),
            input_schema: json!({}),
        }])
        .is_err());

        assert!(normalize_tools(vec![
            McpToolDefinition {
                name: "dup".to_string(),
                description: String::new(),
                input_schema: json!({}),
            },
            McpToolDefinition {
                name: "dup".to_string(),
                description: String::new(),
                input_schema: json!({}),
            },
        ])
        .is_err());
    }
}
