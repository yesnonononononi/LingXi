//! Spring Boot 后端进程托管（含 Windows Job Object 生命周期绑定）。

use std::fs::{self, OpenOptions};
use std::net::{SocketAddr, TcpStream};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use crate::user_data;

/// 安装版与开发态默认后端端口。
pub const BACKEND_PORT: u16 = 8088;
pub const DEV_BACKEND_PORT: u16 = 8089;

const READY_TIMEOUT: Duration = Duration::from_secs(90);
const READY_POLL_INTERVAL: Duration = Duration::from_millis(300);

/// 返回当前构建档位的默认后端端口。
pub fn default_backend_port() -> u16 {
    if user_data::is_packaged() {
        BACKEND_PORT
    } else {
        DEV_BACKEND_PORT
    }
}

/// 返回当前构建档位的默认后端 origin。
pub fn default_backend_origin() -> String {
    format!("http://localhost:{}", default_backend_port())
}

#[cfg(windows)]
struct JobGuard(windows_sys::Win32::Foundation::HANDLE);

#[cfg(windows)]
unsafe impl Send for JobGuard {}

#[cfg(windows)]
impl Drop for JobGuard {
    fn drop(&mut self) {
        if !self.0.is_null() {
            unsafe {
                windows_sys::Win32::Foundation::CloseHandle(self.0);
            }
        }
    }
}

struct BackendProcess {
    child: Child,
    #[cfg(windows)]
    _job: Option<JobGuard>,
}

/// 托管后端生命周期的状态容器；仅结束本进程亲手拉起的 JVM。
pub struct BackendManager {
    inner: Mutex<Option<BackendProcess>>,
}

impl BackendManager {
    pub fn new() -> Self {
        Self {
            inner: Mutex::new(None),
        }
    }

