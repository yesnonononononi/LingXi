//! 桌面宿主行为开关：防止系统休眠与关闭窗口时隐藏到托盘。
//!
//! 偏好真源在后端 `settings.json` 的 `desktop` 节点，由前端推给宿主内存态；
//! 宿主不另建本地配置文件，避免出现两份真源。

use std::sync::mpsc::{self, RecvTimeoutError, Sender};
use std::sync::{Mutex, RwLock};
use std::thread::{self, JoinHandle};
use std::time::Duration;

use serde::{Deserialize, Serialize};

/// 防休眠线程重申系统请求的心跳：周期性重申比一次声明更抗系统策略回收。
const KEEP_AWAKE_HEARTBEAT: Duration = Duration::from_secs(30);

fn default_hide_on_close() -> bool {
    true
}

/// 前端推来的桌面行为偏好。
#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DesktopBehavior {
    /// 应用运行期间是否阻止系统进入睡眠与息屏。
    #[serde(default)]
    pub keep_awake: bool,
    /// 关闭主窗口时是否隐藏到托盘；关闭则点关闭按钮直接退出应用。
    #[serde(default = "default_hide_on_close")]
    pub hide_on_close: bool,
}

impl Default for DesktopBehavior {
    fn default() -> Self {
        Self {
            keep_awake: false,
            hide_on_close: true,
        }
    }
}

/// 防休眠线程句柄：系统声明是线程级的，状态跟着线程生灭。
struct KeepAwake {
    stop: Option<Sender<()>>,
    worker: Option<JoinHandle<()>>,
}

impl KeepAwake {
    /// 起一个持续声明「系统与屏幕需要保持可用」的线程；起线程失败返回 None，下次同步再试。
    fn start() -> Option<Self> {
        let (stop, receiver) = mpsc::channel::<()>();
        let worker = thread::Builder::new()
            .name("lx-keep-awake".to_string())
            .spawn(move || {
                loop {
                    claim_execution_state();
                    match receiver.recv_timeout(KEEP_AWAKE_HEARTBEAT) {
                        Err(RecvTimeoutError::Timeout) => continue,
                        // 收到停止信号或发送端被丢弃：退出前复位，避免请求残留。
                        _ => break,
                    }
                }
                release_execution_state();
            })
            .ok()?;
        Some(Self {
            stop: Some(stop),
            worker: Some(worker),
        })
    }

    /// 停线程并复位系统声明；调用方已把它从 store 里摘掉，这里不重复加锁。
    fn stop(mut self) {
        drop(self.stop.take());
        if let Some(worker) = self.worker.take() {
            let _ = worker.join();
        }
    }
}

/// 声明本线程运行期间系统与屏幕都不得进入休眠。
#[cfg(windows)]
fn claim_execution_state() {
    use windows_sys::Win32::System::Power::{
        SetThreadExecutionState, ES_CONTINUOUS, ES_DISPLAY_REQUIRED, ES_SYSTEM_REQUIRED,
    };
    let prev = unsafe {
        SetThreadExecutionState(ES_CONTINUOUS | ES_SYSTEM_REQUIRED | ES_DISPLAY_REQUIRED)
    };
    if prev == 0 {
        eprintln!("[desktop_behavior] 声明防休眠状态失败（SetThreadExecutionState 返回 0）");
    }
}

/// 复位本线程的休眠声明。
#[cfg(windows)]
fn release_execution_state() {
    use windows_sys::Win32::System::Power::{SetThreadExecutionState, ES_CONTINUOUS};
    let prev = unsafe { SetThreadExecutionState(ES_CONTINUOUS) };
    if prev == 0 {
        eprintln!("[desktop_behavior] 复位防休眠状态失败（SetThreadExecutionState 返回 0）");
    }
}

/// 桌面壳只发布 Windows 安装包，其它目标没有对应系统调用，保持空实现。
#[cfg(not(windows))]
fn claim_execution_state() {}

#[cfg(not(windows))]
fn release_execution_state() {}

/// 桌面宿主行为的内存态（进程内唯一，由前端同步）。
pub struct DesktopBehaviorStore {
    current: RwLock<DesktopBehavior>,
    keep_awake: Mutex<Option<KeepAwake>>,
}

impl DesktopBehaviorStore {
    pub fn new() -> Self {
        Self {
            current: RwLock::new(DesktopBehavior::default()),
            keep_awake: Mutex::new(None),
        }
    }

    /// 主窗口关闭时是否隐藏到托盘。
    pub fn hide_on_close(&self) -> bool {
        self.current
            .read()
            .unwrap_or_else(|e| e.into_inner())
            .hide_on_close
    }

    /// 应用一份偏好并立即生效；重复推送幂等。
    pub fn replace(&self, next: DesktopBehavior) -> DesktopBehavior {
        let (applied, stopped) = {
            let mut running = self
                .keep_awake
                .lock()
                .unwrap_or_else(|e| e.into_inner());
            let mut applied = next;
            let mut stopped = None;
            if next.keep_awake {
                if running.is_none() {
                    match KeepAwake::start() {
                        Some(guard) => *running = Some(guard),
                        None => {
                            eprintln!("[desktop_behavior] 启动防休眠线程失败，保持关闭状态");
                            applied.keep_awake = false;
                        }
                    }
                }
            } else {
                stopped = running.take();
            }
            *self.current.write().unwrap_or_else(|e| e.into_inner()) = applied;
            (applied, stopped)
        };
        // 释放锁后再等待线程退出，避免持锁 join。
        if let Some(guard) = stopped {
            guard.stop();
        }
        applied
    }

    /// 停止防休眠线程并在同一线程复位系统声明；重复调用幂等。
    pub fn stop(&self) {
        let stopped = {
            let mut running = self
                .keep_awake
                .lock()
                .unwrap_or_else(|e| e.into_inner());
            self.current
                .write()
                .unwrap_or_else(|e| e.into_inner())
                .keep_awake = false;
            running.take()
        };
        if let Some(guard) = stopped {
            guard.stop();
        }
    }
}

impl Drop for DesktopBehaviorStore {
    fn drop(&mut self) {
        self.stop();
    }
}
