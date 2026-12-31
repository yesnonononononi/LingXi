//! L1 零索引按需代码定义查找（供预览面板 `Ctrl+B` / `Ctrl+Click` 跳转使用）。
//!
//! 设计原则：零语言 `switch/match` 穷举，全链路数据驱动 + 目录拓扑驱动：
//! 1. 直接导入路径（光标落在 import/include 路径字符串上）：按相对路径、工作区别名、模块/包路径解析直达目标文件；
//! 2. 导入提示（当前文件导入符号或其接收者类型的模块/包路径）：优先只在对应文件内定位定义行；
//! 3. 兜底扫描：按后缀互通组白名单过滤（未知后缀自动仅扫同后缀），从当前文件所在目录沿祖先链
//!    向 `workspace_root` 同心圆逐层外扩（剪枝已扫子树），并过滤跨文件不可见的局部值声明。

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

/// 互相关联的源码后缀分组表（唯一真源，数据驱动，无语言分支）。
/// 未出现在表中的后缀自动收敛为「仅匹配自身后缀」。
const EXT_GROUPS: &[&[&str]] = &[
    &[
        "ts", "tsx", "mts", "cts", "js", "jsx", "mjs", "cjs", "vue", "svelte", "astro",
    ],
    &["java", "kt", "kts"],
    &["py", "pyi"],
    &["rs"],
    &["go"],
    &["c", "h", "cc", "cpp", "cxx", "hpp", "hh"],
    &["cs"],
    &["rb", "erb"],
    &["php"],
    &["swift"],
    &["dart"],
    &["css", "scss", "sass", "less"],
];

/// 非分组源码但空后缀兜底时允许扫描的文本格式，与 `EXT_GROUPS` 合并构成全量白名单。
const EXTRA_CODE_EXTS: &[&str] = &["html", "htm", "json", "sql"];

const INDEX_ENTRY_NAMES: &[&str] = &[
    "index.ts",
    "index.tsx",
    "index.js",
    "index.jsx",
    "index.vue",
    "mod.rs",
    "lib.rs",
    "__init__.py",
];

const TYPE_DECL_KEYWORDS: &[&str] = &[
    "class",
    "interface",
    "type",
    "enum",
    "record",
    "struct",
    "trait",
    "mod",
    "object",
    "protocol",
    "namespace",
];
const FN_DECL_KEYWORDS: &[&str] = &["function", "fn", "def", "func", "sub"];
const VAR_DECL_KEYWORDS: &[&str] = &["const", "let", "var", "val", "static"];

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
    #[serde(default)]
    pub is_call: bool,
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

/// 内部查询参数收敛对象，避免多参数透传。
pub struct DefinitionQuery<'a> {
    pub workspace_root: &'a Path,
    pub current_file: &'a Path,
    pub symbol: &'a str,
    pub import_hints: &'a [String],
    pub direct_import_path: Option<&'a str>,
    pub is_call: bool,
}

