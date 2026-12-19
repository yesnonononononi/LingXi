package com.summit.dp.workflow.infrastructure.acp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.acp.application.AcpPeerHealthReporter;
import com.summit.dp.acp.contract.AcpEvent;
import com.summit.dp.acp.contract.AcpRequests;
import com.summit.dp.acp.contract.ContentBlock;
import com.summit.dp.acp.contract.SessionSnapshot;
import com.summit.dp.acp.contract.StreamEnvelope;
import com.summit.dp.acp.domain.AcpPeer;
import com.summit.dp.workflow.application.acp.AcpClient;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import sse.SseEventReader;
import sse.SseFrame;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 基于 Java 21 {@link HttpClient} 的 ACP 出站客户端：创建远端会话、发起轮次并消费
 * {@code GET /sessions/{id}/events} 事件流，回传交互决策与取消。
 *
 * <p>协议与 {@code acp.api.AcpSessionController} 同构：响应体是 {@code Result<T>}（取 {@code data}），
 * 事件流帧的 {@code event: envelope} 载荷是 {@link StreamEnvelope}，{@code READY} 与
 * {@code HEARTBEAT} 帧只表示连接存活。帧解析复用框架 {@code sse.SseEventReader}。</p>
 *
 * <p>流消费跑在虚拟线程上，不占用公共 ForkJoinPool；取消与超时都会关闭事件流本身，
 * 让阻塞读立即返回，保证活跃流计数与连接都能释放。</p>
 */
@Slf4j
@Component
public class HttpAcpClient implements AcpClient {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration STREAM_READY_TIMEOUT = Duration.ofSeconds(5);
    private static final String DEFAULT_SESSION_NAME = "LingXi 外部委派";
    private static final String EVENT_ENVELOPE = "envelope";
    private static final String EVENT_READY = "READY";
    private static final String EVENT_HEARTBEAT = "HEARTBEAT";
    private static final String PROMPT_COMMAND_PREFIX = "lx-ext-";
    private static final String INTERACTION_COMMAND_PREFIX = "lx-int-";
    private static final String DEFAULT_INTERACTION_ACTION = "approve";
    private static final String STOP_REASON_ERROR = "error";
    private static final int STATUS_NOT_FOUND = 404;

    private final ObjectMapper objectMapper;
    private final AcpPeerHealthReporter healthReporter;
    private final Duration streamTimeout;
    private final HttpClient httpClient;
    private final ExecutorService streamExecutor = Executors.newVirtualThreadPerTaskExecutor();

    @Autowired
    public HttpAcpClient(ObjectMapper objectMapper, AcpPeerHealthReporter healthReporter) {
        this(objectMapper, healthReporter, Duration.ofMillis(STREAM_TIMEOUT_MILLIS));
    }

    HttpAcpClient(ObjectMapper objectMapper, AcpPeerHealthReporter healthReporter, Duration streamTimeout) {
        this.objectMapper = objectMapper;
        this.healthReporter = healthReporter;
        this.streamTimeout = streamTimeout;
        this.httpClient = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    }

    @PreDestroy
    public void shutdown() {
        streamExecutor.shutdownNow();
    }

    @Override
    public String createSession(AcpPeer peer, String cwd, String name) {
        AcpRequests.CreateSessionRequest body = new AcpRequests.CreateSessionRequest(
                cwd == null ? "" : cwd,
                name == null || name.isBlank() ? DEFAULT_SESSION_NAME : name,
                null, null, null, null, null);
        try {
            JsonNode payload = payloadOf("创建远端会话", post(peer, body, "创建远端会话", "sessions").body());
            SessionSnapshot snapshot = objectMapper.treeToValue(payload, SessionSnapshot.class);
            if (snapshot.sessionId() == null || snapshot.sessionId().isBlank()) {
                throw new IllegalStateException("创建远端会话 失败: 响应缺少 sessionId");
            }
            healthReporter.markAlive(peer.getPeerKey());
            return snapshot.sessionId();
        } catch (JsonProcessingException e) {
            healthReporter.markFailure(peer.getPeerKey(), e.getMessage());
            throw new IllegalStateException("创建远端会话 失败: 响应解析失败: " + e.getMessage(), e);
        } catch (RuntimeException e) {
            healthReporter.markFailure(peer.getPeerKey(), e.getMessage());
            throw e;
        }
    }

    @Override
    public PromptOutcome promptAndStream(AcpPeer peer,
                                         String remoteSessionId,
                                         String promptText,
                                         Consumer<AcpEvent> onEvent) {
        String peerKey = peer.getPeerKey();
        TurnState state = new TurnState();
        healthReporter.onStreamOpened(peerKey);
        try {
            CompletableFuture<Void> streamTask = CompletableFuture.runAsync(
                    () -> consumeEvents(peer, remoteSessionId, state, onEvent), streamExecutor);
            if (!awaitStreamConnected(state)) {
                abortStream(state, streamTask);
                String reason = state.errorMessage != null ? state.errorMessage : "远端事件流连接超时";
                healthReporter.markFailure(peerKey, reason);
                return state.outcome(remoteSessionId, reason, state.remoteSessionLost);
            }
            return runTurn(peer, remoteSessionId, promptText, state, streamTask);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            healthReporter.markFailure(peerKey, "线程被中断");
            return state.outcome(remoteSessionId, "线程被中断", false);
        } finally {
            healthReporter.onStreamClosed(peerKey);
        }
    }