    /// 启动或复用后端（适合在后台任务中调用，不阻塞首屏渲染）。
    pub async fn start_if_needed(&self, resources_dir: Option<PathBuf>, user_data_dir: PathBuf) {
        let port = default_backend_port();

        if is_port_open(port) {
            if !wait_until_reused_ready(port).await {
                crate::path_safety::host_log(
                    &user_data_dir,
                    "WARN",
                    "Backend",
                    &format!("端口 127.0.0.1:{port} 已被其他进程占用且未通过 LingXi /startup/ready 校验，跳过复用"),
                );
            }
            return;
        }

        // 开发态不自动拉起旧 target jar，直接等待开发者在 IDE 中启动的 8089 后端。
        if !user_data::is_packaged() {
            return;
        }

        let Some(raw_res_dir) = resources_dir else {
            return;
        };
        let res_dir = strip_verbatim_prefix(&raw_res_dir);
        let backend_dir = {
            let nested = res_dir.join("resources").join("backend");
            if nested.exists() {
                nested
            } else {
                res_dir.join("backend")
            }
        };
        let runtime_dir = backend_dir.join("runtime");
        let jar_path = backend_dir.join("app.jar");
        let java_exe = runtime_dir
            .join("bin")
            .join(if cfg!(windows) { "javaw.exe" } else { "java" });

        if !jar_path.exists() || !java_exe.exists() {
            crate::path_safety::host_log(
                &user_data_dir,
                "ERROR",
                "Backend",
                &format!("缺少后端运行产物: jar={:?} java={:?}", jar_path, java_exe),
            );
            return;
        }

        let app_dir = strip_verbatim_prefix(
            &std::env::var_os("LINGXI_SANDBOX_APPLICATION_DIRECTORY")
                .map(PathBuf::from)
                .or_else(|| {
                    std::env::current_exe()
                        .ok()
                        .and_then(|p| p.parent().map(Path::to_path_buf))
                })
                .unwrap_or_else(|| user_data_dir.clone()),
        );

        let log_dir = resolve_writable_dir(&app_dir.join("logs"), &user_data_dir.join("logs"));
        let log_file_path = user_data_dir.join("logs").join("backend-stdout.log");
        if let Some(parent) = log_file_path.parent() {
            let _ = fs::create_dir_all(parent);
        }

        let stdout_file = OpenOptions::new()
            .create(true)
            .append(true)
            .open(&log_file_path)
            .ok();
        let stderr_file = stdout_file.as_ref().and_then(|f| f.try_clone().ok());

        let sandbox_state = std::env::var("LINGXI_SANDBOX_STATE_DIRECTORY")
            .unwrap_or_else(|_| user_data_dir.join("sandbox").to_string_lossy().into_owned());
        let effective_log_dir = std::env::var("LINGXI_LOG_DIR")
            .unwrap_or_else(|_| log_dir.to_string_lossy().into_owned());
        let active_profile =
            std::env::var("LX_SPRING_PROFILE").unwrap_or_else(|_| "prod".to_string());

        let mut cmd = Command::new(&java_exe);
        cmd.current_dir(&user_data_dir)
            .args([
                "-Dfile.encoding=UTF-8",
                "-Duser.language=zh",
                "-Duser.country=CN",
                "-Xms64m",
                "-Xmx512m",
                "-Xss512k",
                "-XX:MaxMetaspaceSize=192m",
                "-XX:ReservedCodeCacheSize=96m",
                "-XX:G1PeriodicGCInterval=30000",
                "-XX:MinHeapFreeRatio=10",
                "-XX:MaxHeapFreeRatio=40",
                "-jar",
            ])
            .arg(&jar_path)
            .arg(format!("--server.port={port}"))
            .arg(format!(
                "--lingxi.sandbox.application-directory={}",
                app_dir.display()
            ))
            .arg(format!("--lingxi.sandbox.state-directory={sandbox_state}"))
            .arg(format!("--lingxi.log.dir={effective_log_dir}"))
            .arg(format!("--spring.profiles.active={active_profile}"))
            .stdin(Stdio::null());

        if let Some(out) = stdout_file {
            cmd.stdout(Stdio::from(out));
        } else {
            cmd.stdout(Stdio::null());
        }
        if let Some(err) = stderr_file {
            cmd.stderr(Stdio::from(err));
        } else {
            cmd.stderr(Stdio::null());
        }

        #[cfg(windows)]
        {
            use std::os::windows::process::CommandExt;
            const CREATE_NO_WINDOW: u32 = 0x0800_0000;
            cmd.creation_flags(CREATE_NO_WINDOW);
        }

        match cmd.spawn() {
            Ok(child) => {
                #[cfg(windows)]
                let job = attach_kill_on_close_job(&child);
                if let Ok(mut guard) = self.inner.lock() {
                    *guard = Some(BackendProcess {
                        child,
                        #[cfg(windows)]
                        _job: job,
                    });
                }
                wait_until_ready(port).await;
            }
            Err(err) => {
                eprintln!("[Backend] 启动后端进程失败: {err}");
            }
        }
    }

    /// 停止由本进程拉起的后端 JVM。
    pub fn stop(&self) {
        if let Ok(mut guard) = self.inner.lock() {
            if let Some(mut proc_handle) = guard.take() {
                let _ = proc_handle.child.kill();
                let _ = proc_handle.child.wait();
                // Windows 上 Drop JobGuard 会同步关闭 Job 句柄，由内核兜底清理整棵子进程树。
            }
        }
    }
}

#[cfg(windows)]
fn attach_kill_on_close_job(child: &Child) -> Option<JobGuard> {
    use std::mem::size_of;
    use std::os::windows::io::AsRawHandle;
    use windows_sys::Win32::System::JobObjects::{
        AssignProcessToJobObject, CreateJobObjectW, JobObjectExtendedLimitInformation,
        SetInformationJobObject, JOBOBJECT_EXTENDED_LIMIT_INFORMATION,
        JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE,
    };

    unsafe {
        let job = CreateJobObjectW(std::ptr::null(), std::ptr::null());
        if job.is_null() {
            return None;
        }
        let mut info: JOBOBJECT_EXTENDED_LIMIT_INFORMATION = std::mem::zeroed();
        info.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE;
        let ok = SetInformationJobObject(
            job,
            JobObjectExtendedLimitInformation,
            &info as *const _ as *const _,
            size_of::<JOBOBJECT_EXTENDED_LIMIT_INFORMATION>() as u32,
        );
        if ok == 0 {
            windows_sys::Win32::Foundation::CloseHandle(job);
            return None;
        }
        let proc_handle = child.as_raw_handle() as windows_sys::Win32::Foundation::HANDLE;
        if AssignProcessToJobObject(job, proc_handle) == 0 {
            windows_sys::Win32::Foundation::CloseHandle(job);
            return None;
        }
        Some(JobGuard(job))
    }
}

