package com.summit.lx.workflow.infrastructure.acp;

import com.agentclientprotocol.sdk.agent.AcpAgent;
import com.agentclientprotocol.sdk.agent.AcpSyncAgent;
import com.agentclientprotocol.sdk.agent.transport.InMemoryTransportPair;
import com.agentclientprotocol.sdk.spec.AcpSchema;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.acp.domain.AcpRemoteSession;
import com.summit.lx.acp.domain.AcpRemoteSessionRepository;
import com.summit.lx.shared.exception.ClientException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Collection;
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

import static org.junit.jupiter.api.Assertions.*;

/**
 * 原生 ACP 远端会话端点回归：覆盖 {@code session/resume → session/load → session/new}、
 * {@code session/fork}、指针生命周期、前置校验不误杀进程、首轮失败不落脏指针与子会话精确取消。
 */
class AcpRemoteSessionRestoreTest {

    private static final String BOUND_REMOTE_SESSION = "remote-sess-bound";

    /** 子会话取消用例的同步等待上限：只作卡死保护，不承担耗时判定。 */
    private static final long AWAIT_SECONDS = 30;

    @Test
    void prefersResumeSessionOverLoadWhenSupportedAndDoesNotRepeatPrefix() {
        AtomicInteger resumeCount = new AtomicInteger();
        AtomicInteger loadCount = new AtomicInteger();
        AtomicInteger newSessionCount = new AtomicInteger();
        List<String> prompts = new CopyOnWriteArrayList<>();
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        InMemoryBindings bindings = new InMemoryBindings(
                new AcpRemoteSession(101L, "codex", BOUND_REMOTE_SESSION, "/repo"));

        AcpSchema.SessionCapabilities sessionCaps = new AcpSchema.SessionCapabilities(
                null, null, Map.of(), null, null, null);
        AcpSchema.AgentCapabilities agentCaps = new AcpSchema.AgentCapabilities(
                true, sessionCaps, null, null, null);

        StdioAcpClient client = client(bindings, peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok(agentCaps))
                    .resumeSessionHandler(req -> {
                        resumeCount.incrementAndGet();
                        return new AcpSchema.ResumeSessionResponse(null, null);
                    })
                    .loadSessionHandler(req -> {
                        loadCount.incrementAndGet();
                        return new AcpSchema.LoadSessionResponse(null);
                    })
                    .newSessionHandler(req -> {
                        newSessionCount.incrementAndGet();
                        return new AcpSchema.NewSessionResponse("remote-sess-new", null, null);
                    })
                    .promptHandler((req, ctx) -> {
                        prompts.add(req.text());
                        ctx.sendMessage("reply");
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        });

        try {
            AcpClient.SessionBootstrap bootstrap = new AcpClient.SessionBootstrap(List.of(), "[SYSTEM-PREFIX]");
            AcpClient.PromptOutcome outcome = client.prompt(command(101L, peer()), bootstrap);

            assertTrue(outcome.isSuccess());
            assertEquals(BOUND_REMOTE_SESSION, outcome.remoteSessionId());
            assertEquals(AcpClient.SessionContinuity.RESTORED, outcome.continuity());
            assertEquals(1, resumeCount.get(), "对端声明支持 session/resume 时应优先走 resume");
            assertEquals(0, loadCount.get());
            assertEquals(0, newSessionCount.get());
            assertEquals(List.of("继续"), prompts, "原生续接成功不得重复前置系统前缀");
        } finally {
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void fallsBackToLoadSessionWhenResumeUnsupported() {
        AtomicInteger loadCount = new AtomicInteger();
        AtomicInteger newSessionCount = new AtomicInteger();
        List<AcpSchema.SetSessionConfigOptionRequest> switches = new CopyOnWriteArrayList<>();
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        InMemoryBindings bindings = new InMemoryBindings(
                new AcpRemoteSession(101L, "codex", BOUND_REMOTE_SESSION, "/repo"));

        StdioAcpClient client = client(bindings, peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok(
                            AcpSchema.AgentCapabilities.builder().loadSession(true).build()))
                    .loadSessionHandler(req -> {
                        loadCount.incrementAndGet();
                        return new AcpSchema.LoadSessionResponse(null, List.of(modelSelect("placeholder-model")));
                    })
                    .setSessionConfigOptionHandler(req -> {
                        switches.add(req);
                        return new AcpSchema.SetSessionConfigOptionResponse(
                                List.of(modelSelect("preferred-model")));
                    })
                    .newSessionHandler(req -> {
                        newSessionCount.incrementAndGet();
                        return new AcpSchema.NewSessionResponse("remote-sess-new", null, null);
                    })
                    .promptHandler((req, ctx) -> {
                        ctx.sendMessage("reply");
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        });

        try {
            AcpClient.PromptOutcome outcome = client.prompt(command(101L, peer().toBuilder()
                    .defaultModel("preferred-model").build()));

            assertTrue(outcome.isSuccess());
            assertEquals(BOUND_REMOTE_SESSION, outcome.remoteSessionId());
            assertEquals(AcpClient.SessionContinuity.RESTORED, outcome.continuity());
            assertEquals(1, loadCount.get());
            assertEquals(0, newSessionCount.get());
            assertEquals(1, switches.size(), "session/load 续接后同样要核对默认模型");
            assertEquals("preferred-model", switches.getFirst().value());
        } finally {
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void reportsRebuiltLostWithoutFabricatingSummaryWhenPeerCannotRestore() {
        AtomicInteger newSessionCount = new AtomicInteger();
        List<String> prompts = new CopyOnWriteArrayList<>();
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        InMemoryBindings bindings = new InMemoryBindings(
                new AcpRemoteSession(101L, "codex", BOUND_REMOTE_SESSION, "/repo"));

        StdioAcpClient client = client(bindings, peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok())
                    .newSessionHandler(req -> {
                        newSessionCount.incrementAndGet();
                        return new AcpSchema.NewSessionResponse("remote-sess-new", null, null);
                    })
                    .promptHandler((req, ctx) -> {
                        prompts.add(req.text());
                        ctx.sendMessage("reply");
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        });

        try {
            AcpClient.SessionBootstrap bootstrap = new AcpClient.SessionBootstrap(List.of(), "[SYSTEM-PREFIX]");
            AcpClient.PromptOutcome outcome = client.prompt(command(101L, peer()), bootstrap);

            assertTrue(outcome.isSuccess());
            assertTrue(outcome.isRebuiltLost(), "有旧指针但对端无法恢复时必须明确回报 REBUILT_LOST");
            assertEquals(1, newSessionCount.get());
            assertEquals("remote-sess-new", bindings.find(101L, "codex").orElseThrow().remoteSessionId());
            assertEquals("[SYSTEM-PREFIX]\n\n继续", prompts.getFirst(), "重建的新会话只前置系统前缀，不伪造摘要");
        } finally {
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void nativeForkCreatesIndependentRemoteSessionPointerAndProbesCapabilities() {
        List<AcpSchema.ForkSessionRequest> forkRequests = new CopyOnWriteArrayList<>();
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        InMemoryBindings bindings = new InMemoryBindings(
                new AcpRemoteSession(101L, "codex", BOUND_REMOTE_SESSION, "/repo"));

        AcpSchema.SessionCapabilities sessionCaps = new AcpSchema.SessionCapabilities(
                null, null, Map.of(), null, null, Map.of());
        AcpSchema.AgentCapabilities agentCaps = new AcpSchema.AgentCapabilities(
                true, sessionCaps, null, null, null);

        StdioAcpClient client = client(bindings, peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok(agentCaps))
                    .forkSessionHandler(req -> {
                        forkRequests.add(req);
                        return new AcpSchema.ForkSessionResponse("remote-sess-forked", null);
                    })
                    .promptHandler((req, ctx) -> AcpSchema.PromptResponse.endTurn())
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        });

        try {
            AcpClient.ProbeResult probed = client.probe(peer());
            assertTrue(probed.ok(), () -> "probe failed: " + probed.errorMessage());
            assertEquals(Boolean.TRUE, probed.supportsLoadSession());
            assertEquals(Boolean.TRUE, probed.supportsResumeSession());
            assertEquals(Boolean.TRUE, probed.supportsForkSession());

            AcpClient.ForkOutcome forked = client.forkSession(
                    new AcpClient.ForkCommand(101L, 202L, peer(), "/repo"));
            assertNotNull(forked);
            assertEquals("remote-sess-forked", forked.remoteSessionId());
            assertEquals(1, forkRequests.size());
            assertEquals(BOUND_REMOTE_SESSION, forkRequests.getFirst().sessionId());
            assertEquals("remote-sess-forked", bindings.find(202L, "codex").orElseThrow().remoteSessionId());
            assertEquals(BOUND_REMOTE_SESSION, bindings.find(101L, "codex").orElseThrow().remoteSessionId());
        } finally {
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void unsupportedImageValidationDoesNotKillHealthySession() {
        AtomicInteger spawnCount = new AtomicInteger();
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        InMemoryBindings bindings = new InMemoryBindings();

        StdioAcpClient client = client(bindings, peer -> {
            spawnCount.incrementAndGet();
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok())
                    .newSessionHandler(req -> new AcpSchema.NewSessionResponse("remote-sess-alive", null, null))
                    .promptHandler((req, ctx) -> {
                        ctx.sendMessage("ok:" + req.text());
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        });

        try {
            AcpClient.PromptOutcome first = client.prompt(command(301L, peer()));
            assertTrue(first.isSuccess());
            assertEquals(1, spawnCount.get());

            AcpClient.PromptCommand withImage = new AcpClient.PromptCommand(
                    301L, 301L, 202L, 302L, peer(), "/repo", "看图",
                    List.of(new AcpClient.PromptImage("AQID", "image/png")), null);
            assertThrows(ClientException.class, () -> client.prompt(withImage));

            AcpClient.PromptOutcome third = client.prompt(command(301L, peer()));
            assertTrue(third.isSuccess());
            assertEquals("remote-sess-alive", third.remoteSessionId());
            assertEquals(AcpClient.SessionContinuity.REUSED, third.continuity(), "前置校验报错不得销毁常驻子进程");
            assertEquals(1, spawnCount.get());
        } finally {
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void firstTurnFailureDoesNotPersistStalePointerAndCloseKeepsPointerWhilePurgeDeletesIt() {
        AtomicInteger attempt = new AtomicInteger();
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        InMemoryBindings bindings = new InMemoryBindings();

        StdioAcpClient client = client(bindings, peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok())
                    .newSessionHandler(req -> new AcpSchema.NewSessionResponse(
                            "remote-sess-" + attempt.incrementAndGet(), null, null))
                    .promptHandler((req, ctx) -> {
                        if (attempt.get() == 1) {
                            throw new RuntimeException("boom");
                        }
                        ctx.sendMessage("ok");
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        });

        try {
            assertThrows(RuntimeException.class, () -> client.prompt(command(401L, peer())));
            assertTrue(bindings.find(401L, "codex").isEmpty(), "首轮执行抛异常时不得写入空壳远端指针");

            AcpClient.PromptOutcome second = client.prompt(command(401L, peer()));
            assertTrue(second.isSuccess());
            assertEquals(AcpClient.SessionContinuity.CREATED, second.continuity());
            assertTrue(bindings.find(401L, "codex").isPresent());

            client.closePeerSessions("codex");
            assertTrue(bindings.find(401L, "codex").isPresent(), "closePeerSessions 仅关进程，必须保留持久化指针");

            client.purgePeerSessions("codex");
            assertTrue(bindings.find(401L, "codex").isEmpty(), "purgePeerSessions 才清除持久化指针");
        } finally {
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void cancelChildSessionOnlyCancelsTargetChildWithoutAffectingRootOrSibling() throws Exception {
        CountDownLatch bothStarted = new CountDownLatch(2);
        CountDownLatch rootRelease = new CountDownLatch(1);
        CountDownLatch childRelease = new CountDownLatch(1);
        List<String> cancelledRemoteSessions = new CopyOnWriteArrayList<>();
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        AtomicInteger sessionSeq = new AtomicInteger();

        StdioAcpClient client = client(new InMemoryBindings(), peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok())
                    .newSessionHandler(req -> new AcpSchema.NewSessionResponse(
                            "remote-" + sessionSeq.incrementAndGet(), null, null))
                    .cancelHandler(req -> {
                        cancelledRemoteSessions.add(req.sessionId());
                        childRelease.countDown();
                    })
                    .promptHandler((req, ctx) -> {
                        bothStarted.countDown();
                        try {
                            if ("root-task".equals(req.text())) {
                                rootRelease.await(AWAIT_SECONDS, TimeUnit.SECONDS);
                                ctx.sendMessage("root-done");
                                return AcpSchema.PromptResponse.endTurn();
                            }
                            childRelease.await(AWAIT_SECONDS, TimeUnit.SECONDS);
                            return AcpSchema.PromptResponse.cancelled();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return AcpSchema.PromptResponse.cancelled();
                        }
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        });

        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<AcpClient.PromptOutcome> rootFuture = pool.submit(() -> client.prompt(
                    new AcpClient.PromptCommand(500L, 500L, 601L, 701L, peer(), "/repo", "root-task", null)));
            Future<AcpClient.PromptOutcome> childFuture = pool.submit(() -> client.prompt(
                    new AcpClient.PromptCommand(500L, 501L, 602L, 702L, peer(), "/repo", "child-task", null)));

            assertTrue(bothStarted.await(AWAIT_SECONDS, TimeUnit.SECONDS));
            client.cancelChildSession(500L, 501L, "codex");

            AcpClient.PromptOutcome childOutcome = childFuture.get(AWAIT_SECONDS, TimeUnit.SECONDS);
            assertTrue(childOutcome.isCancelled());
            assertEquals(1, cancelledRemoteSessions.size(), "只能取消目标子会话，不得误伤同 peerKey 的根会话");

            rootRelease.countDown();
            AcpClient.PromptOutcome rootOutcome = rootFuture.get(AWAIT_SECONDS, TimeUnit.SECONDS);
            assertTrue(rootOutcome.isSuccess());
            assertEquals("root-done", rootOutcome.output());
            assertFalse(cancelledRemoteSessions.contains(rootOutcome.remoteSessionId()));
        } finally {
            rootRelease.countDown();
            childRelease.countDown();
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void restoreReappliesDefaultModelAndSurvivesModelSwitchFailure() {
        List<AcpSchema.SetSessionConfigOptionRequest> switches = new CopyOnWriteArrayList<>();
        AtomicBoolean switchFails = new AtomicBoolean(false);
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        InMemoryBindings bindings = new InMemoryBindings(
                new AcpRemoteSession(101L, "codex", BOUND_REMOTE_SESSION, "/repo"),
                new AcpRemoteSession(102L, "codex", "remote-sess-second", "/repo"));

        AcpSchema.SessionCapabilities sessionCaps = new AcpSchema.SessionCapabilities(
                null, null, Map.of(), null, null, null);
        AcpSchema.AgentCapabilities agentCaps = new AcpSchema.AgentCapabilities(
                true, sessionCaps, null, null, null);

        StdioAcpClient client = client(bindings, peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok(agentCaps))
                    .resumeSessionHandler(req -> new AcpSchema.ResumeSessionResponse(
                            null, List.of(modelSelect("placeholder-model"))))
                    .newSessionHandler(req -> new AcpSchema.NewSessionResponse(
                            "remote-sess-created", null, List.of(modelSelect("placeholder-model"))))
                    .setSessionConfigOptionHandler(req -> {
                        if (switchFails.get()) {
                            throw new IllegalStateException("模型暂不可用");
                        }
                        switches.add(req);
                        return new AcpSchema.SetSessionConfigOptionResponse(
                                List.of(modelSelect("preferred-model")));
                    })
                    .promptHandler((req, ctx) -> AcpSchema.PromptResponse.endTurn())
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        });

        try {
            AcpPeer configured = peer().toBuilder().defaultModel("preferred-model").build();
            AcpClient.PromptOutcome restored = client.prompt(command(101L, configured));

            assertTrue(restored.isSuccess());
            assertEquals(AcpClient.SessionContinuity.RESTORED, restored.continuity());
            assertEquals(1, switches.size(), "续接回来的会话模型与默认模型不一致时必须补下发");
            assertEquals(BOUND_REMOTE_SESSION, switches.getFirst().sessionId());
            assertEquals("preferred-model", switches.getFirst().value());

            AcpClient.PromptOutcome created = client.prompt(command(103L, configured));

            assertTrue(created.isSuccess());
            assertEquals(AcpClient.SessionContinuity.CREATED, created.continuity());
            assertEquals(2, switches.size(), "新建会话的默认模型下发不得因续接路径的改动而丢失");
            assertEquals("remote-sess-created", switches.get(1).sessionId());
            assertEquals("preferred-model", switches.get(1).value());

            switchFails.set(true);
            AcpClient.PromptOutcome degraded = client.prompt(command(102L, configured));

            assertTrue(degraded.isSuccess(), "默认模型补发失败不得把已续上的会话判成续接失败");
            assertEquals(AcpClient.SessionContinuity.RESTORED, degraded.continuity());
            assertEquals("remote-sess-second", degraded.remoteSessionId());
        } finally {
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void rebuiltLostClearsStalePointerSoRetryIsFreshInsteadOfReannouncingLoss() {
        AtomicInteger newSessionCount = new AtomicInteger();
        AtomicInteger promptAttempt = new AtomicInteger();
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        InMemoryBindings bindings = new InMemoryBindings(
                new AcpRemoteSession(101L, "codex", BOUND_REMOTE_SESSION, "/repo"));

        StdioAcpClient client = client(bindings, peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok())
                    .newSessionHandler(req -> new AcpSchema.NewSessionResponse(
                            "remote-sess-" + newSessionCount.incrementAndGet(), null, null))
                    .promptHandler((req, ctx) -> {
                        if (promptAttempt.incrementAndGet() == 1) {
                            throw new RuntimeException("boom");
                        }
                        ctx.sendMessage("ok");
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        });

        try {
            assertThrows(RuntimeException.class, () -> client.prompt(command(101L, peer())));
            assertTrue(bindings.find(101L, "codex").isEmpty(),
                    "续不上的旧指针必须当场作废，不能等新会话首轮成功才覆盖");

            AcpClient.PromptOutcome retry = client.prompt(command(101L, peer()));

            assertTrue(retry.isSuccess());
            assertEquals(AcpClient.SessionContinuity.CREATED, retry.continuity(),
                    "旧指针作废后重试是一次全新会话，不再重复命中失效指针、重复提示会话重建");
            assertEquals("remote-sess-2", bindings.find(101L, "codex").orElseThrow().remoteSessionId());
        } finally {
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    private static StdioAcpClient client(AcpRemoteSessionRepository bindings,
                                         StdioAcpClient.TransportFactory transport) {
        return new StdioAcpClient(null, bindings, transport, Duration.ofSeconds(10));
    }

    private static AcpPeer peer() {
        return AcpPeer.builder()
                .peerKey("codex")
                .name("Codex")
                .command("npx")
                .args(List.of("-y", "@agentclientprotocol/codex-acp"))
                .build();
    }

    private static AcpClient.PromptCommand command(long sessionId, AcpPeer peer) {
        return new AcpClient.PromptCommand(sessionId, 201L, 301L, peer, "/repo", "继续");
    }

    private static AcpSchema.SessionConfigSelect modelSelect(String currentValue) {
        return new AcpSchema.SessionConfigSelect(
                AcpSchema.SessionConfigOptionCategory.MODEL, "Model", currentValue,
                List.of(new AcpSchema.SessionConfigSelectOption("preferred-model", "Preferred"),
                        new AcpSchema.SessionConfigSelectOption("placeholder-model", "Placeholder")));
    }

    private static final class InMemoryBindings implements AcpRemoteSessionRepository {
        private final Map<String, AcpRemoteSession> store = new ConcurrentHashMap<>();

        private InMemoryBindings(AcpRemoteSession... initial) {
            for (AcpRemoteSession session : initial) {
                save(session);
            }
        }

        private static String key(long ownerSessionId, String peerKey) {
            return ownerSessionId + ":" + peerKey;
        }

        @Override
        public Optional<AcpRemoteSession> find(long ownerSessionId, String peerKey) {
            return Optional.ofNullable(store.get(key(ownerSessionId, peerKey)));
        }

        @Override
        public void save(AcpRemoteSession session) {
            store.put(key(session.ownerSessionId(), session.peerKey()), session);
        }

        @Override
        public void delete(long ownerSessionId, String peerKey) {
            store.remove(key(ownerSessionId, peerKey));
        }

        @Override
        public void deleteByPeerKey(String peerKey) {
            store.values().removeIf(s -> peerKey.equals(s.peerKey()));
        }

        @Override
        public void deleteByOwnerSessionIds(Collection<Long> ownerSessionIds) {
            if (ownerSessionIds == null) {
                return;
            }
            store.values().removeIf(s -> ownerSessionIds.contains(s.ownerSessionId()));
        }
    }
}
