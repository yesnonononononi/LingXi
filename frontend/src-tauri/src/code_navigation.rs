//! L1 零索引按需代码定义查找（供预览面板 `Ctrl+B` / `Ctrl+Click` 跳转使用）。
//!
//! 策略：
//! 1. 直接导入路径（光标落在 import/include 路径字符串上）：按相对路径、工作区别名、包路径解析直达目标文件；
//! 2. 导入提示（当前文件导入该符号的模块/包路径）：优先只在对应文件内定位定义行；
//! 3. 工作区按需定义检索（兜底）：复用 `ignore::WalkBuilder`（遵循 `.gitignore` 与 `IGNORED_DIRS`），
//!    在有限时间预算内并发扫描源码中的定义行并按语言家族、目录距离、声明权重排序返回。

use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::{Component, Path, PathBuf};
use std::time::{Duration, Instant};

use ignore::WalkBuilder;
use serde::{Deserialize, Serialize};

use crate::file_preview::IGNORED_DIRS;

const MAX_SCAN_FILE_BYTES: u64 = 512 * 1024;
const MAX_DEFINITION_HITS: usize = 20;
const DEFINITION_SCAN_BUDGET: Duration = Duration::from_millis(350);

const JS_TS_EXTS: &[&str] = &["ts", "tsx", "mts", "cts", "js", "jsx", "mjs", "cjs", "vue", "svelte"];
const JAVA_KT_EXTS: &[&str] = &["java", "kt", "kts"];
const PY_EXTS: &[&str] = &["py", "pyi"];
const RUST_EXTS: &[&str] = &["rs"];
const GO_EXTS: &[&str] = &["go"];
const CPP_EXTS: &[&str] = &["c", "h", "cc", "cpp", "cxx", "hpp", "hh"];
const STYLE_EXTS: &[&str] = &["css", "scss", "sass", "less"];
const ALL_CODE_EXTS: &[&str] = &[
    "ts", "tsx", "mts", "cts", "js", "jsx", "mjs", "cjs", "vue", "svelte", "astro",
    "java", "kt", "kts", "py", "pyi", "rs", "go", "c", "h", "cc", "cpp", "cxx", "hpp", "hh",
    "cs", "rb", "php", "swift", "dart", "css", "scss", "less", "html", "htm", "json", "sql",
];

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CodeDefinitionRequest {
    pub session_id: Option<serde_json::Value>,
    pub workspace_id: Option<serde_json::Value>,
    pub base_url: Option<String>,
    pub workspace_dir: Option<String>,
    pub current_file_path: String,
    #[serde(default)]
    pub symbol: String,
    #[serde(default)]
    pub import_hints: Vec<String>,
    pub direct_import_path: Option<String>,
}

#[derive(Debug, Clone, Serialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct CodeDefinitionHit {
    pub path: String,
    pub relative_path: String,
    pub line: usize,
    pub preview: String,
    pub score: i32,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CodeDefinitionResult {
    pub items: Vec<CodeDefinitionHit>,
    pub truncated: bool,
    pub partial: bool,
}

