package com.summit.lx.user_configs.domain.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 内置浏览器与自动化设置值对象（对应 {@code settings.json} 的 {@code browser} 分组）。
 *
 * <p>部分更新时字段可为 {@code null}（表示保持原值）；读取侧经 {@link #resolved(BrowserSettings)}
 * 归一后保证全部字段非空且合法，供前端与 Tauri 桌面壳共享单一真源。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class BrowserSettings {

    public static final boolean DEFAULT_AUTO_OPEN_PANEL = true;
    public static final boolean DEFAULT_SHOW_AGENT_HUD = true;
    public static final int DEFAULT_ACTION_TIMEOUT_SEC = 15;
    public static final int MIN_ACTION_TIMEOUT_SEC = 3;
    public static final int MAX_ACTION_TIMEOUT_SEC = 120;
    public static final boolean DEFAULT_ALLOW_LOCAL_NETWORK = true;
    public static final boolean DEFAULT_CONFIRM_SENSITIVE_ACTIONS = false;
    public static final String DEFAULT_SEARCH_ENGINE = "bing";
    public static final String DEFAULT_NEW_WINDOW_BEHAVIOR = "tab";
    public static final int DEFAULT_ZOOM_PERCENT = 100;
    public static final int MIN_ZOOM_PERCENT = 50;
    public static final int MAX_ZOOM_PERCENT = 200;
    public static final boolean DEFAULT_ALLOW_DEVTOOLS = true;

    private static final Set<String> ALLOWED_SEARCH_ENGINES =
            Set.of("bing", "google", "baidu", "duckduckgo", "custom");
    private static final Set<String> ALLOWED_NEW_WINDOW_BEHAVIORS =
            Set.of("tab", "external");
    private static final Set<String> ALLOWED_PROXY_SCHEMES =
            Set.of("http://", "https://", "socks5://", "socks5h://");

    /** 首次调用内置浏览器 MCP 工具时自动展开右侧预览面板。 */
    private Boolean autoOpenPanel;
    /** Agent 操控期间是否在页面内显示虚拟光标与状态胶囊。 */
    private Boolean showAgentHud;
    /** 导航加载 / 等待 / 脚本执行的默认超时（秒，3–120）。 */
    private Integer actionTimeoutSec;
    /** 是否允许自动化访问本机回环与局域网地址。 */
    private Boolean allowLocalNetwork;
    /** 禁止自动化访问的域名规则（支持精确域名与 *. 前缀通配符）。 */
    private List<String> blockedDomains;
    /** 高风险操作（密码框填值、表单提交、页面脚本执行）是否拦截并要求人工确认。 */
    private Boolean confirmSensitiveActions;
    /** 地址栏关键词默认搜索引擎：bing | google | baidu | duckduckgo | custom。 */
    private String searchEngine;
    /** 自定义搜索引擎模板（含 {q} 占位符）。 */
    private String customSearchUrl;
    /** 网页打开新窗口的方式：tab | external。 */
    private String newWindowBehavior;
    /** 内嵌页面默认缩放百分比（50–200）。 */
    private Integer defaultZoom;
    /** 是否允许在内嵌网页中打开开发者工具。 */
    private Boolean allowDevtools;
    /** 独立代理地址（留空表示跟随系统代理）。 */
    private String proxyUrl;

    public static BrowserSettings defaults() {
        return BrowserSettings.builder()
                .autoOpenPanel(DEFAULT_AUTO_OPEN_PANEL)
                .showAgentHud(DEFAULT_SHOW_AGENT_HUD)
                .actionTimeoutSec(DEFAULT_ACTION_TIMEOUT_SEC)
                .allowLocalNetwork(DEFAULT_ALLOW_LOCAL_NETWORK)
                .blockedDomains(List.of())
                .confirmSensitiveActions(DEFAULT_CONFIRM_SENSITIVE_ACTIONS)
                .searchEngine(DEFAULT_SEARCH_ENGINE)
                .customSearchUrl("")
                .newWindowBehavior(DEFAULT_NEW_WINDOW_BEHAVIOR)
                .defaultZoom(DEFAULT_ZOOM_PERCENT)
                .allowDevtools(DEFAULT_ALLOW_DEVTOOLS)
                .proxyUrl("")
                .build();
    }

    /** 读取侧归一：将缺失字段回落到默认值并对数值、枚举、域名规则做清洗。 */
    public static BrowserSettings resolved(BrowserSettings raw) {
        if (raw == null) {
            return defaults();
        }
        return BrowserSettings.builder()
                .autoOpenPanel(raw.autoOpenPanel == null ? DEFAULT_AUTO_OPEN_PANEL : raw.autoOpenPanel)
                .showAgentHud(raw.showAgentHud == null ? DEFAULT_SHOW_AGENT_HUD : raw.showAgentHud)
                .actionTimeoutSec(clamp(
                        raw.actionTimeoutSec == null ? DEFAULT_ACTION_TIMEOUT_SEC : raw.actionTimeoutSec,
                        MIN_ACTION_TIMEOUT_SEC,
                        MAX_ACTION_TIMEOUT_SEC))
                .allowLocalNetwork(raw.allowLocalNetwork == null ? DEFAULT_ALLOW_LOCAL_NETWORK : raw.allowLocalNetwork)
                .blockedDomains(sanitizeBlockedDomains(raw.blockedDomains))
                .confirmSensitiveActions(raw.confirmSensitiveActions == null
                        ? DEFAULT_CONFIRM_SENSITIVE_ACTIONS : raw.confirmSensitiveActions)
                .searchEngine(normalizeSearchEngine(raw.searchEngine))
                .customSearchUrl(raw.customSearchUrl == null ? "" : raw.customSearchUrl.trim())
                .newWindowBehavior(normalizeNewWindowBehavior(raw.newWindowBehavior))
                .defaultZoom(clamp(
                        raw.defaultZoom == null ? DEFAULT_ZOOM_PERCENT : raw.defaultZoom,
                        MIN_ZOOM_PERCENT,
                        MAX_ZOOM_PERCENT))
                .allowDevtools(raw.allowDevtools == null ? DEFAULT_ALLOW_DEVTOOLS : raw.allowDevtools)
                .proxyUrl(raw.proxyUrl == null ? "" : raw.proxyUrl.trim())
                .build();
    }

    /** 将局部 patch 合并到当前配置上：仅非 null 字段生效，未传字段保持原值。 */
    public static BrowserSettings mergePatch(BrowserSettings current, BrowserSettings patch) {
        BrowserSettings base = resolved(current);
        if (patch == null) {
            return base;
        }
        return resolved(BrowserSettings.builder()
                .autoOpenPanel(patch.autoOpenPanel != null ? patch.autoOpenPanel : base.autoOpenPanel)
                .showAgentHud(patch.showAgentHud != null ? patch.showAgentHud : base.showAgentHud)
                .actionTimeoutSec(patch.actionTimeoutSec != null ? patch.actionTimeoutSec : base.actionTimeoutSec)
                .allowLocalNetwork(patch.allowLocalNetwork != null ? patch.allowLocalNetwork : base.allowLocalNetwork)
                .blockedDomains(patch.blockedDomains != null ? patch.blockedDomains : base.blockedDomains)
                .confirmSensitiveActions(patch.confirmSensitiveActions != null
                        ? patch.confirmSensitiveActions : base.confirmSensitiveActions)
                .searchEngine(patch.searchEngine != null ? patch.searchEngine : base.searchEngine)
                .customSearchUrl(patch.customSearchUrl != null ? patch.customSearchUrl : base.customSearchUrl)
                .newWindowBehavior(patch.newWindowBehavior != null ? patch.newWindowBehavior : base.newWindowBehavior)
                .defaultZoom(patch.defaultZoom != null ? patch.defaultZoom : base.defaultZoom)
                .allowDevtools(patch.allowDevtools != null ? patch.allowDevtools : base.allowDevtools)
                .proxyUrl(patch.proxyUrl != null ? patch.proxyUrl : base.proxyUrl)
                .build());
    }

    /** 代理地址是否可用：留空表示跟随系统代理，非空时前缀必须在支持的协议内。 */
    public static boolean isValidProxyUrl(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) {
            return true;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        for (String scheme : ALLOWED_PROXY_SCHEMES) {
            if (lower.startsWith(scheme) && lower.length() > scheme.length()) {
                return true;
            }
        }
        return false;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static String normalizeSearchEngine(String raw) {
        if (raw == null) {
            return DEFAULT_SEARCH_ENGINE;
        }
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        return ALLOWED_SEARCH_ENGINES.contains(lower) ? lower : DEFAULT_SEARCH_ENGINE;
    }

    private static String normalizeNewWindowBehavior(String raw) {
        if (raw == null) {
            return DEFAULT_NEW_WINDOW_BEHAVIOR;
        }
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        return ALLOWED_NEW_WINDOW_BEHAVIORS.contains(lower) ? lower : DEFAULT_NEW_WINDOW_BEHAVIOR;
    }

    private static List<String> sanitizeBlockedDomains(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<String> dedup = new LinkedHashSet<>();
        for (String item : raw) {
            String normalized = normalizeDomainRule(item);
            if (!normalized.isEmpty()) {
                dedup.add(normalized);
            }
        }
        return new ArrayList<>(dedup);
    }

    public static String normalizeDomainRule(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) {
            return "";
        }
        int schemeIdx = s.indexOf("://");
        if (schemeIdx >= 0) {
            s = s.substring(schemeIdx + 3);
        }
        int slashIdx = s.indexOf('/');
        if (slashIdx >= 0) {
            s = s.substring(0, slashIdx);
        }
        int queryIdx = s.indexOf('?');
        if (queryIdx >= 0) {
            s = s.substring(0, queryIdx);
        }
        int hashIdx = s.indexOf('#');
        if (hashIdx >= 0) {
            s = s.substring(0, hashIdx);
        }
        // 端口只在非 IPv6 字面量（'[' 开头）时裁剪，且冒号后必须全为数字。
        if (!s.startsWith("[")) {
            int portIdx = s.lastIndexOf(':');
            if (portIdx > 0 && s.substring(portIdx + 1).chars().allMatch(Character::isDigit)) {
                s = s.substring(0, portIdx);
            }
        }
        while (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.startsWith(".")) {
            String suffix = s.replaceFirst("^\\.+", "");
            return suffix.isEmpty() ? "" : "*." + suffix;
        }
        return s;
    }
}
