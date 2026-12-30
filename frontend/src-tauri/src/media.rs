//! 主页背景图片（`background-images.cjs`）、图片右键动作（`image-actions.cjs`）与编辑命令。

use std::fs;
use std::io::Cursor;
use std::path::{Path, PathBuf};

use base64::engine::general_purpose::STANDARD as BASE64_STD;
use base64::Engine;
use image::imageops::FilterType;
use image::ImageFormat;
use serde::Serialize;
use tauri::{AppHandle, Manager, Webview};
use tauri_plugin_clipboard_manager::ClipboardExt;
use tauri_plugin_dialog::DialogExt;
use uuid::Uuid;

const BG_MAX_BYTES: usize = 5 * 1024 * 1024;
const BG_MAX_EDGE: u32 = 2560;
const BG_ALLOWED_EXTS: &[&str] = &["png", "jpg", "jpeg", "webp"];

/// 图片产物的体积上限与可存扩展名：剪贴板复制与保存对话框共用同一条口径。
pub(crate) const IMG_MAX_BYTES: usize = 40 * 1024 * 1024;
pub(crate) const IMG_ALLOWED_EXTS: &[&str] = &["png", "jpg", "jpeg", "webp", "gif", "bmp"];

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct BackgroundPickResult {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub canceled: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub file_name: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub data_url: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub width: Option<u32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub height: Option<u32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct BackgroundLoadResult {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub file_name: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub data_url: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct BackgroundClearResult {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub removed: Option<usize>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ImageActionResult {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub canceled: Option<bool>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
}

fn backgrounds_dir(user_data_dir: &Path) -> PathBuf {
    user_data_dir.join("backgrounds")
}

fn sanitize_bg_file_name(input: &str) -> Option<String> {
    if input.is_empty() || input.len() > 128 || input.starts_with('.') {
        return None;
    }
    if input.contains('/') || input.contains('\\') || input.contains(':') {
        return None;
    }
    if !input
        .chars()
        .all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-'))
    {
        return None;
    }
    let ext = Path::new(input)
        .extension()
        .and_then(|s| s.to_str())
        .map(|s| s.to_ascii_lowercase())?;
    if !BG_ALLOWED_EXTS.contains(&ext.as_str()) {
        return None;
    }
    Some(input.to_string())
}

fn mime_for_bg_ext(ext: &str) -> &'static str {
    match ext {
        "png" => "image/png",
        "jpg" | "jpeg" => "image/jpeg",
        "webp" => "image/webp",
        _ => "application/octet-stream",
    }
}

fn to_data_url(bytes: &[u8], ext: &str) -> String {
    format!("data:{};base64,{}", mime_for_bg_ext(ext), BASE64_STD.encode(bytes))
}

fn list_stored_backgrounds(dir: &Path) -> Vec<String> {
    let Ok(rd) = fs::read_dir(dir) else {
        return Vec::new();
    };
    let mut names = Vec::new();
    for entry in rd.flatten() {
        let Ok(ft) = entry.file_type() else { continue };
        if !ft.is_file() {
            continue;
        }
        if let Some(name) = entry.file_name().to_str() {
            if sanitize_bg_file_name(name).is_some() {
                names.push(name.to_string());
            }
        }
    }
    names
}

/// 选图、校验解码、超长边等比缩放并落盘（先写新文件再清旧文件）。
pub async fn pick_background(app: AppHandle, user_data_dir: PathBuf) -> BackgroundPickResult {
    let picked = tauri::async_runtime::spawn_blocking(move || {
        app.dialog()
            .file()
            .add_filter("图片", BG_ALLOWED_EXTS)
            .blocking_pick_file()
    })
    .await
    .ok()
    .flatten();

    let Some(file_path) = picked else {
        return BackgroundPickResult {
            ok: false,
            canceled: Some(true),
            file_name: None,
            data_url: None,
            width: None,
            height: None,
            error: None,
        };
    };

    let path = match file_path.into_path() {
        Ok(p) => p,
        Err(e) => {
            return BackgroundPickResult {
                ok: false,
                canceled: None,
                file_name: None,
                data_url: None,
                width: None,
                height: None,
                error: Some(format!("无法解析所选文件路径: {e}")),
            }
        }
    };

    let ext = path
        .extension()
        .and_then(|s| s.to_str())
        .map(|s| s.to_ascii_lowercase())
        .unwrap_or_default();
    if !BG_ALLOWED_EXTS.contains(&ext.as_str()) {
        return BackgroundPickResult {
            ok: false,
            canceled: None,
            file_name: None,
            data_url: None,
            width: None,
            height: None,
            error: Some("仅支持 PNG / JPG / WEBP 图片".to_string()),
        };
    }

    let raw_bytes = match fs::read(&path) {
        Ok(b) => b,
        Err(e) => {
            return BackgroundPickResult {
                ok: false,
                canceled: None,
                file_name: None,
                data_url: None,
                width: None,
                height: None,
                error: Some(format!("读取图片失败: {e}")),
            }
        }
    };

    if raw_bytes.is_empty() || raw_bytes.len() > BG_MAX_BYTES {
        return BackgroundPickResult {
            ok: false,
            canceled: None,
            file_name: None,
            data_url: None,
            width: None,
            height: None,
            error: Some("图片为空或超过 5MB 上限".to_string()),
        };
    }

    let decoded = match image::load_from_memory(&raw_bytes) {
        Ok(img) => img,
        Err(_) => {
            return BackgroundPickResult {
                ok: false,
                canceled: None,
                file_name: None,
                data_url: None,
                width: None,
                height: None,
                error: Some("图片无法解码，请确认文件格式有效".to_string()),
            }
        }
    };

    let (orig_w, orig_h) = (decoded.width(), decoded.height());
    let (final_bytes, final_ext, final_w, final_h) = if orig_w > BG_MAX_EDGE || orig_h > BG_MAX_EDGE
    {
        let resized = decoded.resize(BG_MAX_EDGE, BG_MAX_EDGE, FilterType::Lanczos3);
        let (w, h) = (resized.width(), resized.height());
        let mut buf = Cursor::new(Vec::new());
        let fmt = if ext == "jpg" || ext == "jpeg" {
            ImageFormat::Jpeg
        } else {
            ImageFormat::Png
        };
        let out_ext = if fmt == ImageFormat::Jpeg { "jpg" } else { "png" };
        if let Err(e) = resized.write_to(&mut buf, fmt) {
            return BackgroundPickResult {
                ok: false,
                canceled: None,
                file_name: None,
                data_url: None,
                width: None,
                height: None,
                error: Some(format!("缩放图片失败: {e}")),
            };
        }
        (buf.into_inner(), out_ext.to_string(), w, h)
    } else {
        (raw_bytes, ext, orig_w, orig_h)
    };

    let dir = backgrounds_dir(&user_data_dir);
    if let Err(e) = fs::create_dir_all(&dir) {
        return BackgroundPickResult {
            ok: false,
            canceled: None,
            file_name: None,
            data_url: None,
            width: None,
            height: None,
            error: Some(format!("创建背景目录失败: {e}")),
        };
    }

    let previous = list_stored_backgrounds(&dir);
    let file_name = format!("bg-{}.{}", Uuid::new_v4().simple(), final_ext);
    let target = dir.join(&file_name);
    if let Err(e) = fs::write(&target, &final_bytes) {
        return BackgroundPickResult {
            ok: false,
            canceled: None,
            file_name: None,
            data_url: None,
            width: None,
            height: None,
            error: Some(format!("保存背景图片失败: {e}")),
        };
    }

    for old in previous {
        if old != file_name {
            let _ = fs::remove_file(dir.join(old));
        }
    }

    let data_url = to_data_url(&final_bytes, &final_ext);
    BackgroundPickResult {
        ok: true,
        canceled: None,
        file_name: Some(file_name),
        data_url: Some(data_url),
        width: Some(final_w),
        height: Some(final_h),
        error: None,
    }
}

pub fn load_background(user_data_dir: &Path, raw_name: &str) -> BackgroundLoadResult {
    let Some(file_name) = sanitize_bg_file_name(raw_name) else {
        return BackgroundLoadResult {
            ok: false,
            file_name: None,
            data_url: None,
            error: Some("非法的背景图片文件名".to_string()),
        };
    };
    let dir = backgrounds_dir(user_data_dir);
    let target = dir.join(&file_name);
    let bytes = match fs::read(&target) {
        Ok(b) if !b.is_empty() && b.len() <= BG_MAX_BYTES => b,
        _ => {
            return BackgroundLoadResult {
                ok: false,
                file_name: None,
                data_url: None,
                error: Some("背景图片不存在或已失效".to_string()),
            }
        }
    };
    let ext = Path::new(&file_name)
        .extension()
        .and_then(|s| s.to_str())
        .map(|s| s.to_ascii_lowercase())
        .unwrap_or_default();
    BackgroundLoadResult {
        ok: true,
        file_name: Some(file_name),
        data_url: Some(to_data_url(&bytes, &ext)),
        error: None,
    }
}

pub fn clear_background(user_data_dir: &Path) -> BackgroundClearResult {
    let dir = backgrounds_dir(user_data_dir);
    let mut removed = 0usize;
    for name in list_stored_backgrounds(&dir) {
        if fs::remove_file(dir.join(name)).is_ok() {
            removed += 1;
        }
    }
    BackgroundClearResult {
        ok: true,
        removed: Some(removed),
        error: None,
    }
}

/// 将图片字节解码后写入系统剪贴板。
pub fn copy_image(app: &AppHandle, bytes: Vec<u8>) -> ImageActionResult {
    if bytes.is_empty() {
        return ImageActionResult {
            ok: false,
            canceled: None,
            error: Some("图片内容为空".to_string()),
        };
    }
    if bytes.len() > IMG_MAX_BYTES {
        return ImageActionResult {
            ok: false,
            canceled: None,
            error: Some("图片超过 40MB，无法复制".to_string()),
        };
    }
    let decoded = match image::load_from_memory(&bytes) {
        Ok(img) => img.to_rgba8(),
        Err(_) => {
            return ImageActionResult {
                ok: false,
                canceled: None,
                error: Some("图片解码失败，无法写入剪贴板".to_string()),
            }
        }
    };
    let (w, h) = (decoded.width(), decoded.height());
    let tauri_img = tauri::image::Image::new_owned(decoded.into_raw(), w, h);
    match app.clipboard().write_image(&tauri_img) {
        Ok(()) => ImageActionResult {
            ok: true,
            canceled: None,
            error: None,
        },
        Err(e) => ImageActionResult {
            ok: false,
            canceled: None,
            error: Some(format!("写入剪贴板失败: {e}")),
        },
    }
}

/// 右键菜单文本编辑命令（白名单：cut / copy / paste / selectAll）。
pub fn exec_edit_command(webview: &Webview, command: &str) -> bool {
    let script = match command {
        "cut" => "document.execCommand('cut')",
        "copy" => "document.execCommand('copy')",
        "selectAll" => "document.execCommand('selectAll')",
        "paste" => {
            // 先向焦点元素派发带 clipboardData 的 paste 事件，让 xterm.js 等监听 paste 的组件接管
            // （xterm 仅调用 stopPropagation 而不调用 preventDefault，因此同时检测阻止默认与截断冒泡）；
            // 未被接管时再回落到直接写值并派发 input 事件，保持普通输入框行为不变。
            if let Ok(text) = webview.app_handle().clipboard().read_text() {
                let encoded = serde_json::to_string(&text).unwrap_or_else(|_| "\"\"".to_string());
                let js = format!(
                    "(() => {{ \
                      const t = {encoded}; \
                      const el = document.activeElement; \
                      if (!el) return; \
                      if (typeof ClipboardEvent === 'function' && typeof DataTransfer === 'function') {{ \
                        const dt = new DataTransfer(); \
                        dt.setData('text/plain', t); \
                        const ev = new ClipboardEvent('paste', {{ bubbles: true, cancelable: true, clipboardData: dt }}); \
                        let propagated = false; \
                        const onBubble = () => {{ propagated = true; }}; \
                        window.addEventListener('paste', onBubble, {{ once: true }}); \
                        const notCancelled = el.dispatchEvent(ev); \
                        window.removeEventListener('paste', onBubble); \
                        if (!notCancelled || !propagated) return; \
                      }} \
                      if (el.tagName === 'TEXTAREA' || el.tagName === 'INPUT') {{ \
                        const s = el.selectionStart ?? el.value.length; \
                        const e = el.selectionEnd ?? el.value.length; \
                        el.setRangeText(t, s, e, 'end'); \
                        el.dispatchEvent(new Event('input', {{ bubbles: true }})); \
                      }} else if (el.isContentEditable) {{ \
                        document.execCommand('insertText', false, t); \
                      }} \
                    }})();"
                );
                return webview.eval(&js).is_ok();
            }
            return false;
        }
        _ => return false,
    };
    webview.eval(script).is_ok()
}
