package com.summit.dp.workflow.infrastructure.acp;

import com.summit.dp.acp.domain.AcpPeer;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

/**
 * ACP 出站 HTTP 的公共构造：URL 拼接与路径段编码、Bearer 头注入、非 2xx 响应的统一失败口径。
 */
final class AcpHttpEndpoints {

    private static final int MAX_ERROR_BODY_LENGTH = 200;

    private AcpHttpEndpoints() {
    }

    /** 拼接基址与已编码的路径段：{@code baseUrl} 末尾斜杠已由领域层归一。 */
    static URI uri(AcpPeer peer, String... pathSegments) {
        StringBuilder url = new StringBuilder(AcpPeer.normalizeBaseUrl(peer.getBaseUrl()));
        for (String segment : pathSegments) {
            url.append('/').append(encodeSegment(segment));
        }
        return URI.create(url.toString());
    }

    /** 编码单个路径段，避免会话标识或交互标识里的保留字符破坏 URL。 */
    static String encodeSegment(String raw) {
        return URLEncoder.encode(raw == null ? "" : raw, StandardCharsets.UTF_8).replace("+", "%20");
    }

    static HttpRequest.Builder request(AcpPeer peer, URI uri) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri);
        String token = peer.getAuthToken();
        if (token != null && !token.isBlank()) {
            builder.header("Authorization", "Bearer " + token.trim());
        }
        return builder;
    }

    /** 非 2xx 即失败；错误文案保留动作、状态码与响应体摘要，不做静默降级。 */
    static void requireSuccess(String action, HttpResponse<String> response) {
        int statusCode = response.statusCode();
        if (statusCode < 200 || statusCode >= 300) {
            throw new AcpHttpStatusException(action, statusCode, response.body());
        }
    }

    static void requireSuccess(String action, int statusCode) {
        if (statusCode < 200 || statusCode >= 300) {
            throw new AcpHttpStatusException(action, statusCode, null);
        }
    }

    /** ACP 出站 HTTP 返回非 2xx：携带状态码供调用方区分协议性失败（如 404 会话失效）。 */
    static final class AcpHttpStatusException extends RuntimeException {

        private final int statusCode;

        AcpHttpStatusException(String action, int statusCode, String body) {
            super(buildMessage(action, statusCode, body));
            this.statusCode = statusCode;
        }

        int statusCode() {
            return statusCode;
        }

        private static String buildMessage(String action, int statusCode, String body) {
            String summary = body == null ? "" : body.replaceAll("\\s+", " ").trim();
            if (summary.length() > MAX_ERROR_BODY_LENGTH) {
                summary = summary.substring(0, MAX_ERROR_BODY_LENGTH) + "...";
            }
            return summary.isEmpty()
                    ? action + " 失败: HTTP " + statusCode
                    : action + " 失败: HTTP " + statusCode + ": " + summary;
        }
    }
}
