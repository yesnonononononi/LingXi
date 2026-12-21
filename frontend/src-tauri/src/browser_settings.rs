use serde::{Deserialize, Serialize};
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};
use std::path::{Path, PathBuf};
use std::sync::RwLock;
use tauri::{AppHandle, Manager};
use url::Url;

pub const DEFAULT_ACTION_TIMEOUT_SEC: u32 = 15;
pub const MIN_ACTION_TIMEOUT_SEC: u32 = 3;
pub const MAX_ACTION_TIMEOUT_SEC: u32 = 120;

pub const DEFAULT_ZOOM_PERCENT: u32 = 100;
pub const MIN_ZOOM_PERCENT: u32 = 50;
pub const MAX_ZOOM_PERCENT: u32 = 200;

fn default_true() -> bool {
    true
}

fn default_action_timeout_sec() -> u32 {
    DEFAULT_ACTION_TIMEOUT_SEC
}

fn default_search_engine() -> String {
    "bing".to_string()
}

fn default_new_window_behavior() -> String {
    "tab".to_string()
}

fn default_zoom() -> u32 {
    DEFAULT_ZOOM_PERCENT
}

/// 内置浏览器与自动化运行时配置（单一真源位于后端 settings.json 的 browser 节点，由前端启动及变更时同步至此内存态）。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct BrowserSettings {
    #[serde(default = "default_true")]
    pub auto_open_panel: bool,
    #[serde(default = "default_true")]
    pub show_agent_hud: bool,
    #[serde(default = "default_action_timeout_sec")]
    pub action_timeout_sec: u32,
    #[serde(default = "default_true")]
    pub allow_local_network: bool,
    #[serde(default)]
    pub blocked_domains: Vec<String>,
    #[serde(default)]
    pub confirm_sensitive_actions: bool,
    #[serde(default = "default_search_engine")]
    pub search_engine: String,
    #[serde(default)]
    pub custom_search_url: String,
    #[serde(default = "default_new_window_behavior")]
    pub new_window_behavior: String,
    #[serde(default = "default_zoom")]
    pub default_zoom: u32,
    #[serde(default = "default_true")]
    pub allow_devtools: bool,
    #[serde(default)]
    pub proxy_url: String,
}

impl Default for BrowserSettings {
    fn default() -> Self {
        Self {
            auto_open_panel: true,
            show_agent_hud: true,
            action_timeout_sec: DEFAULT_ACTION_TIMEOUT_SEC,
            allow_local_network: true,
            blocked_domains: Vec::new(),
            confirm_sensitive_actions: false,
            search_engine: default_search_engine(),
            custom_search_url: String::new(),
            new_window_behavior: default_new_window_behavior(),
            default_zoom: DEFAULT_ZOOM_PERCENT,
            allow_devtools: true,
            proxy_url: String::new(),
        }
    }
}

impl BrowserSettings {
    pub fn sanitize(&mut self) {
        self.action_timeout_sec = self
            .action_timeout_sec
            .clamp(MIN_ACTION_TIMEOUT_SEC, MAX_ACTION_TIMEOUT_SEC);
        self.default_zoom = self.default_zoom.clamp(MIN_ZOOM_PERCENT, MAX_ZOOM_PERCENT);

        self.search_engine = match self.search_engine.trim().to_ascii_lowercase().as_str() {
            "bing" | "google" | "baidu" | "duckduckgo" | "custom" => {
                self.search_engine.trim().to_ascii_lowercase()
            }
            _ => default_search_engine(),
        };

        self.custom_search_url = self.custom_search_url.trim().to_string();

        self.new_window_behavior =
            match self.new_window_behavior.trim().to_ascii_lowercase().as_str() {
                "tab" | "external" => self.new_window_behavior.trim().to_ascii_lowercase(),
                _ => default_new_window_behavior(),
            };

        self.proxy_url = self.proxy_url.trim().to_string();

        let mut cleaned = Vec::new();
        for raw in &self.blocked_domains {
            if let Some(norm) = normalize_domain_rule(raw) {
                if !cleaned.contains(&norm) {
                    cleaned.push(norm);
                }
            }
        }
        self.blocked_domains = cleaned;
    }

    pub fn action_timeout_ms(&self) -> u64 {
        (self
            .action_timeout_sec
            .clamp(MIN_ACTION_TIMEOUT_SEC, MAX_ACTION_TIMEOUT_SEC) as u64)
            * 1000
    }

    pub fn zoom_factor(&self) -> f64 {
        (self.default_zoom.clamp(MIN_ZOOM_PERCENT, MAX_ZOOM_PERCENT) as f64) / 100.0
    }