/// 在工作区根目录下按 L1 三层策略解析符号或导入路径的定义位置。
pub fn resolve_definitions_in_workspace(
    workspace_root: &Path,
    current_file: &Path,
    symbol: &str,
    import_hints: &[String],
    direct_import_path: Option<&str>,
) -> CodeDefinitionResult {
    let symbol = symbol.trim();
    let current_ext = file_ext_lower(current_file);
    let current_dir = current_file.parent().unwrap_or(workspace_root);

    // 1. 光标直接落在导入路径字符串上：解析目标文件即可
    if let Some(raw_import) = direct_import_path.map(str::trim).filter(|s| !s.is_empty()) {
        let mut items = Vec::new();
        for target in resolve_import_targets(workspace_root, current_dir, raw_import, &current_ext) {
            let line = if !symbol.is_empty() {
                find_best_definition_in_file(&target, symbol)
                    .map(|(ln, _, _)| ln)
                    .unwrap_or(1)
            } else {
                1
            };
            let preview = read_line_preview(&target, line).unwrap_or_default();
            items.push(make_hit(workspace_root, &target, line, preview, 200));
        }
        dedup_and_sort(&mut items);
        return CodeDefinitionResult {
            items,
            truncated: false,
            partial: false,
        };
    }

    if symbol.is_empty() {
        return CodeDefinitionResult {
            items: Vec::new(),
            truncated: false,
            partial: false,
        };
    }

    // 2. 优先按当前文件的 import / package / mod 提示定向查目标文件
    let mut hint_hits = Vec::new();
    let mut visited_files: HashSet<PathBuf> = HashSet::new();
    for hint in import_hints {
        let trimmed = hint.trim();
        if trimmed.is_empty() {
            continue;
        }
        for target in resolve_import_targets(workspace_root, current_dir, trimmed, &current_ext) {
            let canonical = fs::canonicalize(&target).unwrap_or_else(|_| target.clone());
            if !visited_files.insert(canonical) {
                continue;
            }
            if let Some((line, preview, decl_weight)) = find_best_definition_in_file(&target, symbol)
            {
                hint_hits.push(make_hit(
                    workspace_root,
                    &target,
                    line,
                    preview,
                    140 + decl_weight * 10,
                ));
            } else if file_stem_matches(&target, symbol) {
                // 例如 Vue 单文件组件 / 默认导出模块，文件名即组件名
                let line = find_default_export_line(&target).unwrap_or(1);
                let preview = read_line_preview(&target, line).unwrap_or_default();
                hint_hits.push(make_hit(workspace_root, &target, line, preview, 130));
            }
        }
    }

    if !hint_hits.is_empty() {
        dedup_and_sort(&mut hint_hits);
        hint_hits.truncate(MAX_DEFINITION_HITS);
        return CodeDefinitionResult {
            items: hint_hits,
            truncated: false,
            partial: false,
        };
    }

    // 3. 兜底：按 .gitignore 限时并发遍历工作区搜索定义行
    let started = Instant::now();
    let current_family = language_family(&current_ext);
    let current_canon = fs::canonicalize(current_file).ok();
    let mut hits: Vec<CodeDefinitionHit> = Vec::new();
    let mut partial = false;
    let mut truncated = false;

    let walker = WalkBuilder::new(workspace_root)
        .hidden(false)
        .git_ignore(true)
        .filter_entry(|e| {
            let name = e.file_name().to_string_lossy();
            !IGNORED_DIRS.contains(&name.as_ref())
        })
        .build();

    for entry in walker.flatten() {
        if started.elapsed() >= DEFINITION_SCAN_BUDGET {
            partial = true;
            break;
        }
        let path = entry.path();
        if !entry.file_type().map(|t| t.is_file()).unwrap_or(false) {
            continue;
        }
        let ext = file_ext_lower(path);
        if !ALL_CODE_EXTS.contains(&ext.as_str()) {
            continue;
        }
        if let Some(ref cur) = current_canon {
            if fs::canonicalize(path).ok().as_ref() == Some(cur) {
                continue;
            }
        }

        let family_bonus = if current_family != "other" && language_family(&ext) == current_family {
            40
        } else {
            0
        };
        let dist_bonus = directory_proximity_bonus(current_dir, path.parent().unwrap_or(workspace_root));

        // 对 Vue/Svelte/Java/Kotlin 文件：文件名与符号一致直接记为高分候选（如 `import X` 或模板标签 `<FileExtensionIcon />`）
        let stem_hit = file_stem_matches(path, symbol);
        let Ok(meta) = entry.metadata() else {
            continue;
        };
        if meta.len() > MAX_SCAN_FILE_BYTES {
            continue;
        }
        let Ok(content) = fs::read_to_string(path) else {
            continue;
        };

        let mut matched_in_file = false;
        if content.contains(symbol) {
            for (idx, line_str) in content.lines().enumerate() {
                let weight = definition_line_score(line_str, symbol);
                if weight > 0 {
                    matched_in_file = true;
                    let score = 50 + family_bonus + dist_bonus + weight * 10;
                    hits.push(make_hit(
                        workspace_root,
                        path,
                        idx + 1,
                        trim_preview(line_str),
                        score,
                    ));
                    // 每个文件保留最靠前的高权重定义即可，避免同名重载体刷屏
                    break;
                }
            }
        }

        if !matched_in_file && stem_hit && matches!(ext.as_str(), "vue" | "svelte" | "astro") {
            let preview = content
                .lines()
                .next()
                .map(trim_preview)
                .unwrap_or_default();
            hits.push(make_hit(
                workspace_root,
                path,
                1,
                preview,
                65 + family_bonus + dist_bonus,
            ));
        }

        if hits.len() >= MAX_DEFINITION_HITS * 3 {
            truncated = true;
            break;
        }
    }

    dedup_and_sort(&mut hits);
    if hits.len() > MAX_DEFINITION_HITS {
        hits.truncate(MAX_DEFINITION_HITS);
        truncated = true;
    }

    CodeDefinitionResult {
        items: hits,
        truncated,
        partial,
    }
}

