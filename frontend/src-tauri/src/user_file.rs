//! 用户可见产物的保存通道：弹系统保存对话框并落盘。
//!
//! <p>会话 Markdown 导出、配置包导出、图片另存共用这一条。桌面端不依赖 WebView 的默认下载：
//! Tauri 默认不注册下载处理器，WebView2 会把 `<a download>` 悄悄写进系统下载目录，
//! 界面既没有保存对话框也没有结果提示，用户点完像是没反应。</p>

use std::fs;
use std::path::Path;

use serde::{Deserialize, Serialize};
use tauri::AppHandle;
use tauri_plugin_dialog::DialogExt;

use crate::media::{IMG_ALLOWED_EXTS, IMG_MAX_BYTES};

/// 配置包包头：与后端 `ProfileCipher` 同口径，非该包头的字节不许写成 .lxprofile。
const PROFILE_MAGIC: &[u8] = b"LXPROFILE2";
const PROFILE_HEADER_MIN_LEN: usize = 10 + 4 + 16 + 12;
const PROFILE_MAX_BYTES: usize = 64 * 1024 * 1024;
/// GLB 二进制容器头（`glTF` 魔数）：导出端只出二进制 GLB。
const GLB_MAGIC: &[u8] = b"glTF";
const MODEL_MAX_BYTES: usize = 64 * 1024 * 1024;

/// 产物类别：决定保存对话框的扩展名过滤、默认扩展名与落盘前的内容校验。
#[derive(Debug, Clone, Copy, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ArtifactKind {
    /// 加密配置包
    Profile,
    /// 图片
    Image,
    /// 会话 Markdown
    Markdown,
    /// 3D 模型（二进制 GLB）
    Model,
}

/// 保存结局：`ok` 为假时，`canceled` 表示用户取消，否则看 `error`。
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UserFileSaveResult {
    ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    canceled: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    path: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
}

impl UserFileSaveResult {
    fn saved(path: String) -> Self {
        Self {
            ok: true,
            canceled: None,
            path: Some(path),
            error: None,
        }
    }

    fn canceled() -> Self {
        Self {
            ok: false,
            canceled: Some(true),
            path: None,
            error: None,
        }
    }

    fn failed(error: String) -> Self {
        Self {
            ok: false,
            canceled: None,
            path: None,
            error: Some(error),
        }
    }
}

/// 类别的保存规格。
struct ArtifactSpec {
    /// 保存对话框里的类型名
    filter_label: &'static str,
    extensions: &'static [&'static str],
    /// 建议文件名缺扩展名时补上的扩展名（含点）
    default_extension: &'static str,
    /// 兜底文件名（建议名为空或全是非法字符时用）
    fallback_name: &'static str,
}

fn spec(kind: ArtifactKind) -> ArtifactSpec {
    match kind {
        ArtifactKind::Profile => ArtifactSpec {
            filter_label: "LingXi 配置包",
            extensions: &["lxprofile"],
            default_extension: ".lxprofile",
            fallback_name: "lingxi-profile",
        },
        ArtifactKind::Image => ArtifactSpec {
            filter_label: "图片",
            extensions: IMG_ALLOWED_EXTS,
            default_extension: ".png",
            fallback_name: "image",
        },
        ArtifactKind::Markdown => ArtifactSpec {
            filter_label: "Markdown",
            extensions: &["md"],
            default_extension: ".md",
            fallback_name: "chat-export",
        },
        ArtifactKind::Model => ArtifactSpec {
            filter_label: "3D 模型",
            extensions: &["glb"],
            default_extension: ".glb",
            fallback_name: "model",
        },
    }
}

/// 落盘前的内容校验：挡下能明确断定的坏产物，返回给用户看的错误文案。
fn validate(kind: ArtifactKind, bytes: &[u8]) -> Option<String> {
    match kind {
        ArtifactKind::Profile => {
            if bytes.len() <= PROFILE_HEADER_MIN_LEN
                || bytes.len() > PROFILE_MAX_BYTES
                || !bytes.starts_with(PROFILE_MAGIC)
            {
                return Some("配置包内容无效，无法保存".to_string());
            }
            None
        }
        ArtifactKind::Image => {
            if bytes.is_empty() || bytes.len() > IMG_MAX_BYTES {
                return Some("图片为空或超过 40MB 上限".to_string());
            }
            if image::load_from_memory(bytes).is_err() {
                return Some("图片格式无效，无法保存".to_string());
            }
            None
        }
        // Markdown 由导出端自己拼装，没有需要在这里拦的内容形态。
        ArtifactKind::Markdown => None,
        ArtifactKind::Model => {
            if bytes.is_empty() || bytes.len() > MODEL_MAX_BYTES {
                return Some("模型内容为空或超过 64MB 上限".to_string());
            }
            if !bytes.starts_with(GLB_MAGIC) {
                return Some("模型不是二进制 GLB，无法保存".to_string());
            }
            None
        }
    }
}

