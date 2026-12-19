package com.summit.dp.workflow.infrastructure.acp;

import com.summit.dp.acp.application.AcpHealthProber;
import com.summit.dp.acp.domain.AcpPeer;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * 外部 ACP Peer 健康探活：统一以 {@code GET /sessions?page=1&pageSize=1} 是否 2xx 作为在线判据，
 * 与创建会话、发起轮次等其它出站请求共用同一套 URL 构造与超时约束。
 */
@Component
public class HttpAcpProber implements AcpHealthProber {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(4);
    private static final String PROBE_QUERY = "?page=1&pageSize=1";

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .build();

    @Override
    public String probe(AcpPeer peer) {
        try {
            URI uri = URI.create(AcpHttpEndpoints.uri(peer, "sessions") + PROBE_QUERY);
            HttpRequest request = AcpHttpEndpoints.request(peer, uri)
                    .timeout(PROBE_TIMEOUT)
                    .GET()
                    .build();
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            return response.statusCode() >= 200 && response.statusCode() < 300
                    ? null : "HTTP " + response.statusCode();
        } catch (Exception e) {
            return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        }
    }
}