/// 当未提供会话工作区根目录时，从当前文件向上探测最近的项目根目录（`.git` / `package.json` / `pom.xml` / `Cargo.toml`）。
pub fn infer_project_root(current_file: &Path) -> PathBuf {
    let start_dir = current_file.parent().unwrap_or(current_file);
    let markers = [".git", "pom.xml", "Cargo.toml", "package.json", "go.mod", "pyproject.toml"];
    let mut dir = Some(start_dir);
    while let Some(cur) = dir {
        if markers.iter().any(|m| cur.join(m).exists()) {
            return cur.to_path_buf();
        }
        dir = cur.parent();
    }
    start_dir.to_path_buf()
}

fn normalize_lexical_path(path: &Path) -> PathBuf {
    let mut out = PathBuf::new();
    for comp in path.components() {
        match comp {
            Component::CurDir => {}
            Component::ParentDir => {
                if !out.pop() {
                    out.push(comp.as_os_str());
                }
            }
            other => out.push(other.as_os_str()),
        }
    }
    out
}

fn make_hit(
    workspace_root: &Path,
    path: &Path,
    line: usize,
    preview: String,
    score: i32,
) -> CodeDefinitionHit {
    let normalized_root = normalize_lexical_path(workspace_root);
    let normalized_path = normalize_lexical_path(path);
    let relative_path = normalized_path
        .strip_prefix(&normalized_root)
        .ok()
        .map(|p| p.to_string_lossy().replace('\\', "/"))
        .unwrap_or_else(|| {
            normalized_path
                .file_name()
                .map(|s| s.to_string_lossy().into_owned())
                .unwrap_or_else(|| normalized_path.to_string_lossy().replace('\\', "/"))
        });
    CodeDefinitionHit {
        path: normalized_path.to_string_lossy().replace('\\', "/"),
        relative_path,
        line,
        preview,
        score,
    }
}

fn dedup_and_sort(hits: &mut Vec<CodeDefinitionHit>) {
    hits.sort_by(|a, b| {
        b.score
            .cmp(&a.score)
            .then_with(|| a.relative_path.cmp(&b.relative_path))
            .then_with(|| a.line.cmp(&b.line))
    });
    let mut seen: HashMap<(String, usize), bool> = HashMap::new();
    hits.retain(|item| {
        let key = (item.path.to_ascii_lowercase(), item.line);
        seen.insert(key, true).is_none()
    });
}

fn file_ext_lower(path: &Path) -> String {
    path.extension()
        .and_then(|s| s.to_str())
        .map(|s| s.to_ascii_lowercase())
        .unwrap_or_default()
}

