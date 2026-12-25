//! Spring Boot 后端进程托管（含 Windows Job Object 生命周期绑定）。

use std::fs::{self, OpenOptions};
use std::net::{SocketAddr, TcpStream};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use serde::Serialize;

use crate::user_data;

/// 安装版与开发态默认后端端口。
pub const BACKEND_PORT: u16 = 8088;
pub const DEV_BACKEND_PORT: u16 = 8089;

const READY_TIMEOUT: Duration = Duration::from_secs(90);
const READY_POLL_INTERVAL: Duration = Duration::from_millis(300);
/// 单次就绪探针的请求上限：探针只在本机回环上打，等不到响应就该轮到下一轮判定。
const PROBE_TIMEOUT: Duration = Duration::from_millis(1500);
/// 清单缺失时的启动参数兜底：与 frontend/scripts/backend-bundle.mjs 的 DEFAULT_JVM_ARGS 同值。
const DEFAULT_JVM_ARGS: &[&str] = &[
    "-Dfile.encoding=UTF-8",
    "-Duser.language=zh",
    "-Duser.country=CN",
    "-Djava.awt.headless=true",
    "-Xms192m",
    "-Xmx768m",
    "-Xss512k",
    "-XX:MaxMetaspaceSize=192m",
    "-XX:ReservedCodeCacheSize=96m",
    "-XX:G1PeriodicGCInterval=30000",
    "-XX:MinHeapFreeRatio=10",
    "-XX:MaxHeapFreeRatio=40",
];
/// 相对安装后端目录的 jar 路径：清单与启动自检共用同一份相对路径约定。
const BUNDLE_JAR_RELATIVE: &str = "app/app.jar";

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

/// 宿主托管后端的启动失败归因。
///
/// <p>前端按 [`BootFailure::code`] 映射文案：原因必须可枚举、可本地化，不收自由文本。</p>
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BootFailure {
    /// 端口被别的程序占用，且对方没有通过就绪探针。
    PortBusy,
    /// 缺少后端运行产物（app.jar / Java 运行时缺失，或取不到资源目录）。
    ArtifactMissing,
    /// 拉起 JVM 失败。
    SpawnFailed,
    /// 拉起的 JVM 在就绪前退出。
    Exited,
    /// 超过就绪等待上限。
    Timeout,
}

impl BootFailure {
    /// 对外机器码。
    pub fn code(self) -> &'static str {
        match self {
            BootFailure::PortBusy => "portBusy",
            BootFailure::ArtifactMissing => "artifactMissing",
            BootFailure::SpawnFailed => "spawnFailed",
            BootFailure::Exited => "exited",
            BootFailure::Timeout => "timeout",
        }
    }
}

/// 宿主托管后端的启动状态。
///
/// <p>置位：`start_if_needed` 一进来就是 `Starting`，探针放行置 `Ready`，失败分支置 `Failed`，
/// 开发态（宿主不拉起后端）置 `Unmanaged`。清除：只有 `begin_retry` 能把 `Failed` 重置为
/// `Starting`；就绪之后不再回退。</p>
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BootState {
    /// 宿主不托管后端（开发态），首屏不等待。
    Unmanaged,
    Starting,
    Ready,
    Failed(BootFailure),
}

impl BootState {
    /// 对外阶段名。
    pub fn phase(self) -> &'static str {
        match self {
            BootState::Unmanaged => "unmanaged",
            BootState::Starting => "starting",
            BootState::Ready => "ready",
            BootState::Failed(_) => "failed",
        }
    }

    /// 失败归因；非失败态为 `None`。
    pub fn failure(self) -> Option<BootFailure> {
        match self {
            BootState::Failed(failure) => Some(failure),
            _ => None,
        }
    }
}

/// 「后端为什么还没就绪」的对外形态。
///
/// <p>就绪判据本身是 `GET /startup/ready` 200，这份状态只回答失败归因，不替代探针。</p>
#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct BootReport {
    /// unmanaged / starting / ready / failed
    pub phase: &'static str,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub reason: Option<&'static str>,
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
    /// 启动状态；与进程句柄分两把锁，读状态不必等拉起流程。
    boot: Mutex<BootState>,
}

impl BackendManager {
    pub fn new() -> Self {
        Self {
            inner: Mutex::new(None),
            boot: Mutex::new(BootState::Starting),
        }
    }

    /// 当前启动状态（未开始即按 `Starting` 上报：让前端继续等，而不是一上来判失败）。
    pub fn report(&self) -> BootReport {
        let state = self.state();
        BootReport {
            phase: state.phase(),
            reason: state.failure().map(BootFailure::code),
        }
    }