    pub fn parsed_proxy_url(&self) -> Option<Url> {
        let trimmed = self.proxy_url.trim();
        if trimmed.is_empty() {
            return None;
        }
        let parsed = Url::parse(trimmed).ok()?;
        match parsed.scheme() {
            "http" | "https" | "socks5" | "socks5h" => Some(parsed),
            _ => None,
        }
    }

    /// 校验自动化目标 URL 是否触碰局域网限制或域名黑名单。
    pub fn validate_automation_url(&self, raw_url: &str) -> Result<(), String> {
        let parsed = Url::parse(raw_url).map_err(|e| format!("无效的目标地址：{e}"))?;
        let Some(host_raw) = parsed.host_str() else {
            return Ok(());
        };
        let host = host_raw
            .trim()
            .trim_start_matches('[')
            .trim_end_matches(']')
            .trim_end_matches('.')
            .to_ascii_lowercase();
        if host.is_empty() {
            return Ok(());
        }

        if !self.allow_local_network && is_local_or_private_host(&host) {
            return Err(format!(
                "安全策略已禁止自动化访问本机或局域网地址：{host}（可在「设置 → 浏览器与自动化」中放行）"
            ));
        }

        for rule in &self.blocked_domains {
            if domain_matches(&host, rule) {
                return Err(format!(
                    "安全策略已阻止自动化访问域名：{host}（命中规则 {rule}）"
                ));
            }
        }
        Ok(())
    }
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct BrowserDataInfo {
    pub data_dir: String,
    pub data_size_bytes: u64,
}

pub struct BrowserSettingsStore {
    inner: RwLock<BrowserSettings>,
}

impl BrowserSettingsStore {
    pub fn new() -> Self {
        Self {
            inner: RwLock::new(BrowserSettings::default()),
        }
    }

    pub fn get(&self) -> BrowserSettings {
        self.inner
            .read()
            .unwrap_or_else(|e| e.into_inner())
            .clone()
    }

    pub fn replace(&self, mut next: BrowserSettings) -> BrowserSettings {
        next.sanitize();
        *self.inner.write().unwrap_or_else(|e| e.into_inner()) = next.clone();
        next
    }
}

pub fn normalize_domain_rule(raw: &str) -> Option<String> {
    let mut s = raw.trim().to_ascii_lowercase();
    if s.is_empty() {
        return None;
    }
    if let Some(idx) = s.find("://") {
        s = s[idx + 3..].to_string();
    }
    if let Some(idx) = s.find('/') {
        s.truncate(idx);
    }
    if let Some(idx) = s.find('?') {
        s.truncate(idx);
    }
    if let Some(idx) = s.find('#') {
        s.truncate(idx);
    }
    if !s.starts_with('[') {
        if let Some(idx) = s.rfind(':') {
            if s[idx + 1..].chars().all(|c| c.is_ascii_digit()) {
                s.truncate(idx);
            }
        }
    }
    let wildcard = s.starts_with("*.");
    let stripped = s
        .trim_start_matches("*.")
        .trim_start_matches('.')
        .trim_end_matches('.')
        .trim();
    if stripped.is_empty() || stripped.contains(char::is_whitespace) {
        return None;
    }
    // 规则与 url crate 解析出的主机名保持同一编码口径（IDN 统一为 punycode）。
    let normalized = match url::Host::parse(stripped) {
        Ok(url::Host::Domain(domain)) => domain,
        _ => stripped.to_string(),
    };
    if wildcard {
        Some(format!("*.{normalized}"))
    } else {
        Some(normalized)
    }
}

fn domain_matches(host: &str, rule: &str) -> bool {
    let suffix = rule.trim_start_matches("*.").trim_start_matches('.');
    if suffix.is_empty() {
        return false;
    }
    host == suffix || host.ends_with(&format!(".{suffix}"))
}

fn is_local_or_private_host(host: &str) -> bool {
    if host == "localhost"
        || host.ends_with(".localhost")
        || host.ends_with(".local")
        || host == "0.0.0.0"
    {
        return true;
    }
    if let Ok(ip) = host.parse::<IpAddr>() {
        return match ip {
            IpAddr::V4(v4) => is_private_v4(v4),
            IpAddr::V6(v6) => is_private_v6(v6),
        };
    }
    false
}

fn is_private_v4(ip: Ipv4Addr) -> bool {
    ip.is_loopback()
        || ip.is_private()
        || ip.is_link_local()
        || ip.is_unspecified()
        || ip.is_broadcast()
        || (ip.octets()[0] == 100 && (ip.octets()[1] & 0b1100_0000) == 0b0100_0000)
}

fn is_private_v6(ip: Ipv6Addr) -> bool {
    if let Some(v4) = ip.to_ipv4_mapped() {
        return is_private_v4(v4);
    }
    let seg0 = ip.segments()[0];
    ip.is_loopback()
        || ip.is_unspecified()
        || (seg0 & 0xfe00) == 0xfc00
        || (seg0 & 0xffc0) == 0xfe80
}

/// 解析内置 WebView2 会话与缓存目录（优先定位 EBWebView，否则退回应用本地数据目录）。
pub fn resolve_webview_data_dir(app: &AppHandle, fallback_user_data_dir: &Path) -> PathBuf {
    if let Ok(local_dir) = app.path().app_local_data_dir() {
        let eb = local_dir.join("EBWebView");
        if eb.exists() {
            return eb;
        }
        if local_dir.exists() {
            return local_dir;
        }
    }
    let fallback_eb = fallback_user_data_dir.join("EBWebView");
    if fallback_eb.exists() {
        fallback_eb
    } else {
        fallback_user_data_dir.to_path_buf()
    }
}

pub fn compute_dir_size(root: &Path) -> u64 {
    if !root.exists() {
        return 0;
    }
    let mut total: u64 = 0;
    let mut stack = vec![root.to_path_buf()];
    let mut visited = 0usize;
    while let Some(dir) = stack.pop() {
        let Ok(entries) = std::fs::read_dir(&dir) else {
            continue;
        };
        for entry in entries.flatten() {
            visited += 1;
            if visited > 50_000 {
                return total;
            }
            let Ok(meta) = entry.metadata() else {
                continue;
            };
            if meta.is_dir() {
                stack.push(entry.path());
            } else {
                total = total.saturating_add(meta.len());
            }
        }
    }
    total
}

#[cfg(test)]
mod tests {
    use super::*;

