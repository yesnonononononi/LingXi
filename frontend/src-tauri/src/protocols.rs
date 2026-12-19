//! 自定义协议：`lx-plugin://`、`lx-media://`（支持 Range 206 流式读取与 CORS）。
//!
//! 兼容两种 URI 形态：
//! - Windows WebView2：`http://<scheme>.localhost/<host>/<path>`（或 https）
//! - 标准自定义协议：`<scheme>://<host>/<path>`

use std::fs::{self, File};
use std::io::{Read, Seek, SeekFrom};
use std::path::{Path, PathBuf};
use std::sync::Arc;

use tauri::http::{header, Method, Request, Response, StatusCode};
use url::Url;

use crate::path_safety::{is_valid_plugin_id, normalize_lexical};
use crate::plugin_host_fs::PluginHostFs;
use crate::user_data;

/// 开放区间 `Range: bytes=start-` 的单次最大返回分片（2MB），避免大视频整文件进内存。
const OPEN_RANGE_CHUNK_BYTES: u64 = 2 * 1024 * 1024;

pub struct ProtocolContext {
    pub user_data_dir: PathBuf,
    pub builtin_plugins_root: Option<PathBuf>,
    pub host_fs: Arc<PluginHostFs>,
}

/// 解析内置插件源目录（开发态指向仓库 `plugins/`，打包态优先 `resources/plugins` 并兼容根目录 `plugins`）。
pub fn resolve_builtin_plugins_source_root(resources_dir: Option<&Path>) -> Option<PathBuf> {
    if let Ok(override_dir) = std::env::var("LINGXI_BUILTIN_PLUGINS_ROOT") {
        let trimmed = override_dir.trim();
        if !trimmed.is_empty() {
            return Some(PathBuf::from(trimmed));
        }
    }
    if !user_data::is_packaged() {
        if let Ok(cwd) = std::env::current_dir() {
            for ancestor in cwd.ancestors() {
                let candidate = ancestor.join("plugins");
                if candidate.is_dir() && ancestor.join("frontend").is_dir() {
                    return Some(candidate);
                }
            }
        }
        return None;
    }
    resources_dir.map(|r| {
        let nested = r.join("resources").join("plugins");
        if nested.exists() {
            nested
        } else {
            r.join("plugins")
        }
    })
}


pub fn handle_lx_plugin(ctx: &ProtocolContext, request: &Request<Vec<u8>>) -> Response<Vec<u8>> {
    if request.method() == Method::OPTIONS {
        return cors_preflight();
    }
    let Some((raw_id, segments)) = parse_scheme_uri(&request.uri().to_string(), "lx-plugin") else {
        return text_response(StatusCode::BAD_REQUEST, "插件资源路径非法");
    };
    let id = raw_id.to_ascii_lowercase();
    if !is_valid_plugin_id(&id) || segments.is_empty() {
        return text_response(StatusCode::BAD_REQUEST, "插件资源路径非法");
    }
    if segments.iter().any(|seg| seg.starts_with('.')) {
        return text_response(StatusCode::BAD_REQUEST, "插件资源路径非法");
    }

    let relative = segments.join("/");
    let mut roots = Vec::with_capacity(2);
    if let Some(builtin) = &ctx.builtin_plugins_root {
        roots.push(builtin.join(&id));
    }
    roots.push(ctx.user_data_dir.join("plugins").join(&id));

    let Some(file_path) = resolve_asset_in_bases(&roots, &relative, is_plugin_allowed_ext) else {
        return text_response(
            StatusCode::NOT_FOUND,
            &format!("插件资源不存在：{id}/{relative}"),
        );
    };

    match fs::read(&file_path) {
        Ok(bytes) => Response::builder()
            .status(StatusCode::OK)
            .header(header::CONTENT_TYPE, plugin_mime_for(&file_path))
            .header(header::CACHE_CONTROL, "no-cache")
            .header(header::ACCESS_CONTROL_ALLOW_ORIGIN, "*")
            .body(bytes)
            .unwrap_or_else(|_| text_response(StatusCode::INTERNAL_SERVER_ERROR, "响应构造失败")),
        Err(err) => text_response(
            StatusCode::INTERNAL_SERVER_ERROR,
            &format!("插件资源读取失败：{err}"),
        ),
    }
}