fn file_stem_matches(path: &Path, symbol: &str) -> bool {
    path.file_stem()
        .and_then(|s| s.to_str())
        .map(|stem| stem == symbol)
        .unwrap_or(false)
}

fn language_family(ext: &str) -> &'static str {
    if JS_TS_EXTS.contains(&ext) {
        "js"
    } else if JAVA_KT_EXTS.contains(&ext) {
        "java"
    } else if PY_EXTS.contains(&ext) {
        "py"
    } else if RUST_EXTS.contains(&ext) {
        "rust"
    } else if GO_EXTS.contains(&ext) {
        "go"
    } else if CPP_EXTS.contains(&ext) {
        "cpp"
    } else if STYLE_EXTS.contains(&ext) {
        "style"
    } else {
        "other"
    }
}

fn directory_proximity_bonus(a: &Path, b: &Path) -> i32 {
    if a == b {
        return 24;
    }
    let a_comps: Vec<Component<'_>> = a.components().collect();
    let b_comps: Vec<Component<'_>> = b.components().collect();
    let common = a_comps
        .iter()
        .zip(b_comps.iter())
        .take_while(|(x, y)| x == y)
        .count();
    let distance = (a_comps.len() - common) + (b_comps.len() - common);
    (20_i32 - (distance as i32) * 3).max(0)
}

fn resolve_import_targets(
    workspace_root: &Path,
    current_dir: &Path,
    raw_hint: &str,
    current_ext: &str,
) -> Vec<PathBuf> {
    let mut out = Vec::new();
    let clean = raw_hint.trim().trim_matches(['"', '\'', '`']);
    if clean.is_empty() {
        return out;
    }

    // 1. 相对路径（./ 或 ../）
    if clean.starts_with("./") || clean.starts_with("../") {
        let base = current_dir.join(clean);
        push_resolved_candidates(&base, current_ext, &mut out);
        return out;
    }

    // 2. 前端路径别名（@/ 或 ~/）
    if let Some(rest) = clean.strip_prefix("@/").or_else(|| clean.strip_prefix("~/")) {
        for base in [
            workspace_root.join("src").join(rest),
            workspace_root.join("frontend").join("src").join(rest),
        ] {
            push_resolved_candidates(&base, current_ext, &mut out);
        }
        return out;
    }

    // 3. Rust crate:: / super:: / self::
    if clean.starts_with("crate::") || clean.starts_with("super::") || clean.starts_with("self::") {
        resolve_rust_import(workspace_root, current_dir, clean, &mut out);
        return out;
    }

    // 4. Java / Kotlin 包路径（如 com.summit.lx.Foo 或 com/summit/lx/Foo）
    let slash_path = if clean.contains('/') {
        clean.to_string()
    } else if clean.contains('.') && !clean.starts_with('.') {
        clean.replace('.', "/")
    } else {
        clean.to_string()
    };

    // 先试当前文件所在模块或常见源码根
    let mut candidate_roots: Vec<PathBuf> = vec![
        current_dir.to_path_buf(),
        workspace_root.to_path_buf(),
        workspace_root.join("src"),
        workspace_root.join("src/main/java"),
        workspace_root.join("src/main/kotlin"),
        workspace_root.join("src/test/java"),
        workspace_root.join("frontend/src"),
    ];
    if let Some(src_root) = find_ancestor_named(current_dir, "java") {
        candidate_roots.insert(0, src_root);
    }
    if let Some(src_root) = find_ancestor_named(current_dir, "src") {
        candidate_roots.insert(0, src_root);
    }

    for root in candidate_roots {
        let base = root.join(&slash_path);
        push_resolved_candidates(&base, current_ext, &mut out);
        if !out.is_empty() {
            break;
        }
    }

    // 若为 Java/Kotlin 多模块包路径仍未命中，尝试在工作区里匹配路径后缀（如 `com/summit/lx/Foo.java`）
    if out.is_empty() && slash_path.contains('/') {
        let suffix_java = format!("{slash_path}.java");
        let suffix_kt = format!("{slash_path}.kt");
        let suffix_py = format!("{slash_path}.py");
        let started = Instant::now();
        let walker = WalkBuilder::new(workspace_root)
            .hidden(false)
            .git_ignore(true)
            .filter_entry(|e| !IGNORED_DIRS.contains(&e.file_name().to_string_lossy().as_ref()))
            .build();
        for entry in walker.flatten() {
            if started.elapsed() >= Duration::from_millis(120) {
                break;
            }
            if !entry.file_type().map(|t| t.is_file()).unwrap_or(false) {
                continue;
            }
            let p_str = entry.path().to_string_lossy().replace('\\', "/");
            if p_str.ends_with(&suffix_java)
                || p_str.ends_with(&suffix_kt)
                || p_str.ends_with(&suffix_py)
            {
                out.push(entry.path().to_path_buf());
                if out.len() >= 4 {
                    break;
                }
            }
        }
    }

    out
}

