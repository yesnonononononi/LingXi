package com.summit.dp.workflow.infrastructure.acp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.acp.application.AcpPeerHealthTracker;
import com.summit.dp.acp.domain.AcpPeer;
import com.summit.dp.workflow.application.acp.AcpClient;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 出站 ACP 客户端对端到端行为：用本地 {@link HttpServer} 模拟一个 ACP Peer，
 * 锁定 Result 信封解析、SSE 帧消费、超时收口与路径编码。
 */
class HttpAcpClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SESSION_ID = "42";

    private HttpServer server;
    private AcpPeerHealthTracker tracker;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void promptAndStreamCollectsChunksCountsInteractionsAndCompletesTurn() {
        CountDownLatch promptReceived = new CountDownLatch(1);
        AtomicReference<String> promptBody = new AtomicReference<>();
        HttpAcpClient client = startClient(server(exchange -> {
            if (isCreateSession(exchange)) {
                respond(exchange, 200, "{\"code\":0,\"data\":{\"sessionId\":\"" + SESSION_ID + "\",\"cwd\":\"/repo\"}}");
            } else if (isEvents(exchange)) {
                streamEvents(exchange, promptReceived, promptBody, true);
            } else if (isPrompt(exchange)) {
                promptBody.set(readBody(exchange));
                promptReceived.countDown();
                respond(exchange, 200, "{\"code\":0,\"data\":{\"accepted\":true}}");
            }
        }), Duration.ofSeconds(10));

        AcpPeer peer = peer();
        assertEquals(SESSION_ID, client.createSession(peer, "/repo", "LingXi 外部委派"));

        AcpClient.PromptOutcome outcome = client.promptAndStream(peer, SESSION_ID, "检查构建", event -> {
        });

        assertTrue(outcome.isSuccess());
        assertEquals("end_turn", outcome.stopReason());
        assertEquals("构建通过", outcome.output());
        assertEquals(1, outcome.interactionCount());
        assertEquals(0, tracker.activeStreamCount(peer.getPeerKey()));
        assertTrue(promptBody.get().contains("\"commandId\":\"lx-ext-"), promptBody.get());
    }

    @Test
    void promptNotFoundMarksRemoteSessionLost() {
        HttpAcpClient client = startClient(server(exchange -> {
            if (isEvents(exchange)) {
                streamEvents(exchange, new CountDownLatch(0), new AtomicReference<>(), false);
            } else if (isPrompt(exchange)) {
                respond(exchange, 404, "{\"code\":404,\"message\":\"session not found\"}");
            }
        }), Duration.ofSeconds(10));

        AcpClient.PromptOutcome outcome = client.promptAndStream(peer(), SESSION_ID, "检查构建", event -> {
        });

        assertFalse(outcome.isSuccess());
        assertTrue(outcome.remoteSessionLost());
        assertTrue(outcome.errorMessage().contains("HTTP 404"), outcome.errorMessage());
    }

    @Test
    void streamTimeoutAbortsStreamCancelsRemoteTurnAndReleasesActiveStream() {
        AtomicInteger cancelCalls = new AtomicInteger();
        HttpAcpClient client = startClient(server(exchange -> {
            if (isEvents(exchange)) {
                streamEvents(exchange, new CountDownLatch(1), new AtomicReference<>(), false);
            } else if (isPrompt(exchange)) {
                respond(exchange, 200, "{\"code\":0,\"data\":{\"accepted\":true}}");
            } else if (exchange.getRequestURI().getPath().endsWith("/cancel")) {
                cancelCalls.incrementAndGet();
                respond(exchange, 200, "{\"code\":0,\"data\":null}");
            }
        }), Duration.ofMillis(300));
        AcpPeer peer = peer();

        AcpClient.PromptOutcome outcome = client.promptAndStream(peer, SESSION_ID, "检查构建", event -> {
        });

        assertFalse(outcome.isSuccess());
        assertTrue(outcome.errorMessage().contains("超时"), outcome.errorMessage());
        assertEquals(1, cancelCalls.get());
        assertFalse(tracker.hasActiveStream(peer.getPeerKey()));
    }

    @Test
    void respondInteractionEncodesPathSegmentsAndSendsTypedBody() {
        AtomicReference<String> interactionPath = new AtomicReference<>();
        AtomicReference<String> interactionBody = new AtomicReference<>();
        HttpAcpClient client = startClient(server(exchange -> {
            interactionPath.set(exchange.getRequestURI().getRawPath());
            interactionBody.set(readBody(exchange));
            respond(exchange, 200, "{\"code\":0,\"data\":{\"interactionId\":\"a b/c\"}}");
        }), Duration.ofSeconds(10));

        client.respondInteraction(peer(), SESSION_ID, "a b/c", "reject", "不支持审批");

        assertTrue(interactionPath.get().endsWith("/sessions/42/interactions/a%20b%2Fc"), interactionPath.get());
        assertTrue(interactionBody.get().contains("\"action\":\"reject\""), interactionBody.get());
        assertTrue(interactionBody.get().contains("不支持审批"), interactionBody.get());
        assertTrue(interactionBody.get().contains("\"commandId\":\"lx-int-"), interactionBody.get());
    }

    private AcpPeer peer() {
        return AcpPeer.builder()
                .peerKey("codex")
                .name("Codex")
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .enabled(true)
                .build();
    }

    private HttpAcpClient startClient(HttpServer stub, Duration streamTimeout) {
        server = stub;
        tracker = new AcpPeerHealthTracker();
        return new HttpAcpClient(MAPPER, tracker, streamTimeout);
    }

    private HttpServer server(ThrowingHandler handler) {
        try {
            HttpServer stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            stub.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            stub.createContext("/", exchange -> {
                try {
                    handler.handle(exchange);
                } catch (Exception e) {
                    exchange.sendResponseHeaders(500, -1);
                } finally {
                    exchange.close();
                }
            });
            stub.start();
            return stub;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void streamEvents(HttpExchange exchange,
                                     CountDownLatch promptReceived,
                                     AtomicReference<String> promptBody,
                                     boolean completeTurn) throws IOException, InterruptedException {
        exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(200, 0);
        OutputStream out = exchange.getResponseBody();
        write(out, "event: READY\ndata: {}\n\n");
        if (completeTurn) {
            promptReceived.await(5, TimeUnit.SECONDS);
            write(out, ": keep-alive\n\n");
            write(out, envelope("agent_message_chunk", "{\"messageId\":\"m1\",\"text\":\"构建\"}"));
            write(out, envelope("permission_request",
                    "{\"interactionId\":\"int-1\",\"toolCallId\":\"c1\",\"title\":\"执行命令\"}"));
            write(out, envelope("agent_message_chunk", "{\"messageId\":\"m1\",\"text\":\"通过\"}"));
            write(out, envelope("turn_completed", "{\"stopReason\":\"end_turn\"}"));
            return;
        }
        promptReceived.await(5, TimeUnit.SECONDS);
        Thread.sleep(1_500);
    }

    private static String envelope(String type, String payload) {
        String json = payload.substring(0, payload.length() - 1) + ",\"type\":\"" + type + "\"}";
        return "event: envelope\ndata: {\"seq\":1,\"sessionId\":\"42\",\"turnId\":\"t1\",\"event\":" + json + "}\n\n";
    }

    private static void write(OutputStream out, String frame) throws IOException {
        out.write(frame.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static String readBody(HttpExchange exchange) {
        try {
            return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean isCreateSession(HttpExchange exchange) {
        return "POST".equals(exchange.getRequestMethod()) && "/sessions".equals(exchange.getRequestURI().getPath());
    }

    private static boolean isEvents(HttpExchange exchange) {
        return exchange.getRequestURI().getPath().endsWith("/events");
    }

    private static boolean isPrompt(HttpExchange exchange) {
        return exchange.getRequestURI().getPath().endsWith("/prompt");
    }

    @FunctionalInterface
    private interface ThrowingHandler {
        void handle(HttpExchange exchange) throws Exception;
    }
}
