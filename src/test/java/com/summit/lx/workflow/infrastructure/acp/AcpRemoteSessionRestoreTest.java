package com.summit.lx.workflow.infrastructure.acp;

import com.agentclientprotocol.sdk.agent.AcpAgent;
import com.agentclientprotocol.sdk.agent.AcpSyncAgent;
import com.agentclientprotocol.sdk.agent.transport.InMemoryTransportPair;
import com.agentclientprotocol.sdk.spec.AcpSchema;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.acp.domain.AcpRemoteSession;
import com.summit.lx.acp.domain.AcpRemoteSessionRepository;
import com.summit.lx.workflow.application.acp.LostSessionHistoryReplay;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 远端会话续接与重建：绑定了远端会话的会话必须优先续接，续不上才重建并补历史摘要。
 *
 * <p>这三条断言守的是同一个事实：{@code remoteSessionId} 不在进程内存里也可以拿到 —— 会话池是缓存，
 * 绑定才是依据。没有它，子进程被回收一次就等于换了一张白纸，而用户完全看不出来。</p>
 */
class AcpRemoteSessionRestoreTest {

    private static final String BOUND_REMOTE_SESSION = "remote-sess-bound";

    @Test
    void reusesBoundRemoteSessionWhenPeerSupportsLoad() {
        AtomicInteger loadCount = new AtomicInteger();
        AtomicInteger newSessionCount = new AtomicInteger();
        List<String> promptedSessions = new CopyOnWriteArrayList<>();
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        RecordingBindings bindings = new RecordingBindings(
                new AcpRemoteSession(101L, "codex", BOUND_REMOTE_SESSION, "/repo"));

        StdioAcpClient client = client(bindings, ReplayResultStub.summary("摘要-text"), peer -> {
            InMemoryTransportPair pair = InMemoryTransportPair.create();
            AcpSyncAgent agent = AcpAgent.sync(pair.agentTransport())
                    .initializeHandler(req -> AcpSchema.InitializeResponse.ok(
                            AcpSchema.AgentCapabilities.builder().loadSession(true).build()))
                    .loadSessionHandler(req -> {
                        loadCount.incrementAndGet();
                        return new AcpSchema.LoadSessionResponse(null);
                    })
                    .newSessionHandler(req -> {
                        newSessionCount.incrementAndGet();
                        return new AcpSchema.NewSessionResponse("remote-sess-new", null, null);
                    })
                    .promptHandler((req, ctx) -> {
                        promptedSessions.add(req.sessionId());
                        ctx.sendMessage("reply");
                        return AcpSchema.PromptResponse.endTurn();
                    })
                    .build();
            agent.start();
            spawned.add(agent);
            return pair.clientTransport();
        });

        try {
            AcpClient.PromptOutcome outcome = client.prompt(command(peer()));

            assertTrue(outcome.isSuccess());
            assertEquals(BOUND_REMOTE_SESSION, outcome.remoteSessionId(), "续接成功就必须用绑定的远端会话");
            assertEquals(1, loadCount.get());
            assertEquals(0, newSessionCount.get(), "续接成功不得再新建远端会话");
            assertEquals(List.of(BOUND_REMOTE_SESSION), promptedSessions);
            assertEquals(BOUND_REMOTE_SESSION, bindings.saved.getFirst().remoteSessionId(),
                    "绑定必须记下真正生效的远端会话");
        } finally {
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    @Test
    void rebuildsAndPutsHistorySummaryIntoTheFirstPromptWhenLoadIsUnsupported() {
        AtomicInteger newSessionCount = new AtomicInteger();
        List<String> prompts = new CopyOnWriteArrayList<>();
        List<AcpSyncAgent> spawned = new CopyOnWriteArrayList<>();
        RecordingBindings bindings = new RecordingBindings(
                new AcpRemoteSession(101L, "codex", BOUND_REMOTE_SESSION, "/repo"));

        StdioAcpClient client = client(bindings, ReplayResultStub.summary("上次在改 Registry 登记"), peer -> {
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
            AcpClient.PromptOutcome outcome = client.prompt(command(peer()));

            assertTrue(outcome.isSuccess());
            assertEquals(1, newSessionCount.get(), "续不上只能重建远端会话");
            assertEquals("remote-sess-new", bindings.saved.getFirst().remoteSessionId(), "绑定必须跟着新会话更新");
            String prompt = prompts.getFirst();
            assertTrue(prompt.startsWith(StdioAcpClient.HISTORY_SUMMARY_HEADER),
                    () -> "摘要必须作为最高优先级的独立段落放在首轮最前，实际：" + prompt);
            assertTrue(prompt.contains("上次在改 Registry 登记"), () -> "摘要正文丢失：" + prompt);
            assertTrue(prompt.endsWith("继续"), () -> "用户这一轮的原话不能被摘要顶掉：" + prompt);
        } finally {
            client.shutdown();
            spawned.forEach(AcpSyncAgent::close);
        }
    }

    private static StdioAcpClient client(AcpRemoteSessionRepository bindings,
                                         LostSessionHistoryReplay replay,
                                         StdioAcpClient.TransportFactory transport) {
        return new StdioAcpClient(null, bindings, replay, transport, Duration.ofSeconds(10));
    }

    private static AcpPeer peer() {
        return AcpPeer.builder()
                .peerKey("codex")
                .name("Codex")
                .command("npx")
                .args(List.of("-y", "@agentclientprotocol/codex-acp"))
                .build();
    }

    private static AcpClient.PromptCommand command(AcpPeer peer) {
        return new AcpClient.PromptCommand(101L, 201L, 301L, peer, "/repo", "继续");
    }

    /** 只记一次写入的绑定仓储：用例只需知道「读到了哪条绑定」与「写回了什么」。 */
    private static final class RecordingBindings implements AcpRemoteSessionRepository {
        private final Optional<AcpRemoteSession> existing;
        private final List<AcpRemoteSession> saved = new ArrayList<>();

        private RecordingBindings(AcpRemoteSession existing) {
            this.existing = Optional.ofNullable(existing);
        }

        @Override
        public Optional<AcpRemoteSession> find(long ownerSessionId, String peerKey) {
            return existing;
        }

        @Override
        public void save(AcpRemoteSession session) {
            saved.add(session);
        }

        @Override
        public void deleteByPeerKey(String peerKey) {
        }

        @Override
        public void deleteByOwnerSessionIds(java.util.Collection<Long> ownerSessionIds) {
        }
    }

    /** 历史回放桩：直接给出摘要文本，用来观察它被放到哪去了。 */
    private record ReplayResultStub(LostSessionHistoryReplay.ReplayResult result)
            implements LostSessionHistoryReplay {

        private static ReplayResultStub summary(String text) {
            return new ReplayResultStub(LostSessionHistoryReplay.ReplayResult.of(text));
        }

        @Override
        public ReplayResult replay(ReplayRequest request) {
            return result;
        }
    }
}