fn resolve_rust_import(
    workspace_root: &Path,
    current_dir: &Path,
    raw: &str,
    out: &mut Vec<PathBuf>,
) {
    let (base_dir, rest) = if let Some(r) = raw.strip_prefix("crate::") {
        let src_dir = find_ancestor_named(current_dir, "src")
            .unwrap_or_else(|| workspace_root.join("src"));
        (src_dir, r)
    } else if let Some(r) = raw.strip_prefix("super::") {
        (current_dir.parent().unwrap_or(current_dir).to_path_buf(), r)
    } else if let Some(r) = raw.strip_prefix("self::") {
        (current_dir.to_path_buf(), r)
    } else {
        return;
    };

    let segments: Vec<&str> = rest.split("::").filter(|s| !s.is_empty()).collect();
    // 尝试完整路径及去掉末段符号名后的模块路径
    for len in (1..=segments.len()).rev() {
        let rel = segments[..len].join("/");
        let base = base_dir.join(&rel);
        push_resolved_candidates(&base, "rs", out);
        if !out.is_empty() {
            break;
        }
    }
}

fn find_ancestor_named(start: &Path, target_name: &str) -> Option<PathBuf> {
    let mut cur = Some(start);
    while let Some(dir) = cur {
        if dir.file_name().and_then(|s| s.to_str()) == Some(target_name) {
            return Some(dir.to_path_buf());
        }
        cur = dir.parent();
    }
    None
}

fn push_resolved_candidates(base: &Path, current_ext: &str, out: &mut Vec<PathBuf>) {
    if base.is_file() {
        out.push(base.to_path_buf());
        return;
    }

    let exts: &[&str] = match language_family(current_ext) {
        "js" => JS_TS_EXTS,
        "java" => JAVA_KT_EXTS,
        "py" => PY_EXTS,
        "rust" => RUST_EXTS,
        "go" => GO_EXTS,
        "cpp" => CPP_EXTS,
        "style" => STYLE_EXTS,
        _ => ALL_CODE_EXTS,
    };

    for ext in exts {
        let candidate = append_extension(base, ext);
        if candidate.is_file() {
            out.push(candidate);
            return;
        }
    }

    // 目录入口文件（index.ts / mod.rs / __init__.py）
    if base.is_dir() {
        let index_names: &[&str] = match language_family(current_ext) {
            "js" => &["index.ts", "index.tsx", "index.js", "index.jsx", "index.vue"],
            "rust" => &["mod.rs", "lib.rs"],
            "py" => &["__init__.py"],
            _ => &["index.ts", "index.js", "mod.rs", "__init__.py"],
        };
        for name in index_names {
            let candidate = base.join(name);
            if candidate.is_file() {
                out.push(candidate);
                return;
            }
        }
    }
}