/// 在工作区根目录下按 L1 三层策略解析符号或导入路径的定义位置。
pub fn resolve_definitions_in_workspace(query: &DefinitionQuery<'_>) -> CodeDefinitionResult {
    let symbol = query.symbol.trim();
    let current_ext = file_ext_lower(query.current_file);
    let normalized_root = normalize_lexical_path(query.workspace_root);
    let normalized_current = normalize_lexical_path(query.current_file);
    let current_dir = normalized_current
        .parent()
        .unwrap_or(normalized_root.as_path())
        .to_path_buf();

    // 1. 光标直接落在导入路径字符串上：解析目标文件即可
    if let Some(raw_import) = query
        .direct_import_path
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        let mut items = Vec::new();
        for target in resolve_import_targets(&normalized_root, &current_dir, raw_import, &current_ext)
        {
            let line = if !symbol.is_empty() {
                find_best_definition_in_file(&target, symbol, query.is_call)
                    .map(|(ln, _, _)| ln)
                    .unwrap_or(1)
            } else {
                1
            };
            let preview = read_line_preview(&target, line).unwrap_or_default();
            items.push(make_hit(&normalized_root, &target, line, preview, 200));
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

    // 2. 优先按当前文件的 import / package / mod / 接收者类型提示定向查目标文件（按优先级命中即停）
    let mut hint_hits = Vec::new();
    let mut visited_files: HashSet<String> = HashSet::new();
    for hint in query.import_hints {
        let trimmed = hint.trim();
        if trimmed.is_empty() {
            continue;
        }
        for target in resolve_import_targets(&normalized_root, &current_dir, trimmed, &current_ext)
        {
            let key = path_identity_key(&target);
            if !visited_files.insert(key) {
                continue;
            }
            if let Some((line, preview, decl_weight)) =
                find_best_definition_in_file(&target, symbol, query.is_call)
            {
                hint_hits.push(make_hit(
                    &normalized_root,
                    &target,
                    line,
                    preview,
                    140 + decl_weight * 10,
                ));
            } else if file_stem_matches(&target, symbol) {
                // 单文件组件 / 默认导出模块，文件名即符号名
                let line = find_default_export_line(&target).unwrap_or(1);
                let preview = read_line_preview(&target, line).unwrap_or_default();
                hint_hits.push(make_hit(&normalized_root, &target, line, preview, 130));
            }
        }
        if !hint_hits.is_empty() {
            break;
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

    // 3. 兜底：同后缀组白名单 + 从当前目录向 workspace_root 同心圆逐层外扩扫描
    let started = Instant::now();
    let current_key = path_identity_key(&normalized_current);
    let rings = build_expanding_rings(&current_dir, &normalized_root);
    let mut hits: Vec<CodeDefinitionHit> = Vec::new();
    let mut partial = false;
    let mut truncated = false;
    let mut prev_ring_key: Option<String> = None;

    for ring_dir in rings {
        if started.elapsed() >= DEFINITION_SCAN_BUDGET {
            partial = true;
            break;
        }
        let skip_key = prev_ring_key.clone();
        let walker = WalkBuilder::new(&ring_dir)
            .hidden(false)
            .git_ignore(true)
            .filter_entry(move |e| {
                let name = e.file_name().to_string_lossy();
                if IGNORED_DIRS.contains(&name.as_ref()) {
                    return false;
                }
                if let Some(ref done_key) = skip_key {
                    if path_identity_key(e.path()) == *done_key {
                        return false;
                    }
                }
                true
            })
            .build();

        for entry in walker.flatten() {
            if started.elapsed() >= DEFINITION_SCAN_BUDGET {
                partial = true;
                break;
            }
            if !entry.file_type().map(|t| t.is_file()).unwrap_or(false) {
                continue;
            }
            let path = entry.path();
            let ext = file_ext_lower(path);
            if !ext_matches_current(&ext, &current_ext) {
                continue;
            }
            let norm_path = normalize_lexical_path(path);
            if path_identity_key(&norm_path) == current_key {
                continue;
            }

            let Ok(meta) = entry.metadata() else {
                continue;
            };
            if meta.len() > MAX_SCAN_FILE_BYTES {
                continue;
            }
            let Ok(content) = fs::read_to_string(&norm_path) else {
                continue;
            };

            let dist_bonus = directory_proximity_bonus(
                &current_dir,
                norm_path.parent().unwrap_or(normalized_root.as_path()),
            );
            let stem_hit = file_stem_matches(&norm_path, symbol);
            let mut matched_in_file = false;

            if content.contains(symbol) {
                let mut best_in_file: Option<(usize, String, i32)> = None;
                for (idx, line_str) in content.lines().enumerate() {
                    let weight = cross_file_definition_score(line_str, symbol, query.is_call);
                    if weight > 0 {
                        let replace = best_in_file
                            .as_ref()
                            .map(|b| weight > b.2)
                            .unwrap_or(true);
                        if replace {
                            best_in_file = Some((idx + 1, trim_preview(line_str), weight));
                        }
                    }
                }
                if let Some((line_no, preview, weight)) = best_in_file {
                    matched_in_file = true;
                    let mut hit = make_hit(
                        &normalized_root,
                        &norm_path,
                        line_no,
                        preview,
                        50 + dist_bonus + weight * 10,
                    );
                    if is_test_path(&hit.relative_path) {
                        hit.score -= 12;
                    }
                    hits.push(hit);
                }
            }

            if !matched_in_file && stem_hit && !query.is_call {
                let preview = content
                    .lines()
                    .next()
                    .map(trim_preview)
                    .unwrap_or_default();
                let mut hit =
                    make_hit(&normalized_root, &norm_path, 1, preview, 65 + dist_bonus);
                if is_test_path(&hit.relative_path) {
                    hit.score -= 12;
                }
                hits.push(hit);
            }

            if hits.len() >= MAX_DEFINITION_HITS * 3 {
                truncated = true;
                break;
            }
        }

        if partial || truncated {
            break;
        }
        prev_ring_key = Some(path_identity_key(&ring_dir));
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

/// 当未提供会话工作区根目录时，从当前文件向上探测最近的项目根目录。
pub fn infer_project_root(current_file: &Path) -> PathBuf {
    let start_dir = current_file.parent().unwrap_or(current_file);
    let markers = [
        ".git",
        "pom.xml",
        "Cargo.toml",
        "package.json",
        "go.mod",
        "pyproject.toml",
    ];
    let mut dir = Some(start_dir);
    while let Some(cur) = dir {
        if markers.iter().any(|m| cur.join(m).exists()) {
            return cur.to_path_buf();
        }
        dir = cur.parent();
    }
    start_dir.to_path_buf()
}

/// 构建从 `current_dir` 逐级向 `workspace_root` 外扩的祖先目录链（与 `path_identity_key` 同口径）。
fn build_expanding_rings(current_dir: &Path, workspace_root: &Path) -> Vec<PathBuf> {
    if !is_path_within(current_dir, workspace_root) {
        return vec![workspace_root.to_path_buf()];
    }
    let root_key = path_identity_key(workspace_root);
    let mut rings = Vec::new();
    let mut cur = current_dir.to_path_buf();
    loop {
        rings.push(cur.clone());
        if path_identity_key(&cur) == root_key {
            break;
        }
        let Some(parent) = cur.parent() else {
            break;
        };
        let next = parent.to_path_buf();
        if !is_path_within(&next, workspace_root) {
            rings.push(workspace_root.to_path_buf());
            break;
        }
        cur = next;
    }
    rings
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

/// 跨平台路径去重键：Windows 按大小写不敏感归一，类 Unix 保留原始大小写避免把 `Foo.ts`/`foo.ts` 混成同文件。
fn path_identity_key(path: &Path) -> String {
    let s = normalize_lexical_path(path)
        .to_string_lossy()
        .replace('\\', "/");
    #[cfg(windows)]
    {
        s.to_ascii_lowercase()
    }
    #[cfg(not(windows))]
    {
        s
    }
}

fn is_path_within(child: &Path, root: &Path) -> bool {
    let child_key = path_identity_key(child);
    let root_key = path_identity_key(root).trim_end_matches('/').to_string();
    if child_key == root_key {
        return true;
    }
    child_key
        .strip_prefix(&root_key)
        .map(|rest| rest.starts_with('/'))
        .unwrap_or(false)
}

fn strip_root_relative(path: &Path, normalized_root: &Path) -> Option<String> {
    if let Ok(rel) = path.strip_prefix(normalized_root) {
        return Some(rel.to_string_lossy().replace('\\', "/"));
    }
    if !is_path_within(path, normalized_root) {
        return None;
    }
    let path_str = path.to_string_lossy().replace('\\', "/");
    let root_len = normalized_root
        .to_string_lossy()
        .replace('\\', "/")
        .trim_end_matches('/')
        .len();
    path_str
        .get(root_len..)
        .map(|s| s.trim_start_matches('/').to_string())
        .filter(|s| !s.is_empty())
}

fn make_hit(
    normalized_root: &Path,
    path: &Path,
    line: usize,
    preview: String,
    score: i32,
) -> CodeDefinitionHit {
    let normalized_path = normalize_lexical_path(path);
    let relative_path = strip_root_relative(&normalized_path, normalized_root).unwrap_or_else(|| {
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
        let key = (path_identity_key(Path::new(&item.path)), item.line);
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

fn ext_group_for(ext: &str) -> Option<&'static [&'static str]> {
    EXT_GROUPS.iter().copied().find(|group| group.contains(&ext))
}

fn is_known_code_ext(ext: &str) -> bool {
    ext_group_for(ext).is_some() || EXTRA_CODE_EXTS.contains(&ext)
}

/// 候选文件后缀是否与当前文件属于同一互通后缀组（未知后缀自动仅匹配自身后缀）。
fn ext_matches_current(candidate_ext: &str, current_ext: &str) -> bool {
    if candidate_ext.is_empty() {
        return false;
    }
    if current_ext.is_empty() {
        return is_known_code_ext(candidate_ext);
    }
    if let Some(group) = ext_group_for(current_ext) {
        group.contains(&candidate_ext)
    } else {
        candidate_ext == current_ext
    }
}

fn is_test_path(rel_path: &str) -> bool {
    let lower = rel_path.to_ascii_lowercase();
    if lower.contains("/test/")
        || lower.contains("/tests/")
        || lower.contains("/__tests__/")
        || lower.starts_with("test/")
        || lower.starts_with("tests/")
    {
        return true;
    }
    let file_name = rel_path.rsplit('/').next().unwrap_or(rel_path);
    let lower_name = file_name.to_ascii_lowercase();
    if lower_name.contains(".test.") || lower_name.contains(".spec.") {
        return true;
    }
    let stem = Path::new(file_name)
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("");
    stem.ends_with("Test") || stem.ends_with("Tests")
}

fn directory_proximity_bonus(a: &Path, b: &Path) -> i32 {
    if path_identity_key(a) == path_identity_key(b) {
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

    // 2. 路径别名（@/ 或 ~/）
    if let Some(rest) = clean
        .strip_prefix("@/")
        .or_else(|| clean.strip_prefix("~/"))
    {
        let mut bases = vec![
            workspace_root.join("src").join(rest),
            workspace_root.join("frontend").join("src").join(rest),
        ];
        if let Some(src_root) = find_ancestor_named(current_dir, "src") {
            bases.insert(0, src_root.join(rest));
        }
        for base in bases {
            push_resolved_candidates(&base, current_ext, &mut out);
            if !out.is_empty() {
                break;
            }
        }
        return out;
    }

    // 3. 模块作用域路径（crate:: / super:: / self::）
    if clean.starts_with("crate::") || clean.starts_with("super::") || clean.starts_with("self::") {
        resolve_scoped_module_import(workspace_root, current_dir, clean, current_ext, &mut out);
        return out;
    }

    // 4. 点分/斜杠模块或包路径（如 com.summit.lx.Foo、a/b/c）
    let slash_path = if clean.contains('/') {
        clean.to_string()
    } else if clean.contains('.') && !clean.starts_with('.') {
        clean.replace('.', "/")
    } else {
        clean.to_string()
    };

    let mut candidate_roots: Vec<PathBuf> = Vec::new();
    // 沿当前文件祖先链向上收集潜在源码根（兼容任意模块层级），再补常见根
    let mut anc = Some(current_dir);
    while let Some(dir) = anc {
        candidate_roots.push(dir.to_path_buf());
        if path_identity_key(dir) == path_identity_key(workspace_root) {
            break;
        }
        anc = dir.parent();
    }
    for extra in [
        workspace_root.join("src"),
        workspace_root.join("src/main/java"),
        workspace_root.join("src/main/kotlin"),
        workspace_root.join("src/test/java"),
    ] {
        if !candidate_roots.contains(&extra) {
            candidate_roots.push(extra);
        }
    }

    for root in candidate_roots {
        let base = root.join(&slash_path);
        push_resolved_candidates(&base, current_ext, &mut out);
        if !out.is_empty() {
            break;
        }
    }

    // 多模块仓库下仍未命中时，按同后缀组匹配路径后缀（如 `com/summit/lx/Foo.<ext>`）
    if out.is_empty() && slash_path.contains('/') {
        let suffix_prefix = format!("/{slash_path}.");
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
            let path = entry.path();
            let ext = file_ext_lower(path);
            if !ext_matches_current(&ext, current_ext) {
                continue;
            }
            let p_str = format!("/{}", path.to_string_lossy().replace('\\', "/"));
            if p_str.ends_with(&format!("{suffix_prefix}{ext}")) {
                out.push(path.to_path_buf());
                if out.len() >= 4 {
                    break;
                }
            }
        }
    }

    out
}

fn resolve_scoped_module_import(
    workspace_root: &Path,
    current_dir: &Path,
    raw: &str,
    current_ext: &str,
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
    for len in (1..=segments.len()).rev() {
        let rel = segments[..len].join("/");
        let base = base_dir.join(&rel);
        push_resolved_candidates(&base, current_ext, out);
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

    if let Some(group) = ext_group_for(current_ext) {
        for ext in group {
            let candidate = append_extension(base, ext);
            if candidate.is_file() {
                out.push(candidate);
                return;
            }
        }
    } else if !current_ext.is_empty() {
        let candidate = append_extension(base, current_ext);
        if candidate.is_file() {
            out.push(candidate);
            return;
        }
    } else {
        for ext in EXT_GROUPS
            .iter()
            .flat_map(|g| g.iter())
            .chain(EXTRA_CODE_EXTS.iter())
        {
            let candidate = append_extension(base, ext);
            if candidate.is_file() {
                out.push(candidate);
                return;
            }
        }
    }

    // 目录入口文件（index.* / mod.rs / __init__.py）
    if base.is_dir() {
        for name in INDEX_ENTRY_NAMES {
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

fn find_best_definition_in_file(
    path: &Path,
    symbol: &str,
    is_call: bool,
) -> Option<(usize, String, i32)> {
    let meta = fs::metadata(path).ok()?;
    if !meta.is_file() || meta.len() > MAX_SCAN_FILE_BYTES {
        return None;
    }
    let content = fs::read_to_string(path).ok()?;
    if !content.contains(symbol) {
        return None;
    }
    let early_exit = if is_call { 4 } else { 3 };
    let mut best: Option<(usize, String, i32)> = None;
    for (idx, line) in content.lines().enumerate() {
        let score = cross_file_definition_score(line, symbol, is_call);
        if score > 0 {
            let replace = best.as_ref().map(|b| score > b.2).unwrap_or(true);
            if replace {
                best = Some((idx + 1, trim_preview(line), score));
                if score >= early_exit {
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

/// 判断一行是否为跨文件可见的 `symbol` 定义，结合调用形态（`is_call`）修正权重。
///
/// 底层仍直接复用 `definition_line_score`（与前端 `scoreDefinitionLine` 逐行等价），
/// 仅在此之上过滤缩进在代码块内部且无导出/公开修饰符的普通值变量（如函数内的 `const scan = ...`）。
pub fn cross_file_definition_score(line: &str, symbol: &str, is_call: bool) -> i32 {
    let base = definition_line_score(line, symbol);
    if base == 0 {
        return 0;
    }

    let trimmed = line.trim();
    let is_indented = line.starts_with([' ', '\t']);
    let has_visibility_prefix = [
        "export ",
        "pub ",
        "pub(",
        "public ",
        "protected ",
        "internal ",
        "static ",
        "final ",
        "readonly ",
    ]
    .iter()
    .any(|kw| trimmed.starts_with(kw));

    // 缩进在块内的局部 `const/let/var/val` 不可能被外部文件直接引用
    let starts_with_var_kw = VAR_DECL_KEYWORDS
        .iter()
        .any(|kw| trimmed.starts_with(kw) && trimmed.as_bytes().get(kw.len()) == Some(&b' '));
    if is_indented && starts_with_var_kw && !has_visibility_prefix {
        return 0;
    }

    if !is_call {
        return base;
    }

    // 调用点（`foo(...)`）：优先匹配函数/方法签名或函数值，非函数普通值声明降权
    let looks_callable = find_word_positions(trimmed, symbol).into_iter().any(|pos| {
        let after = trimmed[pos + symbol.len()..].trim_start();
        after.starts_with('(')
            || after.starts_with('<')
            || after.contains("=>")
            || after.contains("function")
    });
    if looks_callable {
        base + 1
    } else {
        (base - 1).max(1)
    }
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
        if prev_token.is_empty()
            && before.starts_with("func ")
            && before.ends_with(')')
            && after.starts_with('(')
        {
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
        fs::write(
            &current,
            "import { formatTitle } from './utils/helper';\nformatTitle();\n",
        )
        .unwrap();
        fs::write(
            &target,
            "// header\nexport const OTHER = 1;\nexport function formatTitle(s: string) {\n  return s.trim();\n}\n",
        )
        .unwrap();

        let hints = ["./utils/helper".to_string()];
        let res = resolve_definitions_in_workspace(&DefinitionQuery {
            workspace_root: &root,
            current_file: &current,
            symbol: "formatTitle",
            import_hints: &hints,
            direct_import_path: None,
            is_call: true,
        });
        assert_eq!(res.items.len(), 1);
        assert_eq!(res.items[0].relative_path, "src/utils/helper.ts");
        assert_eq!(res.items[0].line, 3);
        fs::remove_dir_all(&root).ok();
    }

    #[test]
    fn resolves_dotted_package_hint_to_method_definition() {
        let root = make_temp_workspace();
        let api = root.join("src/main/java/com/demo/acp/api");
        let app = root.join("src/main/java/com/demo/acp/application");
        fs::create_dir_all(&api).unwrap();
        fs::create_dir_all(&app).unwrap();

        let controller = api.join("AcpPeerController.java");
        // 同目录故意放一个同名方法诱饵：若点分包路径解析失效退回兜底同心圆，会先命中 api/Decoy.java
        let decoy = api.join("DecoyScanner.java");
        let scanner = app.join("LocalAcpAgentScanner.java");
        fs::write(
            &controller,
            "package com.demo.acp.api;\nimport com.demo.acp.application.LocalAcpAgentScanner;\nclass AcpPeerController {}\n",
        )
        .unwrap();
        fs::write(
            &decoy,
            "package com.demo.acp.api;\npublic class DecoyScanner {\n    public void scan() {}\n}\n",
        )
        .unwrap();
        fs::write(
            &scanner,
            "package com.demo.acp.application;\npublic class LocalAcpAgentScanner {\n    public List<Peer> scan() {\n        return List.of();\n    }\n}\n",
        )
        .unwrap();

        let hints = ["com.demo.acp.application.LocalAcpAgentScanner".to_string()];
        let res = resolve_definitions_in_workspace(&DefinitionQuery {
            workspace_root: &root,
            current_file: &controller,
            symbol: "scan",
            import_hints: &hints,
            direct_import_path: None,
            is_call: true,
        });
        assert_eq!(res.items.len(), 1);
        assert_eq!(
            res.items[0].relative_path,
            "src/main/java/com/demo/acp/application/LocalAcpAgentScanner.java"
        );
        assert_eq!(res.items[0].line, 3);
        fs::remove_dir_all(&root).ok();
    }

    #[test]
    fn isolates_extension_groups_against_real_cross_file_definitions() {
        let root = make_temp_workspace();
        let fe = root.join("frontend/src/views");
        let api = root.join("src/main/java/com/demo/acp/api");
        let app = root.join("src/main/java/com/demo/acp/application");
        fs::create_dir_all(&fe).unwrap();
        fs::create_dir_all(&api).unwrap();
        fs::create_dir_all(&app).unwrap();

        // 放跨文件可见的真实前端导出函数：若关闭后缀组隔离，此文件必被命中导致 items.len()==2
        let ts_real_def = fe.join("scan.ts");
        let controller = api.join("AcpPeerController.java");
        let scanner = app.join("LocalAcpAgentScanner.java");
        fs::write(&ts_real_def, "export function scan() {\n  return 1;\n}\n").unwrap();
        fs::write(
            &controller,
            "package com.demo.acp.api;\nclass AcpPeerController {}\n",
        )
        .unwrap();
        fs::write(
            &scanner,
            "package com.demo.acp.application;\npublic class LocalAcpAgentScanner {\n    public List<Peer> scan() {\n        return List.of();\n    }\n}\n",
        )
        .unwrap();

        let res = resolve_definitions_in_workspace(&DefinitionQuery {
            workspace_root: &root,
            current_file: &controller,
            symbol: "scan",
            import_hints: &[],
            direct_import_path: None,
            is_call: true,
        });
        assert_eq!(res.items.len(), 1);
        assert_eq!(
            res.items[0].relative_path,
            "src/main/java/com/demo/acp/application/LocalAcpAgentScanner.java"
        );
        assert_eq!(res.items[0].line, 3);
        fs::remove_dir_all(&root).ok();
    }

    #[test]
    fn unknown_extension_only_scans_same_extension() {
        let root = make_temp_workspace();
        let src = root.join("src");
        fs::create_dir_all(&src).unwrap();
        let current = src.join("main.zig");
        let same_ext = src.join("math.zig");
        let other_ext = src.join("math.ts");
        fs::write(&current, "const x = compute(1);\n").unwrap();
        fs::write(&same_ext, "pub fn compute(n: i32) i32 {\n    return n;\n}\n").unwrap();
        fs::write(&other_ext, "export function compute(n: number) { return n; }\n").unwrap();

        let res = resolve_definitions_in_workspace(&DefinitionQuery {
            workspace_root: &root,
            current_file: &current,
            symbol: "compute",
            import_hints: &[],
            direct_import_path: None,
            is_call: true,
        });
        assert_eq!(res.items.len(), 1);
        assert_eq!(res.items[0].relative_path, "src/math.zig");
        assert_eq!(res.items[0].line, 1);
        fs::remove_dir_all(&root).ok();
    }

    #[test]
    fn filters_indented_local_const_in_cross_file_scan() {
        assert_eq!(
            cross_file_definition_score("  const scan = await fetch();", "scan", true),
            0
        );
        assert!(cross_file_definition_score("export const scan = () => {};", "scan", true) > 0);
        assert!(cross_file_definition_score("const scan = () => {};", "scan", true) > 0);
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
        fs::write(
            &current,
            "<script setup>import ChildCard from './ChildCard.vue'</script>\n",
        )
        .unwrap();
        fs::write(&child, "<script setup lang=\"ts\">\n</script>\n").unwrap();

        let res = resolve_definitions_in_workspace(&DefinitionQuery {
            workspace_root: &root,
            current_file: &current,
            symbol: "",
            import_hints: &[],
            direct_import_path: Some("./ChildCard.vue"),
            is_call: false,
        });
        assert_eq!(res.items.len(), 1);
        assert_eq!(res.items[0].relative_path, "src/components/ChildCard.vue");
        assert_eq!(res.items[0].line, 1);
        fs::remove_dir_all(&root).ok();
    }
}
