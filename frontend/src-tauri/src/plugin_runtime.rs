//! 宿主原生终端运行时（基于 ConPTY 为内置终端插件提供 PTY 会话管理）。

use std::collections::HashMap;
use std::io::{Read, Write};
use std::path::Path;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};

use portable_pty::{native_pty_system, CommandBuilder, MasterPty, PtySize};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use tauri::{AppHandle, Emitter};

use crate::path_safety::now_millis;

pub const TERMINAL_RUNTIME_PLUGIN_ID: &str = "lingxi-terminal";
const MAX_PTY_SESSIONS: usize = 8;
const RUNTIME_EVENT_CHANNEL: &str = "plugins:runtime-event";
const POWERSHELL_UTF8_SCRIPT: &str = "[Console]::OutputEncoding=[System.Text.Encoding]::UTF8; $OutputEncoding=[System.Text.Encoding]::UTF8; chcp 65001 > $null";

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct ShellCandidate {
    kind: String,
    label: String,
    path: String,
    available: bool,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RuntimeStartResult {
    pub status: String,
    pub pid: Option<u32>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RuntimeStopResult {
    pub status: String,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RuntimeStopAllResult {
    pub stopped: usize,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RuntimeExitInfo {
    pub code: i32,
    pub at: u64,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RuntimeStatusInfo {
    pub plugin_id: String,
    pub status: String,
    pub pid: Option<u32>,
    pub started_at: Option<u64>,
    pub exit: Option<RuntimeExitInfo>,
    pub diagnostics: Vec<String>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RuntimeEnvelope<T: Serialize> {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub result: Option<T>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RuntimeCallRequest {
    pub plugin_id: String,
    pub method: String,
    #[serde(default)]
    pub params: Value,
}

struct PtySession {
    master: Box<dyn MasterPty + Send>,
    writer: Arc<Mutex<Box<dyn Write + Send>>>,
    child: Box<dyn portable_pty::Child + Send + Sync>,
    child_pid: Option<u32>,
}

struct TerminalRuntimeState {
    running: bool,
    started_at: Option<u64>,
    last_exit: Option<RuntimeExitInfo>,
    sessions: HashMap<String, PtySession>,
}

pub struct PluginRuntimeManager {
    terminal: Arc<Mutex<TerminalRuntimeState>>,
    session_seq: AtomicU64,
}

impl PluginRuntimeManager {
    pub fn new() -> Self {
        Self {
            terminal: Arc::new(Mutex::new(TerminalRuntimeState {
                running: false,
                started_at: None,
                last_exit: None,
                sessions: HashMap::new(),
            })),
            session_seq: AtomicU64::new(0),
        }
    }

    pub fn start(&self, app: &AppHandle, plugin_id: &str) -> RuntimeEnvelope<RuntimeStartResult> {
        if plugin_id != TERMINAL_RUNTIME_PLUGIN_ID {
            return RuntimeEnvelope {
                ok: false,
                result: None,
                error: Some(format!("当前桌面壳仅提供内置终端原生运行时，不支持第三方 node 运行时插件：{plugin_id}")),
            };
        }

        let (was_running, active_pid) = match self.terminal.lock() {
            Ok(mut guard) => {
                let prev = guard.running;
                if !prev {
                    guard.running = true;
                    guard.started_at = Some(now_millis());
                    guard.last_exit = None;
                }
                let pid = guard.sessions.values().find_map(|s| s.child_pid);
                (prev, pid)
            }
            Err(_) => {
                return RuntimeEnvelope {
                    ok: false,
                    result: None,
                    error: Some("终端状态锁异常".to_string()),
                };
            }
        };

        if !was_running {
            let shells = list_shells();
            let _ = app.emit_to(
                "main",
                RUNTIME_EVENT_CHANNEL,
                json!({
                    "pluginId": TERMINAL_RUNTIME_PLUGIN_ID,
                    "kind": "event",
                    "event": "ready",
                    "payload": {
                        "pid": active_pid,
                        "shells": shells,
                    }
                }),
            );
        }

        RuntimeEnvelope {
            ok: true,
            result: Some(RuntimeStartResult {
                status: "running".to_string(),
                pid: active_pid,
            }),
            error: None,
        }
    }

    pub fn stop(&self, plugin_id: &str) -> RuntimeEnvelope<RuntimeStopResult> {
        if plugin_id == TERMINAL_RUNTIME_PLUGIN_ID {
            self.kill_all_terminal_sessions();
        }
        RuntimeEnvelope {
            ok: true,
            result: Some(RuntimeStopResult {
                status: "stopped".to_string(),
            }),
            error: None,
        }
    }

    pub fn stop_all(&self) -> RuntimeEnvelope<RuntimeStopAllResult> {
        let was_running = self
            .terminal
            .lock()
            .map(|g| g.running)
            .unwrap_or(false);
        self.kill_all_terminal_sessions();
        RuntimeEnvelope {
            ok: true,
            result: Some(RuntimeStopAllResult {
                stopped: if was_running { 1 } else { 0 },
            }),
            error: None,
        }
    }

    pub fn status(&self, plugin_id: &str) -> RuntimeEnvelope<RuntimeStatusInfo> {
        if plugin_id != TERMINAL_RUNTIME_PLUGIN_ID {
            return RuntimeEnvelope {
                ok: true,
                result: Some(RuntimeStatusInfo {
                    plugin_id: plugin_id.to_string(),
                    status: "stopped".to_string(),
                    pid: None,
                    started_at: None,
                    exit: None,
                    diagnostics: Vec::new(),
                }),
                error: None,
            };
        }

        let (running, started_at, pid, exit) = self
            .terminal
            .lock()
            .map(|g| {
                let active_pid = g.sessions.values().find_map(|s| s.child_pid);
                let exit = g.last_exit.as_ref().map(|e| RuntimeExitInfo {
                    code: e.code,
                    at: e.at,
                });
                (g.running, g.started_at, active_pid, exit)
            })
            .unwrap_or((false, None, None, None));

        RuntimeEnvelope {
            ok: true,
            result: Some(RuntimeStatusInfo {
                plugin_id: plugin_id.to_string(),
                status: if running { "running" } else { "stopped" }.to_string(),
                pid: if running { pid } else { None },
                started_at,
                exit,
                diagnostics: Vec::new(),
            }),
            error: None,
        }
    }

    pub fn call(&self, app: &AppHandle, req: RuntimeCallRequest) -> RuntimeEnvelope<Value> {
        if req.plugin_id != TERMINAL_RUNTIME_PLUGIN_ID {
            return RuntimeEnvelope {
                ok: false,
                result: None,
                error: Some(format!("插件 {} 运行时未启动", req.plugin_id)),
            };
        }

        let res = match req.method.as_str() {
            "shells.list" => Ok(json!(list_shells())),
            "pty.spawn" => self.pty_spawn(app, &req.params),
            "pty.write" => self.pty_write(&req.params),
            "pty.resize" => self.pty_resize(&req.params),
            "pty.kill" => self.pty_kill(&req.params),
            other => Err(format!("未知方法：{other}")),
        };

        match res {
            Ok(val) => RuntimeEnvelope {
                ok: true,
                result: Some(val),
                error: None,
            },
            Err(err) => RuntimeEnvelope {
                ok: false,
                result: None,
                error: Some(err),
            },
        }
    }

    fn pty_spawn(&self, app: &AppHandle, params: &Value) -> Result<Value, String> {
        let kind = params.get("shell").and_then(Value::as_str).unwrap_or("");
        let shell = resolve_shell(kind)?;
        let cols = params
            .get("cols")
            .and_then(Value::as_u64)
            .filter(|&v| v > 0 && v <= 500)
            .unwrap_or(80) as u16;
        let rows = params
            .get("rows")
            .and_then(Value::as_u64)
            .filter(|&v| v > 0 && v <= 200)
            .unwrap_or(24) as u16;

        let cwd = params
            .get("cwd")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty() && Path::new(s).is_dir())
            .map(str::to_string)
            .or_else(|| std::env::var("USERPROFILE").ok())
            .unwrap_or_else(|| ".".to_string());

        let pty_system = native_pty_system();
        let pair = pty_system
            .openpty(PtySize {
                rows,
                cols,
                pixel_width: 0,
                pixel_height: 0,
            })
            .map_err(|e| format!("创建 PTY 失败：{e}"))?;

        let mut cmd = CommandBuilder::new(&shell.path);
        for arg in shell_args(&shell.kind) {
            cmd.arg(arg);
        }
        cmd.cwd(&cwd);
        cmd.env("TERM", "xterm-256color");
        if std::env::var_os("LANG").is_none() && std::env::var_os("LC_ALL").is_none() {
            cmd.env("LANG", "C.UTF-8");
        }

        let child = pair
            .slave
            .spawn_command(cmd)
            .map_err(|e| format!("启动 {} 失败：{e}", shell.label))?;
        let child_pid = child.process_id();

        let mut reader = pair
            .master
            .try_clone_reader()
            .map_err(|e| format!("读取 PTY 输出流失败：{e}"))?;
        let writer = pair
            .master
            .take_writer()
            .map_err(|e| format!("获取 PTY 写入流失败：{e}"))?;

        // 释放 slave 句柄，确保子进程退出时 master reader 能收到 EOF
        drop(pair.slave);

        let seq = self.session_seq.fetch_add(1, Ordering::Relaxed) + 1;
        let session_id = format!("p{seq}");

        {
            let mut guard = self
                .terminal
                .lock()
                .map_err(|_| "终端状态锁异常".to_string())?;
            if guard.sessions.len() >= MAX_PTY_SESSIONS {
                return Err(format!("终端会话数已达上限（最多 {MAX_PTY_SESSIONS} 个）"));
            }
            guard.running = true;
            if guard.started_at.is_none() {
                guard.started_at = Some(now_millis());
            }
            guard.sessions.insert(
                session_id.clone(),
                PtySession {
                    master: pair.master,
                    writer: Arc::new(Mutex::new(writer)),
                    child,
                    child_pid,
                },
            );
        }

        let app_for_reader = app.clone();
        let sid_for_reader = session_id.clone();
        let state_for_reader = Arc::clone(&self.terminal);

        std::thread::Builder::new()
            .name(format!("lx-pty-{session_id}"))
            .spawn(move || {
                let mut buf = [0u8; 4096];
                let mut pending = Vec::<u8>::new();
                loop {
                    match reader.read(&mut buf) {
                        Ok(0) => break,
                        Ok(n) => {
                            pending.extend_from_slice(&buf[..n]);
                            let text = drain_valid_utf8(&mut pending);
                            if !text.is_empty() {
                                let _ = app_for_reader.emit_to(
                                    "main",
                                    RUNTIME_EVENT_CHANNEL,
                                    json!({
                                        "pluginId": TERMINAL_RUNTIME_PLUGIN_ID,
                                        "kind": "event",
                                        "event": "pty.data",
                                        "payload": {
                                            "sessionId": sid_for_reader,
                                            "data": text,
                                        }
                                    }),
                                );
                            }
                        }
                        Err(_) => break,
                    }
                }
                if !pending.is_empty() {
                    let tail = String::from_utf8_lossy(&pending).to_string();
                    let _ = app_for_reader.emit_to(
                        "main",
                        RUNTIME_EVENT_CHANNEL,
                        json!({
                            "pluginId": TERMINAL_RUNTIME_PLUGIN_ID,
                            "kind": "event",
                            "event": "pty.data",
                            "payload": {
                                "sessionId": sid_for_reader,
                                "data": tail,
                            }
                        }),
                    );
                }

                let mut exit_code: i32 = 0;
                let mut all_exited = false;
                if let Ok(mut guard) = state_for_reader.lock() {
                    if let Some(mut session) = guard.sessions.remove(&sid_for_reader) {
                        if let Ok(Some(status)) = session.child.try_wait() {
                            exit_code = status.exit_code() as i32;
                        } else {
                            let _ = session.child.kill();
                        }
                    }
                    if guard.sessions.is_empty() && guard.running {
                        guard.last_exit = Some(RuntimeExitInfo {
                            code: exit_code,
                            at: now_millis(),
                        });
                        all_exited = true;
                    }
                }
                let _ = app_for_reader.emit_to(
                    "main",
                    RUNTIME_EVENT_CHANNEL,
                    json!({
                        "pluginId": TERMINAL_RUNTIME_PLUGIN_ID,
                        "kind": "event",
                        "event": "pty.exit",
                        "payload": {
                            "sessionId": sid_for_reader,
                            "exitCode": exit_code,
                            "signal": Value::Null,
                        }
                    }),
                );
                if all_exited {
                    let _ = app_for_reader.emit_to(
                        "main",
                        RUNTIME_EVENT_CHANNEL,
                        json!({
                            "pluginId": TERMINAL_RUNTIME_PLUGIN_ID,
                            "kind": "exit",
                            "code": exit_code,
                            "starting": false,
                            "stderrTail": [],
                        }),
                    );
                }
            })
            .map_err(|e| format!("启动 PTY 读取线程失败：{e}"))?;

        Ok(json!({
            "sessionId": session_id,
            "shell": shell.kind,
            "shellLabel": shell.label,
            "shellPath": shell.path,
            "pid": child_pid,
        }))
    }

    fn pty_write(&self, params: &Value) -> Result<Value, String> {
        let session_id = params
            .get("sessionId")
            .and_then(Value::as_str)
            .ok_or_else(|| "缺少 sessionId".to_string())?;
        let data = params.get("data").and_then(Value::as_str).unwrap_or("");
        let writer = {
            let guard = self
                .terminal
                .lock()
                .map_err(|_| "终端状态锁异常".to_string())?;
            let session = guard
                .sessions
                .get(session_id)
                .ok_or_else(|| "终端会话已结束，请重新打开".to_string())?;
            Arc::clone(&session.writer)
        };
        let mut w = writer
            .lock()
            .map_err(|_| "终端写入锁异常".to_string())?;
        w.write_all(data.as_bytes())
            .map_err(|e| format!("写入终端失败：{e}"))?;
        let _ = w.flush();
        Ok(json!({ "ok": true }))
    }

    fn pty_resize(&self, params: &Value) -> Result<Value, String> {
        let session_id = params
            .get("sessionId")
            .and_then(Value::as_str)
            .ok_or_else(|| "缺少 sessionId".to_string())?;
        let cols = params.get("cols").and_then(Value::as_u64).unwrap_or(0) as u16;
        let rows = params.get("rows").and_then(Value::as_u64).unwrap_or(0) as u16;
        let guard = self
            .terminal
            .lock()
            .map_err(|_| "终端状态锁异常".to_string())?;
        let session = guard
            .sessions
            .get(session_id)
            .ok_or_else(|| "终端会话已结束，请重新打开".to_string())?;
        if cols > 0 && rows > 0 {
            session
                .master
                .resize(PtySize {
                    rows,
                    cols,
                    pixel_width: 0,
                    pixel_height: 0,
                })
                .map_err(|e| format!("调整终端尺寸失败：{e}"))?;
        }
        Ok(json!({ "ok": true }))
    }

    fn pty_kill(&self, params: &Value) -> Result<Value, String> {
        let Some(session_id) = params.get("sessionId").and_then(Value::as_str) else {
            return Ok(json!({ "ok": true }));
        };
        let removed = self
            .terminal
            .lock()
            .ok()
            .and_then(|mut g| g.sessions.remove(session_id));
        if let Some(mut session) = removed {
            let _ = session.child.kill();
        }
        Ok(json!({ "ok": true }))
    }

    fn kill_all_terminal_sessions(&self) {
        let drained: Vec<PtySession> = self
            .terminal
            .lock()
            .map(|mut g| {
                g.running = false;
                g.sessions.drain().map(|(_, s)| s).collect()
            })
            .unwrap_or_default();
        for mut session in drained {
            let _ = session.child.kill();
        }
    }
}

fn list_shells() -> Vec<ShellCandidate> {
    #[cfg(windows)]
    {
        let program_files =
            std::env::var("ProgramFiles").unwrap_or_else(|_| r"C:\Program Files".to_string());
        let system_root =
            std::env::var("SystemRoot").unwrap_or_else(|_| r"C:\Windows".to_string());
        let comspec = std::env::var("COMSPEC")
            .unwrap_or_else(|_| format!(r"{system_root}\System32\cmd.exe"));

        let pwsh = format!(r"{program_files}\PowerShell\7\pwsh.exe");
        let ps = format!(r"{system_root}\System32\WindowsPowerShell\v1.0\powershell.exe");

        vec![
            ShellCandidate {
                kind: "pwsh".to_string(),
                label: "PowerShell 7".to_string(),
                available: Path::new(&pwsh).is_file(),
                path: pwsh,
            },
            ShellCandidate {
                kind: "powershell".to_string(),
                label: "Windows PowerShell".to_string(),
                available: Path::new(&ps).is_file(),
                path: ps,
            },
            ShellCandidate {
                kind: "cmd".to_string(),
                label: "命令提示符".to_string(),
                available: Path::new(&comspec).is_file(),
                path: comspec,
            },
        ]
    }
    #[cfg(not(windows))]
    {
        let shell = std::env::var("SHELL").unwrap_or_else(|_| "/bin/bash".to_string());
        vec![ShellCandidate {
            kind: "bash".to_string(),
            label: "默认 shell".to_string(),
            available: Path::new(&shell).is_file(),
            path: shell,
        }]
    }
}

fn resolve_shell(kind: &str) -> Result<ShellCandidate, String> {
    let candidates = list_shells();
    let chosen = candidates
        .iter()
        .find(|c| c.kind == kind)
        .or_else(|| candidates.iter().find(|c| c.available))
        .or_else(|| candidates.first())
        .cloned()
        .ok_or_else(|| "本机没有可用的 shell".to_string())?;
    if !chosen.available {
        return Err(format!("找不到 {}：{}", chosen.label, chosen.path));
    }
    Ok(chosen)
}

fn shell_args(kind: &str) -> Vec<&'static str> {
    match kind {
        "cmd" => vec!["/K", "chcp 65001>nul"],
        "pwsh" | "powershell" => vec!["-NoLogo", "-NoExit", "-Command", POWERSHELL_UTF8_SCRIPT],
        _ => Vec::new(),
    }
}

/// 从字节缓冲中消费合法 UTF-8 前缀，将末尾尚未收齐的多字节字符留在 `buf` 中等待下一块。
fn drain_valid_utf8(buf: &mut Vec<u8>) -> String {
    let mut out = String::new();
    loop {
        match std::str::from_utf8(buf) {
            Ok(valid) => {
                out.push_str(valid);
                buf.clear();
                break;
            }
            Err(err) => {
                let valid_up_to = err.valid_up_to();
                if valid_up_to > 0 {
                    out.push_str(&String::from_utf8_lossy(&buf[..valid_up_to]));
                }
                if let Some(error_len) = err.error_len() {
                    out.push('\u{FFFD}');
                    buf.drain(..valid_up_to + error_len);
                } else {
                    buf.drain(..valid_up_to);
                    break;
                }
            }
        }
    }
    out
}

