//! 路径安全校验、标识符规范化、时间戳与宿主诊断日志公共工具。

use std::fs::{self, OpenOptions};
use std::io::Write;
use std::path::{Component, Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

/// 词法级路径规范化（仅折叠 `.` 与 `..`，不访问文件系统）。
pub fn normalize_lexical(path: &Path) -> PathBuf {
    let mut out = PathBuf::new();
    for comp in path.components() {
        match comp {
            Component::CurDir => {}
            Component::ParentDir => {
                out.pop();
            }
            other => out.push(other.as_os_str()),
        }
    }
    out
}

/// 校验插件 ID：`^[a-z0-9](?:[a-z0-9.-]{0,61}[a-z0-9])?$` 且不含 `..` / `__`。
pub fn is_valid_plugin_id(id: &str) -> bool {
    let bytes = id.as_bytes();
    if bytes.is_empty() || bytes.len() > 63 {
        return false;
    }
    if bytes.len() == 1 {
        return bytes[0].is_ascii_lowercase() || bytes[0].is_ascii_digit();
    }
    let first_ok = bytes[0].is_ascii_lowercase() || bytes[0].is_ascii_digit();
    let last_ok = bytes[bytes.len() - 1].is_ascii_lowercase()
        || bytes[bytes.len() - 1].is_ascii_digit();
    let mid_ok = bytes[1..bytes.len() - 1].iter().all(|b| {
        b.is_ascii_lowercase() || b.is_ascii_digit() || *b == b'.' || *b == b'-'
    });
    first_ok && last_ok && mid_ok && !id.contains("..")
}

/// 校验插件派生窗口 ID：`^[a-z0-9][a-z0-9_-]{0,31}$` 且不含 `__`（保障窗口 label 分隔符无歧义）。
pub fn is_valid_window_id(id: &str) -> bool {
    let bytes = id.as_bytes();
    if bytes.is_empty() || bytes.len() > 32 || id.contains("__") {
        return false;
    }
    let first_ok = bytes[0].is_ascii_lowercase() || bytes[0].is_ascii_digit();
    let rest_ok = bytes[1..].iter().all(|b| {
        b.is_ascii_lowercase() || b.is_ascii_digit() || *b == b'-' || *b == b'_'
    });
    first_ok && rest_ok
}

/// 校验单个路径段（拒绝空串、`.`、`..`、路径分隔符与越界长度）。
pub fn sanitize_segment(raw: &str) -> Option<String> {
    if raw.is_empty() || raw.len() > 128 {
        return None;
    }
    if raw == "." || raw == ".." || raw.contains("..") {
        return None;
    }
    if !raw
        .bytes()
        .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'.' | b'_' | b'-'))
    {
        return None;
    }
    Some(raw.to_string())
}

/// 校验插件清单中的相对路径（拒绝绝对路径、盘符、隐藏段与 `..`）。
pub fn sanitize_relative_path(raw: &str) -> Option<String> {
    let normalized = raw.replace('\\', "/");
    let trimmed = normalized.trim().trim_start_matches("./");
    if trimmed.is_empty() || trimmed.starts_with('/') {
        return None;
    }
    if trimmed.as_bytes().len() >= 2
        && trimmed.as_bytes()[0].is_ascii_alphabetic()
        && trimmed.as_bytes()[1] == b':'
    {
        return None;
    }
    for seg in trimmed.split('/') {
        if seg.is_empty() || seg == "." || seg == ".." || seg.starts_with('.') {
            return None;
        }
    }
    Some(trimmed.to_string())
}

/// 返回当前 Unix 毫秒时间戳。
pub fn now_millis() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

/// 将宿主关键诊断信息写入 `<userData>/logs/host.log`（release 无控制台时仍可追溯）。
pub fn host_log(user_data_dir: &Path, level: &str, scope: &str, message: &str) {
    let line = format!(
        "[{}] [{}] [{}] {}\n",
        chrono::Utc::now().to_rfc3339(),
        level,
        scope,
        message
    );
    eprint!("{line}");
    let log_dir = user_data_dir.join("logs");
    if fs::create_dir_all(&log_dir).is_ok() {
        if let Ok(mut f) = OpenOptions::new()
            .create(true)
            .append(true)
            .open(log_dir.join("host.log"))
        {
            let _ = f.write_all(line.as_bytes());
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validates_plugin_and_window_ids() {
        assert!(is_valid_plugin_id("lingxi-terminal"));
        assert!(is_valid_plugin_id("com.example.demo-1"));
        assert!(!is_valid_plugin_id("../escape"));
        assert!(!is_valid_plugin_id("a..b"));
        assert!(!is_valid_plugin_id("BadCase"));

        assert!(is_valid_window_id("inspector"));
        assert!(is_valid_window_id("main_panel-1"));
        assert!(!is_valid_window_id("a__b"));
        assert!(!is_valid_window_id("../evil"));
        assert!(!is_valid_window_id(""));
    }

    #[test]
    fn sanitizes_segments_and_relative_paths() {
        assert_eq!(sanitize_segment("abc-123.def_0"), Some("abc-123.def_0".to_string()));
        assert_eq!(sanitize_segment(".."), None);
        assert_eq!(sanitize_segment("a/b"), None);
        assert_eq!(sanitize_segment("a\\b"), None);
        assert_eq!(sanitize_segment("foo..bar"), None);

        assert_eq!(sanitize_relative_path("./dist/index.js"), Some("dist/index.js".to_string()));
        assert_eq!(sanitize_relative_path("../dist/index.js"), None);
        assert_eq!(sanitize_relative_path("C:/Windows/win.ini"), None);
        assert_eq!(sanitize_relative_path(".hidden/a.js"), None);
    }
}