/// 建议文件名净化：剥掉路径分隔与 Windows 非法字符，缺扩展名时补齐。
fn sanitize_name(raw: Option<&str>, spec: &ArtifactSpec) -> String {
    let base = raw
        .unwrap_or("")
        .split(['/', '\\'])
        .last()
        .unwrap_or("")
        .chars()
        .map(|c| {
            if matches!(c, '<' | '>' | ':' | '"' | '/' | '\\' | '|' | '?' | '*') || (c as u32) < 32
            {
                '_'
            } else {
                c
            }
        })
        .collect::<String>();
    let cleaned = base.trim().to_string();
    if cleaned.is_empty() {
        return format!("{}{}", spec.fallback_name, spec.default_extension);
    }
    let ext = Path::new(&cleaned)
        .extension()
        .and_then(|s| s.to_str())
        .map(|s| s.to_ascii_lowercase())
        .unwrap_or_default();
    if spec.extensions.contains(&ext.as_str()) {
        cleaned
    } else {
        format!("{cleaned}{}", spec.default_extension)
    }
}

/// 弹系统保存对话框并把字节写到用户选定的路径。
pub async fn save_artifact(
    app: AppHandle,
    bytes: Vec<u8>,
    suggested_name: Option<String>,
    kind: ArtifactKind,
) -> UserFileSaveResult {
    if let Some(error) = validate(kind, &bytes) {
        return UserFileSaveResult::failed(error);
    }

    let spec = spec(kind);
    let safe_name = sanitize_name(suggested_name.as_deref(), &spec);
    let picked = tauri::async_runtime::spawn_blocking(move || {
        app.dialog()
            .file()
            .set_file_name(&safe_name)
            .add_filter(spec.filter_label, spec.extensions)
            .blocking_save_file()
    })
    .await;

    let target = match picked {
        Ok(target) => target,
        Err(e) => return UserFileSaveResult::failed(format!("保存对话框不可用: {e}")),
    };
    let Some(target) = target else {
        return UserFileSaveResult::canceled();
    };
    let Ok(path) = target.into_path() else {
        return UserFileSaveResult::failed("保存路径无效".to_string());
    };

    match fs::write(&path, &bytes) {
        Ok(()) => UserFileSaveResult::saved(path.to_string_lossy().to_string()),
        Err(e) => UserFileSaveResult::failed(format!("保存文件失败: {e}")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sanitize_name_guards_path_illegal_chars_and_extension() {
        let profile = spec(ArtifactKind::Profile);
        assert_eq!(sanitize_name(None, &profile), "lingxi-profile.lxprofile");
        assert_eq!(sanitize_name(Some("   "), &profile), "lingxi-profile.lxprofile");
        assert_eq!(
            sanitize_name(Some("dir/sub\\my:profile*.lxprofile"), &profile),
            "my_profile_.lxprofile"
        );
        assert_eq!(
            sanitize_name(Some("backup-2026"), &profile),
            "backup-2026.lxprofile"
        );
        assert_eq!(
            sanitize_name(Some("backup.LXPROFILE"), &profile),
            "backup.LXPROFILE"
        );

        let markdown = spec(ArtifactKind::Markdown);
        assert_eq!(sanitize_name(None, &markdown), "chat-export.md");
        assert_eq!(sanitize_name(Some("复盘/子目录"), &markdown), "子目录.md");
        assert_eq!(
            sanitize_name(Some("复盘.MD"), &markdown),
            "复盘.MD",
            "已带合法扩展名就不再改写大小写"
        );

        let image = spec(ArtifactKind::Image);
        assert_eq!(sanitize_name(None, &image), "image.png");
        assert_eq!(sanitize_name(Some("截图"), &image), "截图.png");
        assert_eq!(sanitize_name(Some("截图.webp"), &image), "截图.webp");

        let model = spec(ArtifactKind::Model);
        assert_eq!(sanitize_name(None, &model), "model.glb");
        assert_eq!(sanitize_name(Some("场景/机械臂"), &model), "机械臂.glb");
        assert_eq!(sanitize_name(Some("scene.GLB"), &model), "scene.GLB");
    }

    #[test]
    fn validate_rejects_broken_artifacts_only() {
        let bogus = "{\"code\":0,\"errMsg\":\"口令至少 12 位\"}";
        assert!(validate(ArtifactKind::Profile, bogus.as_bytes()).is_some());
        assert!(
            validate(ArtifactKind::Profile, PROFILE_MAGIC).is_some(),
            "只有包头魔数、没有包体也算坏包"
        );
        let mut package = PROFILE_MAGIC.to_vec();
        package.extend(std::iter::repeat(0u8).take(PROFILE_HEADER_MIN_LEN));
        assert_eq!(validate(ArtifactKind::Profile, &package), None);

        assert!(validate(ArtifactKind::Image, b"").is_some());
        assert!(validate(ArtifactKind::Image, b"not an image").is_some());
        assert_eq!(validate(ArtifactKind::Markdown, b"# t\n"), None);

        assert!(validate(ArtifactKind::Model, b"").is_some());
        assert!(
            validate(ArtifactKind::Model, b"{\"scene\":0}").is_some(),
            "非二进制 GLB 不写成 .glb"
        );
        assert_eq!(validate(ArtifactKind::Model, b"glTF.........."), None);
    }
}