    /// 只允许从失败态重来一轮；其它状态返回 false，避免重复拉起。
    pub fn begin_retry(&self) -> bool {
        match self.boot.lock() {
            Ok(mut guard) if matches!(*guard, BootState::Failed(_)) => {
                *guard = BootState::Starting;
                true
            }
            _ => false,
        }
    }

    fn state(&self) -> BootState {
        self.boot.lock().map(|guard| *guard).unwrap_or(BootState::Starting)
    }

    fn set_state(&self, next: BootState) {
        if let Ok(mut guard) = self.boot.lock() {
            *guard = next;
        }
    }

    /// 启动或复用后端（适合在后台任务中调用，不阻塞首屏渲染）。
    ///
    /// <p>每条退出路径都要把结论落到 [`BootState`]：首屏挂载与否由 `/startup/ready` 探针决定，
    /// 宿主侧负责回答「为什么还没就绪」。</p>
    pub async fn start_if_needed(&self, resources_dir: Option<PathBuf>, user_data_dir: PathBuf) {
        self.set_state(BootState::Starting);
        let port = default_backend_port();
        let ready_url = format!("http://127.0.0.1:{port}/startup/ready");
        let client = reqwest::Client::new();

        if is_port_open(port) {
            // 端口上已经有服务：只接受通过就绪探针的那一个，其余归因为端口被占用。
            let started = Instant::now();
            let state = self.await_ready(&client, &ready_url).await;
            self.log_boot_result(&user_data_dir, state, started.elapsed());
            return;
        }

        // 开发态不自动拉起旧 target jar，直接等待开发者在 IDE 中启动的 8089 后端。
        if !user_data::is_packaged() {
            self.set_state(BootState::Unmanaged);
            return;
        }

        let Some(raw_res_dir) = resources_dir else {
            self.set_state(BootState::Failed(BootFailure::ArtifactMissing));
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
        let jar_path = backend_dir.join(BUNDLE_JAR_RELATIVE);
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
            self.set_state(BootState::Failed(BootFailure::ArtifactMissing));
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

        // 后端进程的工作目录直接落在用户数据目录：先显式落盘，
        // 否则目录不可写时 spawn 只会报「目录名无效」，与真实原因错位。
        if let Err(err) = fs::create_dir_all(&user_data_dir) {
            crate::path_safety::host_log(
                &user_data_dir,
                "ERROR",
                "Backend",
                &format!("创建用户数据目录失败: {err}"),
            );
            self.set_state(BootState::Failed(BootFailure::SpawnFailed));
            return;
        }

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

        let jvm_args = read_jvm_args(&backend_dir);
        let launch = BackendLaunchSpec {
            java_exe: &java_exe,
            jar_path: &jar_path,
            user_data_dir: &user_data_dir,
            jvm_args: &jvm_args,
            port,
            app_dir: &app_dir,
            sandbox_state: &sandbox_state,
            log_dir: &effective_log_dir,
            active_profile: &active_profile,
        };
        let mut cmd = build_backend_command(&launch);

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
                let started = Instant::now();
                let state = self.await_ready(&client, &ready_url).await;
                self.log_boot_result(&user_data_dir, state, started.elapsed());
            }
            Err(err) => {
                crate::path_safety::host_log(
                    &user_data_dir,
                    "ERROR",
                    "Backend",
                    &format!("启动后端进程失败: {err}"),
                );
                self.set_state(BootState::Failed(BootFailure::SpawnFailed));
            }
        }
    }

    /// 轮询就绪探针直到有结论，并把结论落到状态里；判失败时收掉本轮拉起的进程。
    async fn await_ready(&self, client: &reqwest::Client, ready_url: &str) -> BootState {
        let deadline = Instant::now() + READY_TIMEOUT;
        let state = loop {
            let probe = probe_ready(client, ready_url).await;
            let decision = decide_boot_step(probe, self.child_exited(), Instant::now() >= deadline);
            match decision {
                BootDecision::Ready => break BootState::Ready,
                BootDecision::KeepWaiting => tokio::time::sleep(READY_POLL_INTERVAL).await,
                BootDecision::Fail(failure) => break BootState::Failed(failure),
            }
        };
        if matches!(state, BootState::Failed(_)) {
            // 判失败就收掉本轮拉起的进程：超时但 JVM 还活着时，重试不能再起第二个。
            self.stop();
        }
        self.set_state(state);
        state
    }

    /// 本进程拉起的 JVM 是否已经退出（顺带回收子进程句柄）。
    fn child_exited(&self) -> bool {
        match self.inner.lock() {
            Ok(mut guard) => match guard.as_mut() {
                Some(process) => matches!(process.child.try_wait(), Ok(Some(_))),
                None => false,
            },
            Err(_) => false,
        }
    }

    /// 把一轮启动的耗时与结论写进宿主日志，作为冷启动基线读数。
    fn log_boot_result(&self, user_data_dir: &Path, state: BootState, elapsed: Duration) {
        let level = if matches!(state, BootState::Ready) { "INFO" } else { "WARN" };
        let detail = match state.failure() {
            Some(failure) => format!("后端未就绪：{}", failure.code()),
            None => format!("后端状态：{}", state.phase()),
        };
        crate::path_safety::host_log(
            user_data_dir,
            level,
            "Backend",
            &format!("{detail}，耗时 {}ms", elapsed.as_millis()),
        );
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

/// 一次就绪探针的观察结果。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum ProbeOutcome {
    /// 返回 200：启动期走完。
    Ready,
    /// 返回 503 或连不上：后端还在启动。
    Pending,
    /// 其它状态码：端口上站着别的服务。
    Foreign,
}