    fn mk_url(scheme: &str, host_and_path: &str) -> String {
        format!("{scheme}://{host_and_path}")
    }

    #[test]
    fn validates_local_network_and_blocked_domains() {
        let mut s = BrowserSettings::default();
        s.allow_local_network = false;
        s.blocked_domains = vec!["*.bank.invalid".into(), "admin.corp.invalid".into()];
        s.sanitize();

        assert!(s.validate_automation_url(&mk_url("http", "localhost:3000/")).is_err());
        assert!(s.validate_automation_url(&mk_url("http", "127.0.0.1:8080/")).is_err());
        assert!(s.validate_automation_url(&mk_url("http", "192.168.1.10/")).is_err());
        assert!(s.validate_automation_url(&mk_url("https", "pay.bank.invalid/login")).is_err());
        assert!(s.validate_automation_url(&mk_url("https", "bank.invalid/")).is_err());
        assert!(s.validate_automation_url(&mk_url("https", "admin.corp.invalid/")).is_err());
        assert!(s.validate_automation_url(&mk_url("https", "docs.corp.invalid/")).is_ok());
    }

    #[test]
    fn blocks_equivalent_host_spellings() {
        let mut s = BrowserSettings::default();
        s.allow_local_network = false;
        s.blocked_domains = vec!["*.bank.invalid".into(), "admin.corp.invalid".into(), "例え.jp".into()];
        s.sanitize();

        // 主机名末尾点、大写与端口都不能绕过
        assert!(s.validate_automation_url(&mk_url("https", "BANK.invalid.:8443/login")).is_err());
        assert!(s.validate_automation_url(&mk_url("http", "localhost.:3000/")).is_err());
        assert!(s.validate_automation_url(&mk_url("http", "2130706433/")).is_err(), "十进制 IP 等同于 127.0.0.1");
        assert!(s.validate_automation_url(&mk_url("http", "[::ffff:127.0.0.1]/")).is_err());
        assert!(s.validate_automation_url(&mk_url("https", "xn--r8jz45g.jp/")).is_err(), "IDN 规则按 punycode 匹配");
        assert!(s.validate_automation_url(&mk_url("https", "docs.example.com/")).is_ok());
    }

    #[test]
    fn normalizes_domain_rules() {
        let sample = format!("  {}://Sub.Domain.Invalid:8443/path ", "https");
        assert_eq!(
            normalize_domain_rule(&sample),
            Some("sub.domain.invalid".to_string())
        );
        assert_eq!(
            normalize_domain_rule("*.Internal.Invalid/"),
            Some("*.internal.invalid".to_string())
        );
        assert_eq!(
            normalize_domain_rule("Bank.Invalid./login?next=1"),
            Some("bank.invalid".to_string())
        );
        assert_eq!(
            normalize_domain_rule("例え.jp"),
            Some("xn--r8jz45g.jp".to_string())
        );
    }
}