    @Override
    public void respondInteraction(AcpPeer peer, String remoteSessionId, String interactionId,
                                   String action, String text) {
        AcpRequests.InteractionResponseRequest body = new AcpRequests.InteractionResponseRequest(
                INTERACTION_COMMAND_PREFIX + UUID.randomUUID(),
                action == null ? DEFAULT_INTERACTION_ACTION : action,
                null,
                text == null ? "" : text);
        post(peer, body, "转发远端交互决策", "sessions", remoteSessionId, "interactions", interactionId);
        healthReporter.markAlive(peer.getPeerKey());
    }

    @Override
    public void cancelSession(AcpPeer peer, String remoteSessionId) {
        try {
            post(peer, null, "取消远端会话", "sessions", remoteSessionId, "cancel");
        } catch (RuntimeException e) {
            log.warn("取消远端会话失败: peerKey={}, remoteSessionId={}, error={}",
                    peer.getPeerKey(), remoteSessionId, e.getMessage());
        }
    }

    private PromptOutcome runTurn(AcpPeer peer,
                                  String remoteSessionId,
                                  String promptText,
                                  TurnState state,
                                  CompletableFuture<Void> streamTask) throws InterruptedException {
        AcpRequests.PromptRequest promptRequest = new AcpRequests.PromptRequest(
                List.of(new ContentBlock.TextBlock(promptText)),
                PROMPT_COMMAND_PREFIX + UUID.randomUUID(),
                null);
        try {
            post(peer, promptRequest, "发起远端轮次", "sessions", remoteSessionId, "prompt");
        } catch (AcpHttpEndpoints.AcpHttpStatusException e) {
            abortStream(state, streamTask);
            healthReporter.markFailure(peer.getPeerKey(), e.getMessage());
            return state.outcome(remoteSessionId, e.getMessage(), e.statusCode() == STATUS_NOT_FOUND);
        } catch (RuntimeException e) {
            abortStream(state, streamTask);
            healthReporter.markFailure(peer.getPeerKey(), e.getMessage());
            return state.outcome(remoteSessionId, e.getMessage(), false);
        }
        healthReporter.markAlive(peer.getPeerKey());

        if (!state.turnDone.await(streamTimeout.toMillis(), TimeUnit.MILLISECONDS)) {
            abortStream(state, streamTask);
            cancelSession(peer, remoteSessionId);
            String reason = "等待外部 Agent 完成超时";
            healthReporter.markFailure(peer.getPeerKey(), reason);
            return state.outcome(remoteSessionId, reason, false);
        }
        return state.outcome(remoteSessionId, state.errorMessage, state.remoteSessionLost);
    }