/// 一轮轮询里的一步判定结论。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum BootDecision {
    Ready,
    KeepWaiting,
    Fail(BootFailure),
}

/// 单步判定：只由本轮观察值决定。
///
/// <p>探针已放行就以探针为准；子进程已经退出时不该再等满 `READY_TIMEOUT`；
/// 端口上站着别的服务立刻判端口被占用。</p>
fn decide_boot_step(probe: ProbeOutcome, child_exited: bool, timed_out: bool) -> BootDecision {
    if probe == ProbeOutcome::Ready {
        return BootDecision::Ready;
    }
    if child_exited {
        return BootDecision::Fail(BootFailure::Exited);
    }
    if probe == ProbeOutcome::Foreign {
        return BootDecision::Fail(BootFailure::PortBusy);
    }
    if timed_out {
        return BootDecision::Fail(BootFailure::Timeout);
    }
    BootDecision::KeepWaiting
}

/// 探一次 `/startup/ready`：判据只有状态码 —— 后端契约显式只返回状态码，不返回信封。
async fn probe_ready(client: &reqwest::Client, url: &str) -> ProbeOutcome {
    match client.get(url).timeout(PROBE_TIMEOUT).send().await {
        Ok(response) => match response.status().as_u16() {
            200 => ProbeOutcome::Ready,
            503 => ProbeOutcome::Pending,
            _ => ProbeOutcome::Foreign,
        },
        Err(_) => ProbeOutcome::Pending,
    }
}

/// 读 bundle 的 manifest.json 里的 jvmArgs；清单缺失或字段不可用时回退内置常量。
fn read_jvm_args(backend_dir: &Path) -> Vec<String> {
    #[derive(serde::Deserialize)]
    #[serde(rename_all = "camelCase")]
    struct BundleManifest {
        jvm_args: Option<Vec<String>>,
    }
    let raw = fs::read_to_string(backend_dir.join("manifest.json"));
    if let Ok(text) = raw {
        if let Ok(manifest) = serde_json::from_str::<BundleManifest>(&text) {
            if let Some(args) = manifest.jvm_args {
                if !args.is_empty() {
                    return args;
                }
            }
        }
    }
    DEFAULT_JVM_ARGS.iter().map(|arg| (*arg).to_string()).collect()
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

struct BackendLaunchSpec<'a> {
    java_exe: &'a Path,
    jar_path: &'a Path,
    user_data_dir: &'a Path,
    jvm_args: &'a [String],
    port: u16,
    app_dir: &'a Path,
    sandbox_state: &'a str,
    log_dir: &'a str,
    active_profile: &'a str,
}