pub fn handle_lx_media(ctx: &ProtocolContext, request: &Request<Vec<u8>>) -> Response<Vec<u8>> {
    if request.method() == Method::OPTIONS {
        return cors_preflight();
    }
    let Some((host, segments)) = parse_scheme_uri(&request.uri().to_string(), "lx-media") else {
        return text_response(StatusCode::NOT_FOUND, "Not Found");
    };
    let Some((file_path, mime_type)) = ctx.host_fs.resolve_media_file(&host, &segments) else {
        return text_response(StatusCode::NOT_FOUND, "Not Found");
    };

    let Ok(meta) = fs::metadata(&file_path) else {
        return text_response(StatusCode::NOT_FOUND, "Not Found");
    };
    let total = meta.len();

    let range_header = request
        .headers()
        .get(header::RANGE)
        .and_then(|v| v.to_str().ok());

    if let Some(range_str) = range_header {
        if let Some(spec) = range_str.strip_prefix("bytes=") {
            if total == 0 {
                return range_not_satisfiable(0);
            }
            let mut parts = spec.split(',');
            let first = parts.next().unwrap_or("").trim();
            let mut bounds = first.splitn(2, '-');
            let start_s = bounds.next().unwrap_or("").trim();
            let end_s = bounds.next().unwrap_or("").trim();

            let start: u64 = if start_s.is_empty() {
                0
            } else {
                match start_s.parse::<u64>() {
                    Ok(v) => v,
                    Err(_) => return range_not_satisfiable(total),
                }
            };
            let end: u64 = if end_s.is_empty() {
                start
                    .saturating_add(OPEN_RANGE_CHUNK_BYTES - 1)
                    .min(total - 1)
            } else {
                match end_s.parse::<u64>() {
                    Ok(v) => v.min(total - 1),
                    Err(_) => return range_not_satisfiable(total),
                }
            };

            if start > end || start >= total {
                return range_not_satisfiable(total);
            }

            let chunk_len = (end - start + 1) as usize;
            let mut buf = vec![0u8; chunk_len];
            let Ok(mut file) = File::open(&file_path) else {
                return text_response(StatusCode::INTERNAL_SERVER_ERROR, "Read Error");
            };
            if file.seek(SeekFrom::Start(start)).is_err() || file.read_exact(&mut buf).is_err() {
                return text_response(StatusCode::INTERNAL_SERVER_ERROR, "Read Error");
            }

            return Response::builder()
                .status(StatusCode::PARTIAL_CONTENT)
                .header(header::CONTENT_TYPE, mime_type)
                .header(header::CONTENT_RANGE, format!("bytes {start}-{end}/{total}"))
                .header(header::ACCEPT_RANGES, "bytes")
                .header(header::CONTENT_LENGTH, chunk_len.to_string())
                .header(header::ACCESS_CONTROL_ALLOW_ORIGIN, "*")
                .body(buf)
                .unwrap_or_else(|_| text_response(StatusCode::INTERNAL_SERVER_ERROR, "响应构造失败"));
        }
    }

    match fs::read(&file_path) {
        Ok(bytes) => Response::builder()
            .status(StatusCode::OK)
            .header(header::CONTENT_TYPE, mime_type)
            .header(header::ACCEPT_RANGES, "bytes")
            .header(header::CONTENT_LENGTH, bytes.len().to_string())
            .header(header::ACCESS_CONTROL_ALLOW_ORIGIN, "*")
            .body(bytes)
            .unwrap_or_else(|_| text_response(StatusCode::INTERNAL_SERVER_ERROR, "响应构造失败")),
        Err(_) => text_response(StatusCode::INTERNAL_SERVER_ERROR, "Read Error"),
    }
}

/// `Url::parse` 会把字面量与百分号编码的点段（`/../`、`/%2e%2e/`）直接折掉，
/// 后面的分段校验永远看不见它们；这里先在原始串上把穿越意图拦在入口。
///
/// @returns 原始路径里带 `.` / `..` 段，或百分号编码不合法
fn raw_path_is_traversing(raw_uri: &str) -> bool {
    let Some(rest) = raw_uri.split("://").nth(1) else {
        return false;
    };
    let Some(path_start) = rest.find(['/', '\\']) else {
        return false;
    };
    let Some(decoded) = percent_decode_strict(&rest[path_start..]) else {
        return true;
    };
    decoded
        .split(['/', '\\'])
        .any(|segment| segment == "." || segment == "..")
}

