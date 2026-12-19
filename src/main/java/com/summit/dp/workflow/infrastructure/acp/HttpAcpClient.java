package com.summit.dp.workflow.infrastructure.acp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.acp.application.AcpHealthProber;
import com.summit.dp.acp.application.AcpPeerRegistryService;
import com.summit.dp.acp.domain.AcpPeer;
import com.summit.dp.workflow.application.acp.AcpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * 基于 Java 21 {@link HttpClient} 的 ACP HTTP + SSE 客户端实现。
 *
 * <p>同时实现 {@link AcpHealthProber}：空闲期走轻量 HTTP 探活，执行期在消费远端
 * {@code /sessions/{id}/events} SSE 流时持续回调 {@link AcpPeerRegistryService#markAlive}
 * 复用连接心跳，零额外依赖。</p>
 */
@Slf4j
@Component
public class HttpAcpClient implements AcpClient, AcpHealthProber {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(4);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration STREAM_TIMEOUT = Duration.ofMinutes(10);

    private final ObjectMapper objectMapper;
    private final AcpPeerRegistryService registry;
    private final HttpClient httpClient;

    public HttpAcpClient(ObjectMapper objectMapper, AcpPeerRegistryService registry) {
        this.objectMapper = objectMapper;
        this.registry = registry;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
    }

    @Override
    public String probe(AcpPeer peer) {
        if (peer == null || peer.getBaseUrl() == null || peer.getBaseUrl().isBlank()) {
            return "未配置 baseUrl";
        }
        // 依次探测 /acp/peers/health 与 /sessions?page=1&pageSize=1，兼容任意 ACP 同构服务端。
        String healthErr = probeEndpoint(peer, "/acp/peers/health");
        if (healthErr == null) {
            return null;
        }
        String sessionsErr = probeEndpoint(peer, "/sessions?page=1&pageSize=1");
        return sessionsErr == null ? null : healthErr;
    }

    private String probeEndpoint(AcpPeer peer, String path) {
        try {
            HttpRequest request = requestBuilder(peer, path)
                    .timeout(PROBE_TIMEOUT)
                    .GET()
                    .build();
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return null;
            }
            return "HTTP " + response.statusCode();
        } catch (Exception e) {
            return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        }
    }

    @Override
    public String createSession(AcpPeer peer, String cwd, String name) {
        try {
            Map<String, Object> body = Map.of(
                    "cwd", cwd == null ? "" : cwd,
                    "name", name == null ? "LingXi 外部委派" : name
            );
            JsonNode root = postJson(peer, "/sessions", body);
            JsonNode data = unwrapData(root);
            String sessionId = textOf(data, "sessionId");
            if (sessionId.isEmpty()) {
                sessionId = textOf(data, "id");
            }
            if (sessionId.isEmpty()) {
                throw new IllegalStateException("远端创建会话未返回 sessionId");
            }
            registry.markAlive(peer.getPeerKey());
            return sessionId;
        } catch (Exception e) {
            registry.markFailure(peer.getPeerKey(), e.getMessage());
            throw new IllegalStateException("远端创建会话失败: " + e.getMessage(), e);
        }
    }

    @Override
    public PromptOutcome promptAndStream(AcpPeer peer,
                                         String remoteSessionId,
                                         String promptText,
                                         Consumer<RemoteEvent> onEvent) {
        String peerKey = peer.getPeerKey();
        registry.onStreamOpened(peerKey);
        StringBuilder output = new StringBuilder();
        AtomicReference<String> stopReason = new AtomicReference<>("end_turn");
        AtomicReference<String> errorMessage = new AtomicReference<>(null);
        AtomicInteger interactionCount = new AtomicInteger(0);
        CountDownLatch streamReady = new CountDownLatch(1);
        CountDownLatch turnDone = new CountDownLatch(1);

        CompletableFuture<Void> sseTask = CompletableFuture.runAsync(() -> {
            try {
                HttpRequest sseReq = requestBuilder(peer, "/sessions/" + remoteSessionId + "/events")
                        .header("Accept", "text/event-stream")
                        .timeout(STREAM_TIMEOUT)
                        .GET()
                        .build();
                HttpResponse<InputStream> response = httpClient.send(sseReq, HttpResponse.BodyHandlers.ofInputStream());
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    errorMessage.set("远端事件流连接失败: HTTP " + response.statusCode());
                    stopReason.set("error");
                    streamReady.countDown();
                    turnDone.countDown();
                    return;
                }
                registry.markAlive(peerKey);
                streamReady.countDown();

                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                    String line;
                    StringBuilder dataBuf = new StringBuilder();
                    while ((line = reader.readLine()) != null) {
                        if (line.startsWith(":")) {
                            // SSE 注释心跳直接刷新存活态。
                            registry.markAlive(peerKey);
                            continue;
                        }
                        if (line.startsWith("data:")) {
                            if (!dataBuf.isEmpty()) {
                                dataBuf.append('\n');
                            }
                            dataBuf.append(line.substring(5).trim());
                            continue;
                        }
                        if (line.isEmpty() && !dataBuf.isEmpty()) {
                            String payload = dataBuf.toString();
                            dataBuf.setLength(0);
                            registry.markAlive(peerKey);
                            if (handleSsePayload(payload, output, stopReason, errorMessage, interactionCount, onEvent)) {
                                break;
                            }
                        }
                    }
                }
            } catch (Exception e) {
                if (turnDone.getCount() > 0) {
                    errorMessage.compareAndSet(null, e.getMessage());
                    stopReason.set("error");
                }
            } finally {
                streamReady.countDown();
                turnDone.countDown();
                registry.onStreamClosed(peerKey);
            }
        });

        try {
            streamReady.await(5, TimeUnit.SECONDS);
            if ("error".equals(stopReason.get())) {
                registry.markFailure(peerKey, errorMessage.get());
                return new PromptOutcome(remoteSessionId, "error", output.toString(), errorMessage.get(),
                        interactionCount.get());
            }
            Map<String, Object> promptBody = Map.of(
                    "commandId", "lx-ext-" + UUID.randomUUID(),
                    "prompt", List.of(Map.of("type", "text", "text", promptText))
            );
            postJson(peer, "/sessions/" + remoteSessionId + "/prompt", promptBody);
            registry.markAlive(peerKey);

            boolean finished = turnDone.await(STREAM_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                sseTask.cancel(true);
                return new PromptOutcome(remoteSessionId, "error", output.toString(),
                        "等待外部 Agent 完成超时", interactionCount.get());
            }
            return new PromptOutcome(remoteSessionId, stopReason.get(), output.toString(),
                    errorMessage.get(), interactionCount.get());
        } catch (Exception e) {
            sseTask.cancel(true);
            registry.markFailure(peerKey, e.getMessage());
            return new PromptOutcome(remoteSessionId, "error", output.toString(),
                    e.getMessage(), interactionCount.get());
        }
    }

    @Override
    public void respondInteraction(AcpPeer peer, String remoteSessionId, String interactionId,
                                   String action, String text) {
        try {
            Map<String, Object> body = Map.of(
                    "commandId", "lx-int-" + UUID.randomUUID(),
                    "action", action == null ? "approve" : action,
                    "text", text == null ? "" : text
            );
            postJson(peer, "/sessions/" + remoteSessionId + "/interactions/" + interactionId, body);
            registry.markAlive(peer.getPeerKey());
        } catch (Exception e) {
            throw new IllegalStateException("转发远端交互决策失败: " + e.getMessage(), e);
        }
    }

    @Override
    public void cancelSession(AcpPeer peer, String remoteSessionId) {
        try {
            postJson(peer, "/sessions/" + remoteSessionId + "/cancel", Map.of());
        } catch (Exception e) {
            log.warn("取消远端会话失败: peerKey={}, remoteSessionId={}", peer.getPeerKey(), remoteSessionId, e);
        }
    }

    private boolean handleSsePayload(String payload,
                                     StringBuilder output,
                                     AtomicReference<String> stopReason,
                                     AtomicReference<String> errorMessage,
                                     AtomicInteger interactionCount,
                                     Consumer<RemoteEvent> onEvent) {
        try {
            JsonNode envelope = objectMapper.readTree(payload);
            JsonNode eventNode = envelope.has("event") ? envelope.get("event") : envelope;
            String type = textOf(eventNode, "type");
            if (type.isEmpty()) {
                return false;
            }
            RemoteEvent event = new RemoteEvent(
                    type,
                    textOf(eventNode, "text"),
                    textOf(eventNode, "name"),
                    textOf(eventNode, "status"),
                    textOf(eventNode, "interactionId"),
                    textOf(eventNode, "title"),
                    textOf(eventNode, "stopReason"),
                    textOf(eventNode, "errorMessage")
            );
            if (onEvent != null) {
                onEvent.accept(event);
            }
            if ("agent_message_chunk".equals(type) && !event.text().isEmpty()) {
                output.append(event.text());
            } else if ("permission_request".equals(type) || "elicitation_request".equals(type)) {
                interactionCount.incrementAndGet();
            } else if ("turn_completed".equals(type)) {
                stopReason.set(event.stopReason().isEmpty() ? "end_turn" : event.stopReason());
                if (!event.errorMessage().isEmpty()) {
                    errorMessage.set(event.errorMessage());
                }
                return true;
            }
        } catch (Exception e) {
            log.debug("忽略无法解析的远端 SSE 帧: {}", payload, e);
        }
        return false;
    }

    private JsonNode postJson(AcpPeer peer, String path, Object body) throws Exception {
        String json = objectMapper.writeValueAsString(body);
        HttpRequest request = requestBuilder(peer, path)
                .header("Content-Type", "application/json")
                .timeout(REQUEST_TIMEOUT)
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("HTTP " + response.statusCode() + ": " + response.body());
        }
        return response.body() == null || response.body().isBlank()
                ? objectMapper.createObjectNode()
                : objectMapper.readTree(response.body());
    }

    private HttpRequest.Builder requestBuilder(AcpPeer peer, String path) {
        String url = AcpPeer.normalizeBaseUrl(peer.getBaseUrl()) + path;
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url));
        if (peer.getAuthToken() != null && !peer.getAuthToken().isBlank()) {
            builder.header("Authorization", "Bearer " + peer.getAuthToken().trim());
        }
        return builder;
    }

    private static JsonNode unwrapData(JsonNode root) {
        if (root != null && root.has("data") && !root.get("data").isNull()) {
            return root.get("data");
        }
        return root;
    }

    private static String textOf(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return "";
        }
        return node.get(field).asText("");
    }
}