fn append_extension(base: &Path, ext: &str) -> PathBuf {
    let mut os = base.as_os_str().to_os_string();
    os.push(".");
    os.push(ext);
    PathBuf::from(os)
}

fn find_best_definition_in_file(path: &Path, symbol: &str) -> Option<(usize, String, i32)> {
    let meta = fs::metadata(path).ok()?;
    if !meta.is_file() || meta.len() > MAX_SCAN_FILE_BYTES {
        return None;
    }
    let content = fs::read_to_string(path).ok()?;
    if !content.contains(symbol) {
        return None;
    }
    let mut best: Option<(usize, String, i32)> = None;
    for (idx, line) in content.lines().enumerate() {
        let score = definition_line_score(line, symbol);
        if score > 0 {
            let replace = best.as_ref().map(|b| score > b.2).unwrap_or(true);
            if replace {
                best = Some((idx + 1, trim_preview(line), score));
                if score >= 3 {
                    break;
                }
            }
        }
    }
    best
}

fn find_default_export_line(path: &Path) -> Option<usize> {
    let content = fs::read_to_string(path).ok()?;
    for (idx, line) in content.lines().enumerate() {
        let trimmed = line.trim_start();
        if trimmed.starts_with("export default")
            || trimmed.starts_with("<script")
            || trimmed.starts_with("pub struct ")
            || trimmed.starts_with("public class ")
        {
            return Some(idx + 1);
        }
    }
    None
}

fn read_line_preview(path: &Path, line: usize) -> Option<String> {
    let content = fs::read_to_string(path).ok()?;
    content
        .lines()
        .nth(line.saturating_sub(1))
        .map(trim_preview)
}

fn trim_preview(line: &str) -> String {
    let trimmed = line.trim();
    const MAX_CHARS: usize = 120;
    if trimmed.chars().count() <= MAX_CHARS {
        trimmed.to_string()
    } else {
        let prefix: String = trimmed.chars().take(MAX_CHARS).collect();
        format!("{prefix}…")
    }
}

fn is_ident_byte(b: u8) -> bool {
    b.is_ascii_alphanumeric() || b == b'_' || b == b'$'
}

/// 在一行代码里查找作为完整标识符出现的 `symbol` 起始字节下标。
fn find_word_positions(line: &str, symbol: &str) -> Vec<usize> {
    let mut positions = Vec::new();
    let bytes = line.as_bytes();
    let sym_len = symbol.len();
    let mut start = 0;
    while let Some(rel) = line[start..].find(symbol) {
        let pos = start + rel;
        let left_ok = pos == 0 || !is_ident_byte(bytes[pos - 1]);
        let right_idx = pos + sym_len;
        let right_ok = right_idx >= bytes.len() || !is_ident_byte(bytes[right_idx]);
        if left_ok && right_ok {
            positions.push(pos);
        }
        start = pos + sym_len.max(1);
    }
    positions
}

