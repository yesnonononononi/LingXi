package com.summit.dp.user_configs.domain.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 网址收藏条目：右侧栏网页面板里收藏的地址（对应 {@code settings.json} 的 {@code browser.collectUrls}）。
 *
 * <p>列表语义是「整表覆盖」：前端每次收藏/取消收藏都算出完整列表提交，后端不做增量合并 ——
 * 增量协议要多一份「删第几条」的寻址规则，而列表本来就小。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class CollectUrl {

    /** 收藏的网址，只接受 http/https 绝对地址。 */
    private String url;
    /** 展示标题；为空时取主机名，见 {@link #resolveTitle(String, String)}。 */
    private String title;
    /** 站点图标地址（可为 data URL）；空表示没有图标。 */
    private String favicon;
    /** 收藏时间（epoch 毫秒）；只作展示，不参与排序。 */
    private Long createdAt;

    /**
     * 归一化列表：剔除空地址与非 http/https 条目、按 url 去重（保留先出现的一条）、补齐标题回退。
     *
     * <p>读取侧与写入侧共用这一份规则，避免「写得进去、读出来又变样」。</p>
     */
    public static List<CollectUrl> sanitize(List<CollectUrl> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<String> seen = new LinkedHashSet<>();
        List<CollectUrl> cleaned = new ArrayList<>();
        for (CollectUrl item : raw) {
            if (item == null) {
                continue;
            }
            String url = trimToEmpty(item.getUrl());
            if (!isSupportedUrl(url) || !seen.add(url)) {
                continue;
            }
            cleaned.add(CollectUrl.builder()
                    .url(url)
                    .title(resolveTitle(url, item.getTitle()))
                    .favicon(blankToNull(item.getFavicon()))
                    .createdAt(item.getCreatedAt())
                    .build());
        }
        return cleaned;
    }

    /** 只接受 http/https 绝对地址：其它协议（{@code javascript:}/{@code file:} 等）在面板里本就打不开。 */
    public static boolean isSupportedUrl(String url) {
        String trimmed = trimToEmpty(url);
        if (trimmed.isEmpty()) {
            return false;
        }
        try {
            URI uri = new URI(trimmed);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                return false;
            }
            String host = uri.getHost();
            return host != null && !host.isBlank();
        } catch (URISyntaxException invalid) {
            return false;
        }
    }

    /** 标题缺失时回退到主机名：列表里只显示一串地址，比显示站点名难认得多。 */
    public static String resolveTitle(String url, String title) {
        String trimmed = trimToEmpty(title);
        if (!trimmed.isEmpty()) {
            return trimmed;
        }
        try {
            URI uri = new URI(url);
            String host = uri.getHost();
            if (host == null || host.isBlank()) {
                return url;
            }
            // 与前端 new URL(url).host 同口径：显式带端口时一并展示，localhost:5173 比 localhost 好认。
            return uri.getPort() > 0 ? host + ":" + uri.getPort() : host;
        } catch (URISyntaxException invalid) {
            return url;
        }
    }

    private static String trimToEmpty(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static String blankToNull(String raw) {
        String trimmed = trimToEmpty(raw);
        return trimmed.isEmpty() ? null : trimmed;
    }
}