fn is_port_open(port: u16) -> bool {
    let addr: SocketAddr = ([127, 0, 0, 1], port).into();
    TcpStream::connect_timeout(&addr, Duration::from_millis(800)).is_ok()
}

fn resolve_writable_dir(preferred: &Path, fallback: &Path) -> PathBuf {
    if fs::create_dir_all(preferred).is_ok() {
        let probe = preferred.join(".lx-write-probe");
        if fs::write(&probe, b"").is_ok() {
            let _ = fs::remove_file(&probe);
            return preferred.to_path_buf();
        }
    }
    let _ = fs::create_dir_all(fallback);
    fallback.to_path_buf()
}

async fn wait_until_reused_ready(port: u16) -> bool {
    let client = reqwest::Client::builder()
        .timeout(Duration::from_millis(1500))
        .build();
    let Ok(client) = client else { return false };
    let url = format!("http://127.0.0.1:{port}/startup/ready");
    let deadline = Instant::now() + READY_TIMEOUT;
    while Instant::now() < deadline {
        match client.get(&url).send().await {
            Ok(resp) => {
                let status = resp.status().as_u16();
                if status == 503 {
                    tokio::time::sleep(READY_POLL_INTERVAL).await;
                    continue;
                }
                if !resp.status().is_success() {
                    return false;
                }
                // 校验响应体确实包含 LingXi 就绪结构（JSON 对象且含 ready/status 字段），避免误把其它本机服务当作后端
                if let Ok(body) = resp.json::<serde_json::Value>().await {
                    let is_lingxi = body.is_object()
                        && (body.get("ready").is_some()
                            || body.get("status").is_some()
                            || body.get("data").and_then(|d| d.get("ready")).is_some());
                    return is_lingxi;
                }
                return false;
            }
            Err(_) => return false,
        }
    }
    false
}

async fn wait_until_ready(port: u16) {
    let client = reqwest::Client::builder()
        .timeout(Duration::from_millis(1500))
        .build();
    let Ok(client) = client else { return };
    let url = format!("http://127.0.0.1:{port}/startup/ready");
    let deadline = Instant::now() + READY_TIMEOUT;
    while Instant::now() < deadline {
        if let Ok(resp) = client.get(&url).send().await {
            if resp.status().is_success() {
                return;
            }
        }
        tokio::time::sleep(READY_POLL_INTERVAL).await;
    }
}

/// 去掉 Windows 扩展路径前缀 `\\?\`，避免 `javaw.exe -jar` 无法识别 verbatim 路径。
fn strip_verbatim_prefix(path: &Path) -> PathBuf {
    #[cfg(windows)]
    {
        let raw = path.to_string_lossy();
        if let Some(stripped) = raw.strip_prefix(r"\\?\UNC\") {
            return PathBuf::from(format!(r"\\{stripped}"));
        }
        if let Some(stripped) = raw.strip_prefix(r"\\?\") {
            return PathBuf::from(stripped);
        }
    }
    path.to_path_buf()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn backend_ports_remain_distinct_for_prod_and_dev() {
        assert_eq!(BACKEND_PORT, 8088);
        assert_eq!(DEV_BACKEND_PORT, 8089);
        assert_ne!(BACKEND_PORT, DEV_BACKEND_PORT);
    }

    #[test]
    fn strip_verbatim_prefix_preserves_normal_paths() {
        let normal = PathBuf::from("D:/Code/LingXi/app.jar");
        assert_eq!(strip_verbatim_prefix(&normal), normal);
    }

    #[cfg(windows)]
    #[test]
    fn strip_verbatim_prefix_removes_windows_extended_prefix() {
        assert_eq!(
            strip_verbatim_prefix(Path::new(r"\\?\D:\Code\LingXi\backend\app.jar")),
            PathBuf::from(r"D:\Code\LingXi\backend\app.jar")
        );
        assert_eq!(
            strip_verbatim_prefix(Path::new(r"\\?\UNC\fileserver\share\app.jar")),
            PathBuf::from(r"\\fileserver\share\app.jar")
        );
    }
}