    /** 事件流必须建连成功才算就绪：未就绪就不发 prompt，直接以失败收口。 */
    private boolean awaitStreamConnected(TurnState state) throws InterruptedException {
        boolean ready = state.streamReady.await(STREAM_READY_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        return ready && !STOP_REASON_ERROR.equals(state.stopReason);
    }

    private void consumeEvents(AcpPeer peer, String remoteSessionId, TurnState state, Consumer<AcpEvent> onEvent) {
        try {
            HttpRequest request = AcpHttpEndpoints.request(peer,
                            AcpHttpEndpoints.uri(peer, "sessions", remoteSessionId, "events"))
                    .header("Accept", "text/event-stream")
                    .GET()
                    .build();
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            state.stream = response.body();
            AcpHttpEndpoints.requireSuccess("订阅远端事件流", response.statusCode());
            state.reader = new SseEventReader(new InputStreamReader(state.stream, StandardCharsets.UTF_8));
            healthReporter.markAlive(peer.getPeerKey());
            state.streamReady.countDown();
            readFrames(peer.getPeerKey(), state, onEvent);
        } catch (AcpHttpEndpoints.AcpHttpStatusException e) {
            state.remoteSessionLost = e.statusCode() == STATUS_NOT_FOUND;
            state.fail(e.getMessage());
        } catch (Exception e) {
            state.fail(e.getMessage() != null ? e.getMessage() : e.toString());
        } finally {
            state.streamReady.countDown();
            state.turnDone.countDown();
        }
    }

    private void readFrames(String peerKey, TurnState state, Consumer<AcpEvent> onEvent) throws IOException {
        SseEventReader reader = state.reader;
        try (reader) {
            while (state.turnDone.getCount() > 0) {
                SseFrame frame = reader.next().orElse(null);
                if (frame == null) {
                    return;
                }
                if (frame.heartbeat()) {
                    healthReporter.markAlive(peerKey);
                    continue;
                }
                if (isKeepAliveFrame(frame.event())) {
                    healthReporter.markAlive(peerKey);
                    continue;
                }
                if (!EVENT_ENVELOPE.equals(frame.event())) {
                    log.debug("忽略未知事件名: peerKey={}, event={}", peerKey, frame.event());
                    continue;
                }
                healthReporter.markAlive(peerKey);
                AcpEvent event = decodeEnvelope(peerKey, frame.data());
                if (event == null) {
                    continue;
                }
                if (onEvent != null) {
                    onEvent.accept(event);
                }
                if (handleEvent(state, event)) {
                    return;
                }
            }
        }
    }

    private static boolean isKeepAliveFrame(String eventName) {
        return EVENT_READY.equals(eventName) || EVENT_HEARTBEAT.equals(eventName);
    }

    /** 返回 {@code true} 表示本轮已收到结束信号，停止继续读流。 */
    private boolean handleEvent(TurnState state, AcpEvent event) {
        if (event instanceof AcpEvent.AgentMessageChunk chunk) {
            state.appendOutput(chunk.text());
        } else if (event instanceof AcpEvent.PermissionRequest || event instanceof AcpEvent.ElicitationRequest) {
            state.interactionCount++;
        } else if (event instanceof AcpEvent.TurnCompleted completed) {
            state.complete(completed);
            return true;
        }
        return false;
    }

    /** {@code envelope} 帧载荷即 {@link StreamEnvelope}；解析不了就跳过该帧并留痕。 */
    private AcpEvent decodeEnvelope(String peerKey, String payload) {
        try {
            StreamEnvelope envelope = objectMapper.readValue(payload, StreamEnvelope.class);
            return envelope.event();
        } catch (JsonProcessingException e) {
            log.warn("忽略无法解析的远端事件帧: peerKey={}, error={}", peerKey, e.getMessage());
            return null;
        }
    }

    private HttpResponse<String> post(AcpPeer peer, Object body, String action, String... pathSegments) {
        try {
            HttpRequest.Builder builder = AcpHttpEndpoints.request(peer, AcpHttpEndpoints.uri(peer, pathSegments))
                    .timeout(REQUEST_TIMEOUT);
            if (body == null) {
                builder.POST(HttpRequest.BodyPublishers.noBody());
            } else {
                builder.header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(
                                objectMapper.writeValueAsString(body), StandardCharsets.UTF_8));
            }
            HttpResponse<String> response = httpClient.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            AcpHttpEndpoints.requireSuccess(action, response);
            return response;
        } catch (AcpHttpEndpoints.AcpHttpStatusException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(action + " 失败: 线程被中断", e);
        } catch (Exception e) {
            throw new IllegalStateException(action + " 失败: " + e.getMessage(), e);
        }
    }

    /** 响应体是 {@code Result<T>}：取 {@code data}；缺失即协议不匹配，明确失败不降级。 */
    private JsonNode payloadOf(String action, String responseBody) throws JsonProcessingException {
        JsonNode root = responseBody == null || responseBody.isBlank()
                ? objectMapper.createObjectNode()
                : objectMapper.readTree(responseBody);
        JsonNode data = root.get("data");
        if (data == null || data.isNull()) {
            throw new IllegalStateException(action + " 失败: 响应缺少 data 字段");
        }
        return data;
    }

    /** 关闭事件流底层连接，让另一线程的阻塞读立即失败返回。 */
    private static void abortStream(TurnState state, CompletableFuture<Void> streamTask) {
        closeQuietly(state.reader);
        closeQuietly(state.stream);
        streamTask.cancel(true);
    }

    private static void closeQuietly(Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (IOException e) {
            log.debug("关闭远端事件流失败: {}", e.getMessage());
        }
    }

    /** 一轮远端执行的可变状态：发起线程与流线程通过两个 latch 交接。 */
    private static final class TurnState {

        private final CountDownLatch streamReady = new CountDownLatch(1);
        private final CountDownLatch turnDone = new CountDownLatch(1);
        private final StringBuilder output = new StringBuilder();
        private volatile String stopReason = "end_turn";
        private volatile String errorMessage;
        private volatile boolean remoteSessionLost;
        private volatile InputStream stream;
        private volatile SseEventReader reader;
        private volatile int interactionCount;

        void appendOutput(String text) {
            if (text != null && !text.isEmpty()) {
                output.append(text);
            }
        }

        void complete(AcpEvent.TurnCompleted completed) {
            if (completed.errorMessage() != null && !completed.errorMessage().isBlank()) {
                errorMessage = completed.errorMessage();
                stopReason = STOP_REASON_ERROR;
                return;
            }
            stopReason = completed.stopReason() == null || completed.stopReason().isBlank()
                    ? "end_turn" : completed.stopReason();
        }

        void fail(String reason) {
            if (turnDone.getCount() > 0) {
                errorMessage = reason;
                stopReason = STOP_REASON_ERROR;
            }
        }

        PromptOutcome outcome(String remoteSessionId, String error, boolean sessionLost) {
            String reason = error == null || error.isBlank() ? stopReason : STOP_REASON_ERROR;
            return new PromptOutcome(remoteSessionId, reason, output.toString(), error,
                    interactionCount, sessionLost);
        }
    }
}
