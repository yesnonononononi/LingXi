package com.summit.lx.workflow.infrastructure.acp;

import com.agentclientprotocol.sdk.agent.AcpAgent;
import com.agentclientprotocol.sdk.agent.AcpSyncAgent;
import com.agentclientprotocol.sdk.agent.transport.InMemoryTransportPair;
import com.agentclientprotocol.sdk.spec.AcpSchema;
import com.agentclientprotocol.sdk.test.MockAcpAgent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallAction;
import com.summit.lx.toolcall.domain.repo.ToolCallRepository;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.workflow.application.acp.ExternalPermissionBroker;
import com.summit.lx.workflow.application.projection.TurnViewBroadcaster;
import com.summit.lx.workflow.infrastructure.stream.AgentEventPublisher;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class StdioAcpClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void probeHandshakesAndReportsAgentInfo() {
        List<MockAcpAgent> spawned = new CopyOnWriteArrayList<>();
        StdioAcpClient client = new StdioAcpClient(null, peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            MockAcpAgent agent = MockAcpAgent.createDefault(pair.agentTransport());
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        }, Duration.ofSeconds(10));

        try {
            AcpPeer peer = AcpPeer.builder()
                    .peerKey("gemini")
                    .name("Gemini CLI")
                    .command("gemini")
                    .args(List.of("--experimental-acp"))
                    .build();
            AcpClient.ProbeResult result = client.probe(peer);
            assertTrue(result.ok(), () -> "unexpected error: " + result.errorMessage());
            assertNotNull(result.protocolVersion());
            assertEquals(1, spawned.size());
            assertEquals(1, spawned.getFirst().getReceivedInitRequests().size());
        } finally {
            client.shutdown();
            spawned.forEach(MockAcpAgent::close);
        }
    }

    @Test
    void promptReusesSubprocessAndRemoteSessionAcrossTurns() {
        AtomicInteger spawnCount = new AtomicInteger();
        AtomicInteger newSessionCount = new AtomicInteger();
        AtomicInteger promptCount = new AtomicInteger();
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();

        StdioAcpClient client = new StdioAcpClient(null, peer -> {
            spawnCount.incrementAndGet();
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok())
                    .newSessionHandler(req -> {
                        newSessionCount.incrementAndGet();
                        return new AcpSchema.NewSessionResponse("remote-sess-1", null, null);
                    })
                    .promptHandler((req, ctx) -> {
                        promptCount.incrementAndGet();
                        ctx.sendMessage("reply:" + req.text());
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        }, Duration.ofSeconds(10));

        try {
            AcpPeer peer = AcpPeer.builder()
                    .peerKey("codex")
                    .name("Codex")
                    .command("npx")
                    .args(List.of("-y", "@agentclientprotocol/codex-acp"))
                    .build();
            AcpClient.PromptOutcome first = client.prompt(
                    new AcpClient.PromptCommand(101L, 201L, 301L, peer, "/repo", "first task"));
            AcpClient.PromptOutcome second = client.prompt(
                    new AcpClient.PromptCommand(101L, 202L, 302L, peer, "/repo", "second task"));

            assertTrue(first.isSuccess());
            assertTrue(second.isSuccess());
            assertEquals("reply:first task", first.output());
            assertEquals("reply:second task", second.output());
            assertEquals("remote-sess-1", first.remoteSessionId());
            assertEquals(first.remoteSessionId(), second.remoteSessionId());
            assertEquals(1, spawnCount.get(), "同一主会话多次委派同一 Agent 应复用同一个子进程");
            assertEquals(1, newSessionCount.get(), "同一主会话应复用远端 session");
            assertEquals(2, promptCount.get());
        } finally {
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void probeDiscoversModelsAndOpenSessionAppliesDefaultModel() {
        List<AcpSchema.SessionConfigOption> advertisedOptions = List.of(
                AcpSchema.SessionConfigSelect.model("model", "Model", "gemini-2.5-flash", List.of(
                        new AcpSchema.SessionConfigSelectOption("gemini-2.5-flash", "Gemini 2.5 Flash", "Fast", null),
                        new AcpSchema.SessionConfigSelectOption("gemini-2.5-pro", "Gemini 2.5 Pro", "Reasoning", null)
                ))
        );
        List<AcpSchema.SetSessionConfigOptionRequest> appliedConfigs = new CopyOnWriteArrayList<>();
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();

        StdioAcpClient client = new StdioAcpClient(null, peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok())
                    .newSessionHandler(req -> new AcpSchema.NewSessionResponse("remote-sess-model", null, advertisedOptions))
                    .setSessionConfigOptionHandler(req -> {
                        appliedConfigs.add(req);
                        return new AcpSchema.SetSessionConfigOptionResponse(advertisedOptions);
                    })
                    .promptHandler((req, ctx) -> {
                        ctx.sendMessage("ok");
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        }, Duration.ofSeconds(10));

        try {
            AcpPeer peer = AcpPeer.builder()
                    .peerKey("gemini")
                    .name("Gemini CLI")
                    .command("gemini")
                    .args(List.of("--experimental-acp"))
                    .defaultModel("gemini-2.5-pro")
                    .build();

            AcpClient.ProbeResult probed = client.probe(peer);
            assertTrue(probed.ok(), () -> "unexpected probe error: " + probed.errorMessage());
            assertEquals("gemini-2.5-flash", probed.currentModel());
            assertEquals(2, probed.availableModels().size());
            assertEquals("gemini-2.5-pro", probed.availableModels().get(1).value());

            AcpClient.PromptOutcome outcome = client.prompt(
                    new AcpClient.PromptCommand(501L, 601L, 701L, peer, "/repo", "check model"));
            assertTrue(outcome.isSuccess());
            assertEquals(1, appliedConfigs.size(), "配置了与当前默认不同的 defaultModel 时应调用 session/set_config_option");
            assertEquals("remote-sess-model", appliedConfigs.getFirst().sessionId());
            assertEquals("model", appliedConfigs.getFirst().configId());
            assertEquals("gemini-2.5-pro", appliedConfigs.getFirst().value());
        } finally {
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void promptStreamsTextAndThoughtChunksToListener() {
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        StdioAcpClient client = new StdioAcpClient(null, peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok())
                    .newSessionHandler(req -> new AcpSchema.NewSessionResponse("remote-sess-stream", null, null))
                    .promptHandler((req, ctx) -> {
                        ctx.sendThought("step-1;");
                        ctx.sendMessage("part-A ");
                        ctx.sendMessage("part-B");
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        }, Duration.ofSeconds(10));

        try {
            AcpPeer peer = AcpPeer.builder()
                    .peerKey("stream-peer")
                    .name("Stream Peer")
                    .command("dummy")
                    .permissionPolicy(AcpPeer.PermissionPolicy.AUTO_APPROVE)
                    .build();
            List<String> textChunks = new CopyOnWriteArrayList<>();
            List<String> thoughtChunks = new CopyOnWriteArrayList<>();
            AcpClient.PromptOutcome outcome = client.prompt(new AcpClient.PromptCommand(
                    7001L, 7001L, 8001L, 9001L, peer, "/repo", "ping",
                    new AcpClient.SessionUpdateListener() {
                        @Override
                        public void onTextChunk(String text) {
                            textChunks.add(text);
                        }

                        @Override
                        public void onThoughtChunk(String thought) {
                            thoughtChunks.add(thought);
                        }
                    }));
            assertTrue(outcome.isSuccess());
            assertEquals("part-A part-B", outcome.output());
            assertEquals("step-1;", outcome.thought());
            assertEquals(List.of("part-A ", "part-B"), textChunks);
            assertEquals(List.of("step-1;"), thoughtChunks);
        } finally {
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void askUserPermissionPolicyBridgesThroughMainSessionBroker() throws Exception {
        Map<String, ToolCall> store = new ConcurrentHashMap<>();
        ToolCallRepository repo = mock(ToolCallRepository.class);
        doAnswer(inv -> {
            ToolCall tc = inv.getArgument(0);
            store.put(tc.getId(), tc);
            return null;
        }).when(repo).save(any(ToolCall.class));
        when(repo.findById(any())).thenAnswer(inv -> Optional.ofNullable(store.get(inv.<String>getArgument(0))));
        doAnswer(inv -> {
            ToolCall tc = inv.getArgument(0);
            store.put(tc.getId(), tc);
            return null;
        }).when(repo).updateById(any(ToolCall.class));

        ToolCallConverter converter = new ToolCallConverter(MAPPER);
        TurnViewBroadcaster broadcaster = mock(TurnViewBroadcaster.class);
        AgentEventPublisher publisher = mock(AgentEventPublisher.class);
        ExternalPermissionBroker broker = new ExternalPermissionBroker(repo, converter, broadcaster, publisher, MAPPER);

        AtomicBoolean agentApproved = new AtomicBoolean(false);
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();

        StdioAcpClient client = new StdioAcpClient(broker, peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok())
                    .newSessionHandler(req -> new AcpSchema.NewSessionResponse("remote-sess-perm", null, null))
                    .promptHandler((req, ctx) -> {
                        boolean allowed = ctx.askPermission("Run npm test", AcpSchema.ToolKind.EXECUTE);
                        agentApproved.set(allowed);
                        ctx.sendMessage(allowed ? "done-after-approval" : "rejected-by-user");
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        }, Duration.ofSeconds(10));

        var exec = Executors.newSingleThreadExecutor();
        try {
            AcpPeer peer = AcpPeer.builder()
                    .peerKey("antigravity")
                    .name("Antigravity")
                    .command("agy")
                    .args(List.of("acp"))
                    .permissionPolicy(AcpPeer.PermissionPolicy.ASK_USER)
                    .build();

            Future<AcpClient.PromptOutcome> future = exec.submit(() -> client.prompt(
                    new AcpClient.PromptCommand(88L, 99L, 77L, peer, "/repo", "run tests")));

            String interactionId = null;
            for (int i = 0; i < 100 && interactionId == null; i++) {
                interactionId = store.keySet().stream().findFirst().orElse(null);
                if (interactionId == null) {
                    Thread.sleep(20);
                }
            }
            assertNotNull(interactionId, "应生成待审批卡片");
            final String pendingId = interactionId;
            assertTrue(broker.isPending(pendingId));

            assertThrows(com.summit.lx.shared.exception.ClientException.class,
                    () -> broker.tryDecide(999L, pendingId, "cmd-wrong-session", ToolCallAction.APPROVE),
                    "跨会话越权审批应被拒绝");
            assertThrows(com.summit.lx.shared.exception.ClientException.class,
                    () -> broker.tryDecide(88L, pendingId, "cmd-wrong-action", ToolCallAction.ANSWER),
                    "非 approve/reject 动作应被拒绝");

            var receipt = broker.tryDecide(88L, pendingId, "cmd-1", ToolCallAction.APPROVE);
            assertTrue(receipt.isPresent());
            assertTrue(receipt.get().decisionApplied());

            AcpClient.PromptOutcome outcome = future.get();
            assertTrue(outcome.isSuccess());
            assertEquals("done-after-approval", outcome.output());
            assertEquals(1, outcome.interactionCount());
            assertTrue(agentApproved.get(), "外部 Agent 应收到审批通过结果");
            assertFalse(broker.isPending(interactionId));
        } finally {
            exec.shutdownNow();
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void askUserAssignsChildSessionOwnershipAcceptsChildSessionDecisionAndNotifiesApprovalLifecycle() throws Exception {
        Map<String, ToolCall> store = new ConcurrentHashMap<>();
        ToolCallRepository repo = (ToolCallRepository) java.lang.reflect.Proxy.newProxyInstance(
                ToolCallRepository.class.getClassLoader(),
                new Class<?>[]{ToolCallRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save", "updateById" -> {
                        ToolCall tc = (ToolCall) args[0];
                        store.put(tc.getId(), tc);
                        yield null;
                    }
                    case "findById" -> Optional.ofNullable(store.get((String) args[0]));
                    default -> throw new UnsupportedOperationException(method.getName());
                });

        ToolCallConverter converter = new ToolCallConverter(MAPPER);
        ExternalPermissionBroker broker = new ExternalPermissionBroker(repo, converter, null, null, MAPPER);

        AtomicBoolean agentApproved = new AtomicBoolean(false);
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();

        StdioAcpClient client = new StdioAcpClient(broker, peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok())
                    .newSessionHandler(req -> new AcpSchema.NewSessionResponse("remote-sess-child-perm", null, null))
                    .promptHandler((req, ctx) -> {
                        boolean allowed = ctx.askPermission("Run mvn test", AcpSchema.ToolKind.EXECUTE);
                        agentApproved.set(allowed);
                        ctx.sendMessage(allowed ? "done-after-child-approval" : "rejected-by-user");
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        }, Duration.ofSeconds(10));

        var exec = Executors.newSingleThreadExecutor();
        try {
            AcpPeer peer = AcpPeer.builder()
                    .peerKey("antigravity")
                    .name("Antigravity")
                    .command("agy")
                    .args(List.of("acp"))
                    .permissionPolicy(AcpPeer.PermissionPolicy.ASK_USER)
                    .build();

            List<String> lifecycleEvents = new CopyOnWriteArrayList<>();
            long rootSessionId = 880L;
            long childSessionId = 881L;

            Future<AcpClient.PromptOutcome> future = exec.submit(() -> client.prompt(
                    new AcpClient.PromptCommand(rootSessionId, childSessionId, 990L, 770L, peer, "/repo", "run tests",
                            new AcpClient.SessionUpdateListener() {
                                @Override
                                public void onApprovalWaiting() {
                                    lifecycleEvents.add("WAITING");
                                }

                                @Override
                                public void onApprovalResumed() {
                                    lifecycleEvents.add("RESUMED");
                                }
                            })));

            String interactionId = null;
            for (int i = 0; i < 100 && interactionId == null; i++) {
                interactionId = store.keySet().stream().findFirst().orElse(null);
                if (interactionId == null) {
                    Thread.sleep(20);
                }
            }
            assertNotNull(interactionId, "应生成归属子会话的待审批卡片");
            final String pendingId = interactionId;
            assertEquals(childSessionId, store.get(pendingId).getConversationId(), "审批卡片 conversationId 应归属子会话");
            assertEquals(List.of("WAITING"), lifecycleEvents, "阻塞等待审批时应先回调 onApprovalWaiting");

            assertThrows(com.summit.lx.shared.exception.ClientException.class,
                    () -> broker.tryDecide(999L, pendingId, "cmd-wrong-session", ToolCallAction.APPROVE),
                    "非根会话且非子会话的审批应被拒绝");

            var receipt = broker.tryDecide(childSessionId, pendingId, "cmd-child-approve", ToolCallAction.APPROVE);
            assertTrue(receipt.isPresent(), "使用子会话 ID 审批应被接受");
            assertTrue(receipt.get().decisionApplied());

            AcpClient.PromptOutcome outcome = future.get();
            assertTrue(outcome.isSuccess());
            assertEquals("done-after-child-approval", outcome.output());
            assertEquals(1, outcome.interactionCount());
            assertTrue(agentApproved.get());
            assertEquals(List.of("WAITING", "RESUMED"), lifecycleEvents, "审批结束后应回调 onApprovalResumed");
            assertFalse(broker.isPending(pendingId));
        } finally {
            exec.shutdownNow();
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void promptForwardsPairedToolCallLifecycleAndDeduplicatesTerminalUpdates() {
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        StdioAcpClient client = new StdioAcpClient(null, peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok())
                    .newSessionHandler(req -> new AcpSchema.NewSessionResponse("remote-sess-tool", null, null))
                    .promptHandler((req, ctx) -> {
                        ctx.sendSessionUpdate(new AcpSchema.ToolCall(
                                null, "tc-1", "Read file", "read_file", AcpSchema.ToolKind.READ,
                                AcpSchema.ToolCallStatus.IN_PROGRESS, null, null,
                                Map.of("path", "README.md"), null, null));
                        ctx.sendSessionUpdate(new AcpSchema.ToolCallUpdateNotification(
                                null, "tc-1", null, null, null,
                                AcpSchema.ToolCallStatus.COMPLETED, null, null, null, "hello", null));
                        ctx.sendSessionUpdate(new AcpSchema.ToolCallUpdateNotification(
                                null, "tc-1", "Duplicate", null, null,
                                AcpSchema.ToolCallStatus.FAILED, null, null, null, "ignored", null));
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        }, Duration.ofSeconds(10));

        try {
            AcpPeer peer = AcpPeer.builder()
                    .peerKey("tool-peer")
                    .name("Tool Peer")
                    .command("dummy")
                    .permissionPolicy(AcpPeer.PermissionPolicy.AUTO_APPROVE)
                    .build();
            List<AcpClient.ToolCallUpdate> started = new CopyOnWriteArrayList<>();
            List<AcpClient.ToolCallUpdate> completed = new CopyOnWriteArrayList<>();
            AcpClient.PromptOutcome outcome = client.prompt(new AcpClient.PromptCommand(
                    7101L, 7101L, 8101L, 9101L, peer, "/repo", "read readme",
                    new AcpClient.SessionUpdateListener() {
                        @Override
                        public void onToolCall(AcpClient.ToolCallUpdate update) {
                            started.add(update);
                        }

                        @Override
                        public void onToolCallCompleted(AcpClient.ToolCallUpdate update) {
                            completed.add(update);
                        }
                    }));

            assertTrue(outcome.isSuccess());
            assertEquals(1, started.size());
            assertEquals(1, completed.size(), "重复终态更新不得重复回调");
            assertEquals("tc-1", started.getFirst().toolCallId());
            assertEquals("read_file", started.getFirst().name());
            assertEquals("Read file", started.getFirst().title());
            assertEquals("read", started.getFirst().kind());
            assertEquals("{\"path\":\"README.md\"}", started.getFirst().rawInputJson());
            assertEquals(AcpClient.ToolCallPhase.STARTED, started.getFirst().phase());

            assertEquals("tc-1", completed.getFirst().toolCallId());
            assertEquals("read_file", completed.getFirst().name());
            assertEquals("{\"path\":\"README.md\"}", completed.getFirst().rawInputJson());
            assertEquals("hello", completed.getFirst().rawOutputText());
            assertEquals(AcpClient.ToolCallPhase.COMPLETED, completed.getFirst().phase());
        } finally {
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void promptSettlesUnfinishedToolCallAsFailedOnNormalReturn() {
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        StdioAcpClient client = new StdioAcpClient(null, peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok())
                    .newSessionHandler(req -> new AcpSchema.NewSessionResponse("remote-sess-unclosed", null, null))
                    .promptHandler((req, ctx) -> {
                        ctx.sendSessionUpdate(new AcpSchema.ToolCall(
                                null, "tc-open", "Run", "execute_command", AcpSchema.ToolKind.EXECUTE,
                                AcpSchema.ToolCallStatus.IN_PROGRESS, null, null, null, null, null));
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        }, Duration.ofSeconds(10));

        try {
            AcpPeer peer = AcpPeer.builder()
                    .peerKey("unclosed-peer")
                    .name("Unclosed Peer")
                    .command("dummy")
                    .permissionPolicy(AcpPeer.PermissionPolicy.AUTO_APPROVE)
                    .build();
            List<AcpClient.ToolCallUpdate> started = new CopyOnWriteArrayList<>();
            List<AcpClient.ToolCallUpdate> completed = new CopyOnWriteArrayList<>();
            AcpClient.PromptOutcome outcome = client.prompt(new AcpClient.PromptCommand(
                    7201L, 7201L, 8201L, 9201L, peer, "/repo", "run",
                    new AcpClient.SessionUpdateListener() {
                        @Override
                        public void onToolCall(AcpClient.ToolCallUpdate update) {
                            started.add(update);
                        }

                        @Override
                        public void onToolCallCompleted(AcpClient.ToolCallUpdate update) {
                            completed.add(update);
                        }
                    }));

            assertTrue(outcome.isSuccess());
            assertEquals(1, started.size());
            assertEquals(1, completed.size(), "轮次返回但工具未收口时必须在 finally 补发一条 FAILED");
            assertEquals("tc-open", completed.getFirst().toolCallId());
            assertEquals(AcpClient.ToolCallPhase.FAILED, completed.getFirst().phase());
        } finally {
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void promptSettlesUnfinishedToolCallAsCancelledWhenStopReasonIsCancelled() {
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        StdioAcpClient client = new StdioAcpClient(null, peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok())
                    .newSessionHandler(req -> new AcpSchema.NewSessionResponse("remote-sess-cancel", null, null))
                    .promptHandler((req, ctx) -> {
                        ctx.sendSessionUpdate(new AcpSchema.ToolCall(
                                null, "tc-cancel", "Run", "execute_command", AcpSchema.ToolKind.EXECUTE,
                                AcpSchema.ToolCallStatus.IN_PROGRESS, null, null, null, null, null));
                        return AcpSchema.PromptResponse.cancelled();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        }, Duration.ofSeconds(10));

        try {
            AcpPeer peer = AcpPeer.builder()
                    .peerKey("cancel-peer")
                    .name("Cancel Peer")
                    .command("dummy")
                    .permissionPolicy(AcpPeer.PermissionPolicy.AUTO_APPROVE)
                    .build();
            List<AcpClient.ToolCallUpdate> completed = new CopyOnWriteArrayList<>();
            AcpClient.PromptOutcome outcome = client.prompt(new AcpClient.PromptCommand(
                    7301L, 7301L, 8301L, 9301L, peer, "/repo", "run",
                    new AcpClient.SessionUpdateListener() {
                        @Override
                        public void onToolCallCompleted(AcpClient.ToolCallUpdate update) {
                            completed.add(update);
                        }
                    }));

            assertTrue(outcome.isCancelled());
            assertEquals(1, completed.size());
            assertEquals("tc-cancel", completed.getFirst().toolCallId());
            assertEquals(AcpClient.ToolCallPhase.CANCELLED, completed.getFirst().phase());
        } finally {
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void promptDoesNotTimeOutWhileStreamingBeyondIdleWindow() {
        AtomicInteger spawnCount = new AtomicInteger();
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        StdioAcpClient client = new StdioAcpClient(null, peer -> {
            spawnCount.incrementAndGet();
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok())
                    .newSessionHandler(req -> new AcpSchema.NewSessionResponse("remote-sess-idle-ok", null, null))
                    .promptHandler((req, ctx) -> {
                        for (int i = 1; i <= 6; i++) {
                            try {
                                Thread.sleep(200L);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                throw new RuntimeException(e);
                            }
                            ctx.sendMessage("chunk-" + i + ";");
                        }
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        }, Duration.ofMillis(800));

        try {
            AcpPeer peer = AcpPeer.builder()
                    .peerKey("idle-stream-peer")
                    .name("Idle Stream Peer")
                    .command("dummy")
                    .permissionPolicy(AcpPeer.PermissionPolicy.AUTO_APPROVE)
                    .build();
            long startNanos = System.nanoTime();
            AcpClient.PromptOutcome outcome = client.prompt(
                    new AcpClient.PromptCommand(7401L, 8401L, 9401L, peer, "/repo", "long stream"));
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
            assertTrue(outcome.isSuccess());
            assertEquals("chunk-1;chunk-2;chunk-3;chunk-4;chunk-5;chunk-6;", outcome.output());
            assertTrue(elapsedMs >= 800L, () -> "应覆盖超出空闲窗口的流式时长，实际耗时: " + elapsedMs + "ms");
            assertEquals(1, spawnCount.get(), "持续流式输出期间看门狗不应触发或重建子进程");
        } finally {
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void promptTimesOutWhenDownstreamStaysSilentWithoutRetrying() {
        AtomicInteger spawnCount = new AtomicInteger();
        AtomicInteger promptCount = new AtomicInteger();
        CountDownLatch hangLatch = new CountDownLatch(1);
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        StdioAcpClient client = new StdioAcpClient(null, peer -> {
            spawnCount.incrementAndGet();
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok())
                    .newSessionHandler(req -> new AcpSchema.NewSessionResponse("remote-sess-idle-timeout", null, null))
                    .promptHandler((req, ctx) -> {
                        if (promptCount.incrementAndGet() == 1) {
                            ctx.sendMessage("ok");
                            return AcpSchema.PromptResponse.endTurn();
                        }
                        try {
                            hangLatch.await(15, TimeUnit.SECONDS);
                        } catch (InterruptedException ignored) {
                            Thread.currentThread().interrupt();
                        }
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        }, Duration.ofMillis(500));

        try {
            AcpPeer peer = AcpPeer.builder()
                    .peerKey("idle-timeout-peer")
                    .name("Idle Timeout Peer")
                    .command("dummy")
                    .permissionPolicy(AcpPeer.PermissionPolicy.AUTO_APPROVE)
                    .build();
            AcpClient.PromptOutcome first = client.prompt(
                    new AcpClient.PromptCommand(7501L, 8501L, 9501L, peer, "/repo", "warmup"));
            assertTrue(first.isSuccess());

            long startNanos = System.nanoTime();
            RuntimeException ex = assertThrows(RuntimeException.class, () -> client.prompt(
                    new AcpClient.PromptCommand(7501L, 8502L, 9502L, peer, "/repo", "hang")));
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
            assertTrue(ex.getMessage() != null && ex.getMessage().contains("空闲超时"),
                    () -> "期望空闲超时错误信息，实际为: " + ex.getMessage());
            assertTrue(elapsedMs < 5_000L, () -> "期望空闲超时及时返回，实际耗时: " + elapsedMs + "ms");
            assertEquals(1, spawnCount.get(), "空闲超时不得重建复用子进程重试");
        } finally {
            hangLatch.countDown();
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void promptDoesNotIdleTimeoutWhileWaitingForUserApproval() throws Exception {
        ToolCallRepository repo = mock(ToolCallRepository.class);
        when(repo.findById(any())).thenReturn(Optional.empty());
        ToolCallConverter converter = new ToolCallConverter(MAPPER);
        TurnViewBroadcaster broadcaster = mock(TurnViewBroadcaster.class);
        AgentEventPublisher publisher = mock(AgentEventPublisher.class);
        ExternalPermissionBroker broker = new ExternalPermissionBroker(repo, converter, broadcaster, publisher, MAPPER);

        AtomicReference<String> pendingInteractionId = new AtomicReference<>();
        CountDownLatch cardCreated = new CountDownLatch(1);
        doAnswer(inv -> {
            ToolCall tc = inv.getArgument(0);
            pendingInteractionId.set(tc.getId());
            when(repo.findById(tc.getId())).thenReturn(Optional.of(tc));
            cardCreated.countDown();
            return null;
        }).when(repo).save(any(ToolCall.class));

        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        StdioAcpClient client = new StdioAcpClient(broker, peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok())
                    .newSessionHandler(req -> new AcpSchema.NewSessionResponse("remote-sess-idle-approval", null, null))
                    .promptHandler((req, ctx) -> {
                        boolean allowed = ctx.askPermission("Run check", AcpSchema.ToolKind.EXECUTE);
                        if (allowed) {
                            ctx.sendMessage("approved-done");
                        }
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        }, Duration.ofMillis(600));

        try (var pool = Executors.newSingleThreadExecutor()) {
            AcpPeer peer = AcpPeer.builder()
                    .peerKey("idle-approval-peer")
                    .name("Idle Approval Peer")
                    .command("dummy")
                    .permissionPolicy(AcpPeer.PermissionPolicy.ASK_USER)
                    .build();
            Future<AcpClient.PromptOutcome> future = pool.submit(() -> client.prompt(
                    new AcpClient.PromptCommand(7601L, 8601L, 9601L, peer, "/repo", "need approval")));
            assertTrue(cardCreated.await(5, TimeUnit.SECONDS), "应创建审批卡片");
            Thread.sleep(1_200L);
            assertTrue(broker.tryDecide(7601L, pendingInteractionId.get(), "cmd-approve", ToolCallAction.APPROVE).isPresent());

            AcpClient.PromptOutcome outcome = future.get(5, TimeUnit.SECONDS);
            assertTrue(outcome.isSuccess());
            assertEquals("approved-done", outcome.output());
        } finally {
            broker.shutdown();
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void promptRespawnsSubprocessOnSameKeyAfterIdleTimeout() {
        AtomicInteger spawnCount = new AtomicInteger();
        CountDownLatch hangLatch = new CountDownLatch(1);
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        StdioAcpClient client = new StdioAcpClient(null, peer -> {
            int generation = spawnCount.incrementAndGet();
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok())
                    .newSessionHandler(req -> new AcpSchema.NewSessionResponse("remote-sess-gen-" + generation, null, null))
                    .promptHandler((req, ctx) -> {
                        if (generation == 1) {
                            try {
                                hangLatch.await(15, TimeUnit.SECONDS);
                            } catch (InterruptedException ignored) {
                                Thread.currentThread().interrupt();
                            }
                            return AcpSchema.PromptResponse.endTurn();
                        }
                        ctx.sendMessage("recovered:" + req.text());
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        }, Duration.ofMillis(500));

        try {
            AcpPeer peer = AcpPeer.builder()
                    .peerKey("idle-respawn-peer")
                    .name("Idle Respawn Peer")
                    .command("dummy")
                    .permissionPolicy(AcpPeer.PermissionPolicy.AUTO_APPROVE)
                    .build();

            RuntimeException ex = assertThrows(RuntimeException.class, () -> client.prompt(
                    new AcpClient.PromptCommand(7701L, 8701L, 9701L, peer, "/repo", "hang once")));
            assertTrue(ex.getMessage() != null && ex.getMessage().contains("空闲超时"),
                    () -> "期望空闲超时错误信息，实际为: " + ex.getMessage());
            assertEquals(1, spawnCount.get(), "首轮空闲超时不得立即重试拉起新子进程");

            AcpClient.PromptOutcome recovered = client.prompt(
                    new AcpClient.PromptCommand(7701L, 8702L, 9702L, peer, "/repo", "retry after timeout"));
            assertTrue(recovered.isSuccess());
            assertEquals("recovered:retry after timeout", recovered.output());
            assertEquals("remote-sess-gen-2", recovered.remoteSessionId());
            assertEquals(2, spawnCount.get(), "空闲超时后同 key 再次委派应重建子进程");
        } finally {
            hangLatch.countDown();
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }
}