/// 组装桌面端启动随包后端的命令：
/// - 进程工作目录直接落在用户数据目录（与 Java `user.dir` 天然一致，不再传 `-Duser.dir`）；
/// - `-jar` 传安装目录下解析出的 `resources/backend/app/app.jar` 绝对路径，避免相对路径受 `user.dir` 影响。
fn build_backend_command(spec: &BackendLaunchSpec<'_>) -> Command {
    let mut cmd = Command::new(spec.java_exe);
    cmd.current_dir(spec.user_data_dir);
    cmd.args(spec.jvm_args);
    cmd.arg("-jar")
        .arg(spec.jar_path)
        .arg(format!("--server.port={}", spec.port))
        .arg(format!(
            "--lingxi.sandbox.application-directory={}",
            spec.app_dir.display()
        ))
        .arg(format!(
            "--lingxi.sandbox.state-directory={}",
            spec.sandbox_state
        ))
        .arg(format!("--lingxi.log.dir={}", spec.log_dir))
        .arg(format!("--spring.profiles.active={}", spec.active_profile))
        .stdin(Stdio::null());
    cmd
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ready_probe_wins_over_late_exit_flag() {
        assert_eq!(
            decide_boot_step(ProbeOutcome::Ready, true, true),
            BootDecision::Ready
        );
    }

    #[test]
    fn exited_process_fails_without_waiting_for_timeout() {
        assert_eq!(
            decide_boot_step(ProbeOutcome::Pending, true, false),
            BootDecision::Fail(BootFailure::Exited)
        );
    }

    #[test]
    fn foreign_service_on_port_reports_port_busy() {
        assert_eq!(
            decide_boot_step(ProbeOutcome::Foreign, false, false),
            BootDecision::Fail(BootFailure::PortBusy)
        );
    }

    #[test]
    fn pending_probe_only_fails_after_timeout() {
        assert_eq!(
            decide_boot_step(ProbeOutcome::Pending, false, false),
            BootDecision::KeepWaiting
        );
        assert_eq!(
            decide_boot_step(ProbeOutcome::Pending, false, true),
            BootDecision::Fail(BootFailure::Timeout)
        );
    }

    #[test]
    fn boot_report_carries_failure_code_only_when_failed() {
        let failed = BootState::Failed(BootFailure::PortBusy);
        assert_eq!(failed.phase(), "failed");
        assert_eq!(failed.failure(), Some(BootFailure::PortBusy));
        assert_eq!(failed.failure().map(BootFailure::code), Some("portBusy"));

        assert_eq!(BootState::Ready.failure(), None);
        assert_eq!(BootState::Starting.phase(), "starting");
        assert_eq!(BootState::Unmanaged.phase(), "unmanaged");
    }

    #[test]
    fn retry_is_only_allowed_from_failed_state() {
        let manager = BackendManager::new();
        manager.set_state(BootState::Failed(BootFailure::Timeout));
        assert!(manager.begin_retry(), "失败态必须能重来一轮");
        assert_eq!(manager.report().phase, "starting");
        assert!(!manager.begin_retry(), "启动中不许重复拉起");

        manager.set_state(BootState::Ready);
        assert!(!manager.begin_retry(), "已就绪不许重复拉起");
    }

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

    #[test]
    fn backend_command_uses_absolute_jar_path_without_appcds_or_user_dir_override() {
        let install_dir = PathBuf::from(if cfg!(windows) {
            r"D:\ide\LX"
        } else {
            "/opt/LX"
        });
        let backend_dir = install_dir.join("resources").join("backend");
        let java_exe = backend_dir.join("runtime").join("bin").join("javaw.exe");
        let jar_path = backend_dir.join(BUNDLE_JAR_RELATIVE);
        let user_data_dir = PathBuf::from(if cfg!(windows) {
            r"C:\Users\demo\AppData\Roaming\LingXi"
        } else {
            "/home/demo/.lingxi"
        });
        let jvm_args = vec!["-Xmx768m".to_string()];
        let cmd = build_backend_command(&BackendLaunchSpec {
            java_exe: &java_exe,
            jar_path: &jar_path,
            user_data_dir: &user_data_dir,
            jvm_args: &jvm_args,
            port: BACKEND_PORT,
            app_dir: &install_dir,
            sandbox_state: "sandbox",
            log_dir: "logs",
            active_profile: "prod",
        });

        assert_eq!(cmd.get_current_dir(), Some(user_data_dir.as_path()));
        let args: Vec<String> = cmd
            .get_args()
            .map(|a| a.to_string_lossy().into_owned())
            .collect();
        let jar_pos = args.iter().position(|a| a == "-jar").expect("缺少 -jar 参数");
        let jar_arg = Path::new(&args[jar_pos + 1]);
        assert!(jar_arg.is_absolute(), "-jar 必须传绝对路径，避免受 user.dir 影响");
        assert_eq!(jar_arg, jar_path.as_path());
        assert!(
            !args.iter().any(|a| a.starts_with("-Duser.dir=")),
            "不应再传 -Duser.dir 覆盖进程工作目录"
        );
        assert!(
            !args.iter().any(|a| a.starts_with("-XX:SharedArchiveFile=")),
            "不应再挂载已清理的 AppCDS 归档"
        );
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