fn parse_scheme_uri(raw_uri: &str, scheme: &str) -> Option<(String, Vec<String>)> {
    if raw_path_is_traversing(raw_uri) {
        return None;
    }
    let url = Url::parse(raw_uri).ok()?;
    let expected_localhost = format!("{scheme}.localhost");

    let is_http_localhost = (url.scheme() == "http" || url.scheme() == "https")
        && url
            .host_str()
            .map(|h| h.eq_ignore_ascii_case(&expected_localhost))
            .unwrap_or(false);

    // Tauri v2 (wry) 在 Windows WebView2 下会将 `http://<scheme>.localhost/a/b`
    // 归一化为 `<scheme>://localhost/a/b` 传给协议处理器，此时 `localhost` 是合成宿主名而非业务 host。
    let is_scheme_localhost = url.scheme().eq_ignore_ascii_case(scheme)
        && url
            .host_str()
            .map(|h| h.eq_ignore_ascii_case("localhost"))
            .unwrap_or(false);

    let (host, raw_segments): (String, Vec<String>) = if is_http_localhost || is_scheme_localhost {
        let mut all = decode_path_segments(url.path())?;
        if all.is_empty() {
            return None;
        }
        let first = all.remove(0);
        (first, all)
    } else if url.scheme().eq_ignore_ascii_case(scheme) {
        let host = percent_decode_strict(url.host_str()?)?;
        let rest = decode_path_segments(url.path())?;
        (host, rest)
    } else {
        return None;
    };

    if host.is_empty() || host == "." || host == ".." {
        return None;
    }
    if raw_segments.iter().any(|s| s == "." || s == "..") {
        return None;
    }
    Some((host, raw_segments))
}

fn decode_path_segments(raw_path: &str) -> Option<Vec<String>> {
    let decoded = percent_decode_strict(raw_path)?;
    let mut out = Vec::new();
    for seg in decoded.split(['/', '\\']) {
        if seg.is_empty() {
            continue;
        }
        if seg == "." || seg == ".." {
            return None;
        }
        out.push(seg.to_string());
    }
    Some(out)
}

fn percent_decode_strict(input: &str) -> Option<String> {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' {
            if i + 2 >= bytes.len() {
                return None;
            }
            let hi = hex_val(bytes[i + 1])?;
            let lo = hex_val(bytes[i + 2])?;
            out.push((hi << 4) | lo);
            i += 3;
        } else {
            out.push(bytes[i]);
            i += 1;
        }
    }
    String::from_utf8(out).ok()
}

fn hex_val(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

fn resolve_asset_in_bases(
    bases: &[PathBuf],
    relative: &str,
    ext_allowed: fn(&str) -> bool,
) -> Option<PathBuf> {
    for base in bases {
        let root = normalize_lexical(base);
        let candidate = normalize_lexical(&root.join(relative));
        if candidate == root || !candidate.starts_with(&root) {
            continue;
        }
        let ext = candidate
            .extension()
            .and_then(|e| e.to_str())
            .map(|e| format!(".{}", e.to_ascii_lowercase()))
            .unwrap_or_default();
        if !ext_allowed(&ext) {
            continue;
        }
        if candidate.is_file() {
            return Some(candidate);
        }
    }
    None
}



fn is_plugin_allowed_ext(ext: &str) -> bool {
    matches!(
        ext,
        ".js"
            | ".mjs"
            | ".css"
            | ".json"
            | ".png"
            | ".jpg"
            | ".jpeg"
            | ".webp"
            | ".gif"
            | ".svg"
            | ".woff"
            | ".woff2"
            | ".ttf"
            | ".wasm"
    )
}

fn plugin_mime_for(path: &Path) -> &'static str {
    match path
        .extension()
        .and_then(|e| e.to_str())
        .map(|s| s.to_ascii_lowercase())
        .as_deref()
    {
        Some("js") | Some("mjs") => "text/javascript; charset=utf-8",
        Some("css") => "text/css; charset=utf-8",
        Some("json") => "application/json; charset=utf-8",
        Some("png") => "image/png",
        Some("jpg") | Some("jpeg") => "image/jpeg",
        Some("webp") => "image/webp",
        Some("gif") => "image/gif",
        Some("svg") => "image/svg+xml",
        Some("woff") => "font/woff",
        Some("woff2") => "font/woff2",
        Some("ttf") => "font/ttf",
        Some("wasm") => "application/wasm",
        _ => "application/octet-stream",
    }
}

