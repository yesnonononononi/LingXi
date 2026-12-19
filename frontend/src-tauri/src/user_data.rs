//! 用户数据目录解析与历史包名目录接管。

use std::fs;
use std::path::{Path, PathBuf};

const CURRENT_DIR_NAME: &str = "LingXi";
const LEGACY_DIR_NAME: &str = "aether-agent-chat";
const DEVELOPMENT_SUFFIX: &str = "-development";

/// 是否为发布打包态（release 构建）。
pub fn is_packaged() -> bool {
    !cfg!(debug_assertions)
}

/// 返回用户目录（Windows 上优先 `USERPROFILE`）。
pub fn home_dir() -> PathBuf {
    std::env::var_os("USERPROFILE")
        .or_else(|| std::env::var_os("HOME"))
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from("."))
}

/// 返回 Roaming AppData 根目录（Windows 为 `%APPDATA%`）。
fn roaming_app_data_dir() -> PathBuf {
    std::env::var_os("APPDATA")
        .map(PathBuf::from)
        .unwrap_or_else(|| home_dir().join("AppData").join("Roaming"))
}

/// 解析 LingXi 业务数据目录：安装版 `%APPDATA%\LingXi`，开发版 `%APPDATA%\LingXi-development`。
///
/// 若当前目录尚不存在但存在历史目录 `aether-agent-chat`，则原子改名接管；
/// 若当前目录已存在，保留历史目录不删除，避免并行安装或回退时丢失旧数据。
pub fn resolve_user_data_dir() -> PathBuf {
    let app_data = roaming_app_data_dir();
    let suffix = if is_packaged() { "" } else { DEVELOPMENT_SUFFIX };
    let current = app_data.join(format!("{CURRENT_DIR_NAME}{suffix}"));
    let legacy = app_data.join(format!("{LEGACY_DIR_NAME}{suffix}"));

    if current.exists() {
        return current;
    }

    if legacy.exists() {
        match fs::rename(&legacy, &current) {
            Ok(()) => return current,
            Err(err) => {
                eprintln!(
                    "[user_data] 接管历史数据目录失败（{} -> {}）：{err}",
                    legacy.display(),
                    current.display()
                );
                return legacy;
            }
        }
    }

    let _ = fs::create_dir_all(&current);
    current
}

/// 解析本机后端启动接入码路径。
///
/// 开发态与安装版状态目录隔离：
/// - 安装版：`~/.lingxi/remote/bootstrap-code`
/// - 开发态：`<repo_root>/.lingxi/development/remote/bootstrap-code`
pub fn resolve_local_bootstrap_code_path() -> PathBuf {
    if is_packaged() {
        return home_dir()
            .join(".lingxi")
            .join("remote")
            .join("bootstrap-code");
    }

    // 开发态从当前工作目录向上寻找包含 `.lingxi` 或 `pom.xml` 的仓库根
    if let Ok(cwd) = std::env::current_dir() {
        for ancestor in cwd.ancestors() {
            if ancestor.join("pom.xml").exists() || ancestor.join(".lingxi").exists() {
                return ancestor
                    .join(".lingxi")
                    .join("development")
                    .join("remote")
                    .join("bootstrap-code");
            }
        }
    }

    Path::new("..")
        .join(".lingxi")
        .join("development")
        .join("remote")
        .join("bootstrap-code")
}