/// 判断一行是否为 `symbol` 的声明/定义行；返回权重 `0`（非定义）或 `1..=3`（越高越可信）。
///
/// 与渲染层 `codeNavigation.ts` 的 `scoreDefinitionLine` 逐行等价（两边共用同一组测试向量）：
/// 判据不允许任何语言分支，否则两份实现一漂移，同一个符号在本地与工作区就给出不同分数。
pub fn definition_line_score(line: &str, symbol: &str) -> i32 {
    let trimmed = line.trim();
    if trimmed.is_empty()
        || trimmed.starts_with("//")
        || trimmed.starts_with("/*")
        || trimmed.starts_with('*')
        || trimmed.starts_with('#')
        || trimmed.starts_with("import ")
        || trimmed.starts_with("from ")
        || trimmed.starts_with("use ")
        || trimmed.starts_with("package ")
    {
        return 0;
    }

    let positions = find_word_positions(trimmed, symbol);
    if positions.is_empty() {
        return 0;
    }

    // 显式声明关键字后紧跟 symbol（跨语言通用，最高权重 3）
    const TYPE_DECL_KEYWORDS: &[&str] = &[
        "class", "interface", "type", "enum", "record", "struct", "trait", "mod", "object",
        "protocol", "namespace",
    ];
    const FN_DECL_KEYWORDS: &[&str] = &["function", "fn", "def", "func", "sub"];
    const VAR_DECL_KEYWORDS: &[&str] = &["const", "let", "var", "val", "static"];

    for pos in positions {
        let before = trimmed[..pos].trim_end();
        let after = trimmed[pos + symbol.len()..].trim_start();
        let prev_token = before
            .rsplit(|c: char| !(c.is_ascii_alphanumeric() || c == '_'))
            .next()
            .unwrap_or("");

        // 避免把 `import { Foo }` / `export { Foo }` / `new Foo(` / `: Foo` / `return Foo` 误判为定义
        if matches!(
            prev_token,
            "new" | "return" | "throw" | "extends" | "implements" | "typeof" | "instanceof" | "as"
        ) {
            continue;
        }

        if TYPE_DECL_KEYWORDS.contains(&prev_token) {
            // `type` 后可能是 Go/TS/Rust 类型声明，确保不是字段名 `type: Foo`
            if !before.ends_with(':') {
                return 3;
            }
        }

        // Go 接收器方法：`func (r *Repo) Foo(`
        if prev_token.is_empty() && before.starts_with("func ") && before.ends_with(')') && after.starts_with('(') {
            return 3;
        }

        if FN_DECL_KEYWORDS.contains(&prev_token) {
            return 3;
        }

        if VAR_DECL_KEYWORDS.contains(&prev_token)
            && (after.starts_with('=') || after.starts_with(':') || after.starts_with('<'))
        {
            return 2;
        }

        // Java / Kotlin / C# / C++ / TS 类方法声明：`public Foo bar(...) {` / `async bar(...) {`
        let is_method_like = after.starts_with('(') || after.starts_with('<');
        if is_method_like && !before.is_empty() {
            // 排除调用表达式：`obj.foo(`、`if (foo(`、`return foo(`、赋值右边 `= foo(`
            let looks_like_call = before.ends_with('.')
                || before.ends_with("::")
                || before.ends_with("->")
                || before.ends_with('(')
                || before.ends_with(',')
                || before.ends_with('=')
                || before.ends_with('!')
                || before.ends_with('&')
                || before.ends_with('|')
                || before.ends_with('?')
                || before.ends_with(':');
            if !looks_like_call {
                if trimmed.ends_with('{')
                    || trimmed.ends_with(';')
                    || trimmed.ends_with(')')
                    || trimmed.contains(") {")
                    || trimmed.contains("):")
                {
                    // 要求前面至少有修饰符或返回类型（不能是裸 `foo()`）
                    let first_tok = before.split_whitespace().next().unwrap_or("");
                    if !matches!(first_tok, "if" | "for" | "while" | "switch" | "catch" | "await") {
                        return 2;
                    }
                }
            }
        }

        // Vue / JS 对象方法或属性定义（如 `foo: (` 或 `foo(` 在顶层缩进）
        if before.is_empty()
            && after.starts_with('(')
            && (trimmed.ends_with('{') || trimmed.contains("):"))
        {
            return 1;
        }
    }

    0
}

#[cfg(test)]
mod tests {
    use super::*;