fn cors_preflight() -> Response<Vec<u8>> {
    Response::builder()
        .status(StatusCode::NO_CONTENT)
        .header(header::ACCESS_CONTROL_ALLOW_ORIGIN, "*")
        .header(header::ACCESS_CONTROL_ALLOW_METHODS, "GET, HEAD, OPTIONS")
        .header(header::ACCESS_CONTROL_ALLOW_HEADERS, "Range, Content-Type")
        .body(Vec::new())
        .unwrap_or_else(|_| text_response(StatusCode::NO_CONTENT, ""))
}

fn range_not_satisfiable(total: u64) -> Response<Vec<u8>> {
    Response::builder()
        .status(StatusCode::RANGE_NOT_SATISFIABLE)
        .header(header::CONTENT_RANGE, format!("bytes */{total}"))
        .header(header::ACCESS_CONTROL_ALLOW_ORIGIN, "*")
        .body(b"Range Not Satisfiable".to_vec())
        .unwrap_or_else(|_| text_response(StatusCode::RANGE_NOT_SATISFIABLE, "Range Not Satisfiable"))
}

fn text_response(status: StatusCode, body: &str) -> Response<Vec<u8>> {
    Response::builder()
        .status(status)
        .header(header::CONTENT_TYPE, "text/plain; charset=utf-8")
        .header(header::ACCESS_CONTROL_ALLOW_ORIGIN, "*")
        .body(body.as_bytes().to_vec())
        .unwrap()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn make_uri(scheme: &str, host: &str, path: &str) -> String {
        format!("{scheme}://{host}{path}")
    }

    #[test]
    fn parse_scheme_uri_handles_standard_and_webview2_forms() {
        assert_eq!(
            parse_scheme_uri(&make_uri("lx-plugin", "demo-plugin", "/assets/sprite.png"), "lx-plugin"),
            Some((
                "demo-plugin".to_string(),
                vec!["assets".to_string(), "sprite.png".to_string()]
            ))
        );
        assert_eq!(
            parse_scheme_uri(&make_uri("http", "lx-plugin.localhost", "/demo-plugin/index.js"), "lx-plugin"),
            Some(("demo-plugin".to_string(), vec!["index.js".to_string()]))
        );
        assert_eq!(
            parse_scheme_uri(&make_uri("lx-plugin", "localhost", "/demo-plugin/a%20b.js"), "lx-plugin"),
            Some(("demo-plugin".to_string(), vec!["a b.js".to_string()]))
        );
    }

    #[test]
    fn parse_scheme_uri_rejects_traversal_and_invalid_inputs() {
        assert!(parse_scheme_uri(&make_uri("lx-plugin", "demo-plugin", "/../secret.json"), "lx-plugin").is_none());
        assert!(parse_scheme_uri(&make_uri("http", "lx-plugin.localhost", "/demo-plugin/%2e%2e/a.js"), "lx-plugin").is_none());
        assert!(parse_scheme_uri(&make_uri("lx-plugin", "demo-plugin", "/%ZZ"), "lx-plugin").is_none());
        assert!(parse_scheme_uri(&make_uri("https", "untrusted.local", "/demo-plugin/a.js"), "lx-plugin").is_none());
    }

    #[test]
    fn is_valid_plugin_id_enforces_strict_identifier_rules() {
        assert!(is_valid_plugin_id("demo-plugin"));
        assert!(is_valid_plugin_id("com.lingxi.notes-1"));
        assert!(is_valid_plugin_id("a"));
        assert!(!is_valid_plugin_id(""));
        assert!(!is_valid_plugin_id("DemoPlugin"));
        assert!(!is_valid_plugin_id("bad_underscore"));
        assert!(!is_valid_plugin_id("-leading-dash"));
        assert!(!is_valid_plugin_id("a..b"));
        assert!(!is_valid_plugin_id(&"a".repeat(64)));
    }
}