    fn make_temp_workspace() -> PathBuf {
        let dir = std::env::temp_dir().join(format!("lx-code-nav-{}", uuid::Uuid::new_v4()));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn resolves_ts_import_hint_to_exact_definition_line() {
        let root = make_temp_workspace();
        let utils = root.join("src/utils");
        fs::create_dir_all(&utils).unwrap();
        let current = root.join("src/App.ts");
        let target = utils.join("helper.ts");
        fs::write(&current, "import { formatTitle } from './utils/helper';\nformatTitle();\n").unwrap();
        fs::write(
            &target,
            "// header\nexport const OTHER = 1;\nexport function formatTitle(s: string) {\n  return s.trim();\n}\n",
        )
        .unwrap();

        let res = resolve_definitions_in_workspace(
            &root,
            &current,
            "formatTitle",
            &["./utils/helper".to_string()],
            None,
        );
        assert_eq!(res.items.len(), 1);
        assert_eq!(res.items[0].relative_path, "src/utils/helper.ts");
        assert_eq!(res.items[0].line, 3);
        fs::remove_dir_all(&root).ok();
    }

    #[test]
    fn resolves_java_package_import_and_fallback_workspace_search() {
        let root = make_temp_workspace();
        let pkg = root.join("src/main/java/com/demo");
        fs::create_dir_all(&pkg).unwrap();
        let caller = pkg.join("Controller.java");
        let svc = pkg.join("OrderService.java");
        fs::write(&caller, "package com.demo;\nimport com.demo.OrderService;\nclass Controller {}\n").unwrap();
        fs::write(
            &svc,
            "package com.demo;\npublic class OrderService {\n    public void createOrder() {\n    }\n}\n",
        )
        .unwrap();

        let by_import = resolve_definitions_in_workspace(
            &root,
            &caller,
            "OrderService",
            &["com.demo.OrderService".to_string()],
            None,
        );
        assert_eq!(by_import.items.len(), 1);
        assert_eq!(by_import.items[0].line, 2);

        let by_fallback = resolve_definitions_in_workspace(&root, &caller, "createOrder", &[], None);
        assert_eq!(by_fallback.items.len(), 1);
        assert_eq!(by_fallback.items[0].relative_path, "src/main/java/com/demo/OrderService.java");
        assert_eq!(by_fallback.items[0].line, 3);
        fs::remove_dir_all(&root).ok();
    }

    /// 与渲染层 `codeNavigation.ts` 的 `scoreDefinitionLine` 共用同一组向量：两边必须逐条给出相同权重。
    #[test]
    fn definition_line_score_matches_renderer_vectors() {
        let cases: &[(&str, &str, i32)] = &[
            ("export function formatTitle(s: string) {", "formatTitle", 3),
            ("export const helper = (x: number) => x;", "helper", 2),
            ("  public void createOrder() {", "createOrder", 2),
            ("  handleClick() {", "handleClick", 1),
            ("  def build_plan(x):", "build_plan", 3),
            ("  fn resolve_definitions(", "resolve_definitions", 3),
            ("  func (r *Repo) Foo(", "Foo", 3),
            ("  import { helper } from './h';", "helper", 0),
            ("  return helper(42);", "helper", 0),
            ("  let total = helper(1);", "helper", 0),
            ("  OrderService s = new OrderService();", "OrderService", 0),
        ];
        for (line, symbol, expected) in cases {
            assert_eq!(
                definition_line_score(line, symbol),
                *expected,
                "line={line} symbol={symbol}"
            );
        }
    }

    #[test]
    fn resolves_direct_import_path_with_vue_extension() {
        let root = make_temp_workspace();
        let comp = root.join("src/components");
        fs::create_dir_all(&comp).unwrap();
        let current = comp.join("Parent.vue");
        let child = comp.join("ChildCard.vue");
        fs::write(&current, "<script setup>import ChildCard from './ChildCard.vue'</script>\n").unwrap();
        fs::write(&child, "<script setup lang=\"ts\">\n</script>\n").unwrap();

        let res = resolve_definitions_in_workspace(
            &root,
            &current,
            "",
            &[],
            Some("./ChildCard.vue"),
        );
        assert_eq!(res.items.len(), 1);
        assert_eq!(res.items[0].relative_path, "src/components/ChildCard.vue");
        assert_eq!(res.items[0].line, 1);
        fs::remove_dir_all(&root).ok();
    }
}
