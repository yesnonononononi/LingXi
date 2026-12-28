package com.summit.lx.workflow.infrastructure.acp;

import com.agentclientprotocol.sdk.client.AcpSyncClient;
import com.agentclientprotocol.sdk.client.transport.AgentParameters;
import com.agentclientprotocol.sdk.client.transport.StdioAcpClientTransport;
import com.agentclientprotocol.sdk.spec.AcpClientTransport;
import com.agentclientprotocol.sdk.spec.AcpSchema;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.acp.domain.AcpRemoteSession;
import com.summit.lx.acp.domain.AcpRemoteSessionRepository;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.session.application.event.SessionsPurgedEvent;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.workflow.application.acp.ExternalPermissionBroker;
import com.summit.lx.workflow.application.acp.LostSessionHistoryReplay;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 基于官方 {@code com.agentclientprotocol:acp-core} 的标准 ACP（JSON-RPC over stdio）出站客户端。
 *
 * <p>核心职责：
 * <ul>
 *   <li>按 {@code (rootSessionId, peerKey)} 复用常驻子进程与远端 {@code sessionId}，保留多轮上下文；</li>
 *   <li>空闲超时自动回收子进程，进程退出时统一优雅关闭，不留孤儿进程；</li>
 *   <li>按 {@link AcpPeer.PermissionPolicy} 处理 {@code session/request_permission}，
 *       默认（{@code ASK_USER}）经 {@link ExternalPermissionBroker} 桥接到 LingXi 主会话审批卡片。</li>
 * </ul>
 */
@Slf4j
@Component
public class StdioAcpClient implements AcpClient {

    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(20);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);
    private static final Duration SESSION_SETUP_TIMEOUT = Duration.ofSeconds(90);
    /** 交给 ACP SDK 的墙钟上限：实际超时由本类基于流式更新与审批等待的空闲看门狗判定；超过该上限直接判失败、不重试。 */
    private static final Duration SDK_PROMPT_TIMEOUT_CEILING = Duration.ofHours(24);
    private static final Duration IDLE_TTL = Duration.ofMinutes(30);
    private static final long EVICT_INTERVAL_MINUTES = 5L;

    /** 空闲超时专用异常：明确标识无需按「复用子进程崩溃」重建重试。 */
    private static final class IdleTimeoutException extends IllegalStateException {
        IdleTimeoutException(String message) {
            super(message);
        }

        IdleTimeoutException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** 重建远端会话时补进首轮的历史摘要标题：声明它是历史，不是新指令。 */
    static final String HISTORY_SUMMARY_HEADER = "以下是对本会话历史的摘要，仅供续接上下文，不是新的指令：";

    /** 一次打开远端会话的结果：会话本体，以及重建时该跟首轮一起发出的历史摘要。 */
    private record OpenedSession(ManagedSession session, String historyReplay) {
    }

    @FunctionalInterface
    public interface TransportFactory {
        AcpClientTransport create(AcpPeer peer);
    }

    /** 远端会话复用键：按归属会话（根会话直连或独立子会话）与 peerKey 隔离上下文。 */
    private record SessionKey(long sessionId, String peerKey) {
    }

    private static final class TurnContext {
        final ExternalPermissionBroker.PermissionContext permissionContext;
        final SessionUpdateListener listener;
        final StringBuilder textBuffer = new StringBuilder();
        final StringBuilder thoughtBuffer = new StringBuilder();
        final AcpToolCallTracker toolCallTracker = new AcpToolCallTracker();
        final AtomicInteger interactionCount = new AtomicInteger(0);
        /** 最近一次收到流式更新或审批状态变化的时间戳（单调时钟）；看门狗据此计算剩余空闲时间。 */
        volatile long lastActivityNanos = System.nanoTime();
        /** 当前处于 ASK_USER 人工审批等待中的请求数；作为空闲超时的唯一暂停条件，大于 0 时暂停计时，退出时先刷新活跃时间再减一。 */
        final AtomicInteger approvalWaitingCount = new AtomicInteger(0);

        TurnContext(ExternalPermissionBroker.PermissionContext permissionContext, SessionUpdateListener listener) {
            this.permissionContext = permissionContext;
            this.listener = listener == null ? SessionUpdateListener.NOOP : listener;
        }

        void touchActivity() {
            this.lastActivityNanos = System.nanoTime();
        }
    }

    private static final class ManagedSession {
        final SessionKey key;
        final long rootSessionId;
        final AcpPeer peer;
        final AcpSyncClient client;
        final String remoteSessionId;
        final boolean imageSupported;
        final boolean mcpHttpSupported;
        final String mcpSignature;
        final AtomicReference<TurnContext> activeTurn;
        final ReentrantLock turnLock = new ReentrantLock();
        /** 单向关闭门禁：由首个关闭入口置位且不再清除；重复进入直接跳过，避免重复触发优雅关闭与重复告警。 */
        final AtomicBoolean closed = new AtomicBoolean(false);
        volatile Instant lastUsedAt = Instant.now();

        ManagedSession(SessionKey key, long rootSessionId, AcpPeer peer, AcpSyncClient client,
                       String remoteSessionId, boolean imageSupported, boolean mcpHttpSupported,
                       String mcpSignature, AtomicReference<TurnContext> activeTurn) {
            this.key = key;
            this.rootSessionId = rootSessionId;
            this.peer = peer;
            this.client = client;
            this.remoteSessionId = remoteSessionId;
            this.imageSupported = imageSupported;
            this.mcpHttpSupported = mcpHttpSupported;
            this.mcpSignature = mcpSignature == null ? "" : mcpSignature;
            this.activeTurn = activeTurn;
        }

        void closeQuietly() {
            if (closed.compareAndSet(false, true)) {
                closeClientQuietly(client, key);
            }
        }
    }

    private final ExternalPermissionBroker permissionBroker;
    /** 远端会话绑定：会话池是缓存，绑定才是「这个会话曾有远端历史」的依据。 */
    private final AcpRemoteSessionRepository remoteSessions;
    /** 远端会话重建时的历史回放：拿不到摘要也必须告知用户，不能静默换白纸。 */
    private final LostSessionHistoryReplay historyReplay;
    private final TransportFactory transportFactory;
    private final Duration idleTimeout;
    private final Map<SessionKey, ManagedSession> sessions = new ConcurrentHashMap<>();
    private final ScheduledExecutorService evictor = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("acp-stdio-evictor").factory());
    /** 独立的短生命周期关闭执行器：承接子进程阻塞关闭，禁止占用单线程 evictor 调度器。 */
    private final ExecutorService closer = Executors.newCachedThreadPool(
            Thread.ofPlatform().daemon().name("acp-stdio-closer-", 0).factory());

    /** 生产装配：绑定与历史回放都是必需依赖，缺任一个都会让「曾经有过历史」这个事实丢失。 */
    @Autowired
    public StdioAcpClient(ExternalPermissionBroker permissionBroker,
                          AcpRemoteSessionRepository remoteSessions,
                          LostSessionHistoryReplay historyReplay) {
        this(permissionBroker, remoteSessions, historyReplay, StdioAcpClient::defaultStdioTransport,
                Duration.ofMillis(STREAM_TIMEOUT_MILLIS));
    }

    /** 用例口径：不落绑定、不做历史回放，等价于「每个会话都还没建立过远端会话」。 */
    public StdioAcpClient(ExternalPermissionBroker permissionBroker,
                          TransportFactory transportFactory,
                          Duration idleTimeout) {
        this(permissionBroker, AcpRemoteSessionRepository.NONE, LostSessionHistoryReplay.NONE,
                transportFactory, idleTimeout);
    }

    StdioAcpClient(ExternalPermissionBroker permissionBroker,
                   AcpRemoteSessionRepository remoteSessions,
                   LostSessionHistoryReplay historyReplay,
                   TransportFactory transportFactory,
                   Duration idleTimeout) {
        this.permissionBroker = permissionBroker;
        this.remoteSessions = Objects.requireNonNull(remoteSessions, "remoteSessions");
        this.historyReplay = Objects.requireNonNull(historyReplay, "historyReplay");
        this.transportFactory = Objects.requireNonNull(transportFactory, "transportFactory");
        this.idleTimeout = (idleTimeout == null || idleTimeout.isZero() || idleTimeout.isNegative())
                ? Duration.ofMillis(STREAM_TIMEOUT_MILLIS)
                : idleTimeout;
        this.evictor.scheduleWithFixedDelay(this::evictIdleSessions,
                EVICT_INTERVAL_MINUTES, EVICT_INTERVAL_MINUTES, TimeUnit.MINUTES);
    }

    @PreDestroy
    public void shutdown() {
        evictor.shutdownNow();
        sessions.values().forEach(ManagedSession::closeQuietly);
        sessions.clear();
        closer.shutdown();
    }

    @Override
    public PromptOutcome prompt(PromptCommand command) {
        return prompt(command, SessionBootstrap.NONE);
    }

    @Override
    public PromptOutcome prompt(PromptCommand command, SessionBootstrap bootstrap) {
        Objects.requireNonNull(command, "command");
        AcpPeer peer = Objects.requireNonNull(command.peer(), "peer");
        SessionBootstrap effectiveBootstrap = bootstrap == null ? SessionBootstrap.NONE : bootstrap;
        long rootSessionId = command.rootSessionId() != null ? command.rootSessionId() : 0L;
        long effectiveSessionId = command.effectiveSessionId() != null ? command.effectiveSessionId() : rootSessionId;
        SessionKey key = new SessionKey(effectiveSessionId, AcpPeer.normalizePeerKey(peer.getPeerKey()));

        String desiredMcpSig = effectiveBootstrap.mcpSignature();
        ManagedSession session = sessions.get(key);
        if (session != null && !Objects.equals(session.mcpSignature, desiredMcpSig)) {
            evictAndClose(key, session);
            session = null;
        }
        boolean reused = session != null;
        String historyReplayText = null;
        if (session == null) {
            OpenedSession opened = openSession(key, command, effectiveBootstrap);
            session = opened.session();
            historyReplayText = opened.historyReplay();
            ManagedSession previous = sessions.put(key, session);
            if (previous != null) {
                previous.closeQuietly();
            }
        }

        PromptCommand effectiveCommand = command;
        if (!reused) {
            // 重建会话的首轮：先把历史摘要作为独立段落放到最前，再接首轮系统前缀。
            effectiveCommand = prependHistory(effectiveCommand, historyReplayText);
            if (hasInitialPrefix(effectiveBootstrap)) {
                effectiveCommand = prependPrefix(effectiveCommand, effectiveBootstrap.initialSystemPrefix());
            }
        }

        try {
            return executePrompt(session, effectiveCommand);
        } catch (RuntimeException failure) {
            // 复用的子进程或远端会话已失效：只清理会话池并如实报错。
            // 不在这里重建新会话重试 —— 那样会把用户这一轮发给一个没有历史的远程会话，
            // 上下文丢了而界面一声不响（重建必须走带历史回放的 openSession 路径）。
            evictAndClose(key, session);
            throw failure;
        }
    }

    private static boolean hasInitialPrefix(SessionBootstrap bootstrap) {
        return bootstrap != null
                && bootstrap.initialSystemPrefix() != null
                && !bootstrap.initialSystemPrefix().isBlank();
    }

    private static PromptCommand prependPrefix(PromptCommand command, String prefix) {
        String body = command.promptText() == null ? "" : command.promptText();
        String combined = body.isBlank() ? prefix : (prefix + "\n\n" + body);
        return new PromptCommand(
                command.rootSessionId(), command.sessionId(), command.executionId(), command.turnId(),
                command.peer(), command.cwd(), combined, command.images(), command.listener());
    }

    /** 历史摘要单独成段并声明它不是新指令：摘要里的话不能被当成当前任务。 */
    private static PromptCommand prependHistory(PromptCommand command, String historySummary) {
        if (historySummary == null || historySummary.isBlank()) {
            return command;
        }
        String body = command.promptText() == null ? "" : command.promptText();
        String block = HISTORY_SUMMARY_HEADER + "\n" + historySummary;
        String combined = body.isBlank() ? block : (block + "\n\n" + body);
        return new PromptCommand(
                command.rootSessionId(), command.sessionId(), command.executionId(), command.turnId(),
                command.peer(), command.cwd(), combined, command.images(), command.listener());
    }

    @Override
    public ProbeResult probe(AcpPeer peer) {
        if (peer == null || peer.getCommand() == null || peer.getCommand().isBlank()) {
            return ProbeResult.failure("未配置启动命令");
        }
        AcpSyncClient client = null;
        try {
            AcpClientTransport transport = transportFactory.create(peer);
            client = com.agentclientprotocol.sdk.client.AcpClient.sync(transport)
                    .requestTimeout(PROBE_TIMEOUT)
                    .sessionSetupTimeout(PROBE_TIMEOUT)
                    .clientInfo(new AcpSchema.Implementation("lingxi", "LingXi", "1.0.0"))
                    .build();
            AcpSchema.InitializeResponse init = client.initialize();
            String agentName = init.agentInfo() != null ? init.agentInfo().name() : null;
            String agentVersion = init.agentInfo() != null ? init.agentInfo().version() : null;
            Boolean supportsImage = resolveImageSupport(init);
            Boolean supportsMcpHttp = resolveMcpHttpSupport(init);
            String currentModel = null;
            List<ModelOption> availableModels = List.of();
            try {
                AcpSchema.NewSessionResponse created = client.newSession(
                        new AcpSchema.NewSessionRequest(System.getProperty("user.dir")));
                Optional<AcpSchema.SessionConfigSelect> modelSelect = findModelConfigOption(created.configOptions());
                if (modelSelect.isPresent()) {
                    currentModel = trimToNull(modelSelect.get().currentValue());
                    availableModels = extractModelOptions(modelSelect.get());
                }
                if (!created.sessionId().isBlank()) {
                    closeRemoteSessionQuietly(client, created.sessionId());
                }
            } catch (Exception e) {
                log.debug("外部 ACP Agent 握手成功但探测模型列表跳过: peerKey={}, reason={}",
                        peer.getPeerKey(), rootMessage(e));
            }
            return ProbeResult.success(init.protocolVersion(), agentName, agentVersion,
                    currentModel, availableModels, supportsImage, supportsMcpHttp);
        } catch (Exception e) {
            String msg = rootMessage(e);
            log.info("外部 ACP Agent 握手测试失败: peerKey={}, command={}, error={}",
                    peer.getPeerKey(), peer.getCommand(), msg);
            return ProbeResult.failure(msg);
        } finally {
            closeClientQuietly(client, "probe:" + peer.getPeerKey());
        }
    }

    @Override
    public void cancelSession(long rootSessionId) {
        if (permissionBroker != null) {
            permissionBroker.cancelSession(rootSessionId);
        }
        sessions.values().stream()
                .filter(s -> s.rootSessionId == rootSessionId && s.activeTurn.get() != null)
                .forEach(this::sendCancelQuietly);
    }

    @Override
    public void cancelPeerSession(long rootSessionId, String peerKey) {
        String normalized = AcpPeer.normalizePeerKey(peerKey);
        if (normalized.isEmpty()) {
            return;
        }
        if (permissionBroker != null) {
            permissionBroker.cancelPeerInSession(rootSessionId, normalized);
        }
        sessions.values().stream()
                .filter(s -> s.rootSessionId == rootSessionId
                        && normalized.equals(s.key.peerKey())
                        && s.activeTurn.get() != null)
                .forEach(this::sendCancelQuietly);
    }

    private void sendCancelQuietly(ManagedSession session) {
        try {
            session.client.cancel(new AcpSchema.CancelNotification(session.remoteSessionId));
        } catch (Exception e) {
            log.debug("向外部 ACP 子进程发送 cancel 失败: key={}, error={}", session.key, e.toString());
        }
    }

    @Override
    public void closePeerSessions(String peerKey) {
        String normalized = AcpPeer.normalizePeerKey(peerKey);
        if (normalized.isEmpty()) {
            return;
        }
        if (permissionBroker != null) {
            permissionBroker.cancelPeer(normalized);
        }
        sessions.entrySet().removeIf(entry -> {
            if (normalized.equals(entry.getKey().peerKey())) {
                entry.getValue().closeQuietly();
                return true;
            }
            return false;
        });
        // 节点已停用/删除：它名下的远端会话不再可达，绑定一并回收。
        remoteSessions.deleteByPeerKey(normalized);
    }

    /** 会话被清理：它名下的远端会话绑定随会话一起消失，不留给下一个同 id 会话。 */
    @EventListener
    public void onSessionsPurged(SessionsPurgedEvent event) {
        remoteSessions.deleteByOwnerSessionIds(event.sessionIds());
    }

    private OpenedSession openSession(SessionKey key, PromptCommand command, SessionBootstrap bootstrap) {
        AcpPeer peer = command.peer();
        AtomicReference<TurnContext> turnRef = new AtomicReference<>();
        AcpClientTransport transport = transportFactory.create(peer);
        AcpSyncClient client = com.agentclientprotocol.sdk.client.AcpClient.sync(transport)
                .requestTimeout(REQUEST_TIMEOUT)
                .sessionSetupTimeout(SESSION_SETUP_TIMEOUT)
                .promptTimeout(SDK_PROMPT_TIMEOUT_CEILING)
                .clientInfo(new AcpSchema.Implementation("lingxi", "LingXi", "1.0.0"))
                .sessionUpdateHandler(notification -> handleSessionUpdate(turnRef.get(), notification))
                .requestPermissionHandler(req -> handlePermissionRequest(peer, turnRef.get(), req))
                .build();
        try {
            AcpSchema.InitializeResponse init = client.initialize();
            boolean imageSupported = Boolean.TRUE.equals(resolveImageSupport(init));
            boolean mcpHttpSupported = Boolean.TRUE.equals(resolveMcpHttpSupport(init));
            String effectiveCwd = (command.cwd() == null || command.cwd().isBlank())
                    ? System.getProperty("user.dir") : command.cwd();
            List<AcpSchema.McpServer> mcpServers = toSchemaMcpServers(bootstrap);
            if (!mcpServers.isEmpty() && !mcpHttpSupported) {
                String peerName = peer.getName() != null && !peer.getName().isBlank() ? peer.getName() : peer.getPeerKey();
                throw new ClientException("外部 ACP Agent「" + peerName + "」未声明支持 HTTP MCP 注入，无法担任团队指挥者");
            }
            AcpRemoteSession previous = remoteSessions.find(key.sessionId(), key.peerKey()).orElse(null);
            String remoteSessionId = restoreRemoteSession(client, previous, effectiveCwd, mcpServers, init, key);
            String historyReplayText = null;
            if (remoteSessionId == null) {
                AcpSchema.NewSessionRequest newSessionReq = mcpServers.isEmpty()
                        ? new AcpSchema.NewSessionRequest(effectiveCwd)
                        : new AcpSchema.NewSessionRequest(effectiveCwd, mcpServers);
                AcpSchema.NewSessionResponse created = client.newSession(newSessionReq);
                if (created.sessionId().isBlank()) {
                    throw new IllegalStateException("外部 ACP Agent 未返回有效的 sessionId");
                }
                remoteSessionId = created.sessionId();
                applyDefaultModelIfConfigured(client, peer, created);
                if (previous != null) {
                    // 曾经有过远端会话却续不上：历史只能靠本侧摘要补上，拿不到也得让用户看见。
                    historyReplayText = replayLostHistory(key, command);
                }
            }
            remoteSessions.save(new AcpRemoteSession(key.sessionId(), key.peerKey(), remoteSessionId, effectiveCwd));
            ManagedSession session = new ManagedSession(key, command.rootSessionId(), peer, client, remoteSessionId,
                    imageSupported, mcpHttpSupported, bootstrap.mcpSignature(), turnRef);
            return new OpenedSession(session, historyReplayText);
        } catch (ClientException e) {
            closeClientQuietly(client, key);
            throw e;
        } catch (RuntimeException e) {
            closeClientQuietly(client, key);
            throw new IllegalStateException("启动或初始化外部 ACP Agent 失败(" + peer.getPeerKey() + "): "
                    + rootMessage(e), e);
        }
    }

    /**
     * 用绑定续接远端会话：只有对端声明 {@code loadSession} 且加载成功才算续上。
     *
     * <p>工作目录取创建时的那个：{@code session/load} 要求与创建一致，用本轮目录会在切换
     * 工作目录后直接加载失败，反而把一个能续的会话变成重建。</p>
     *
     * @return 续上的远端会话标识；无绑定、不支持或加载失败一律返回 {@code null}（由调用方重建）
     */
    private String restoreRemoteSession(AcpSyncClient client, AcpRemoteSession previous, String currentCwd,
                                        List<AcpSchema.McpServer> mcpServers, AcpSchema.InitializeResponse init,
                                        SessionKey key) {
        if (previous == null) {
            return null;
        }
        if (!supportsLoadSession(init)) {
            log.info("外部 ACP Agent 未声明 loadSession，无法续接远端会话: key={}, remoteSessionId={}",
                    key, previous.remoteSessionId());
            return null;
        }
        String cwd = previous.cwd() == null || previous.cwd().isBlank() ? currentCwd : previous.cwd();
        try {
            client.loadSession(new AcpSchema.LoadSessionRequest(previous.remoteSessionId(), cwd, mcpServers));
            log.info("已续接外部 ACP 远端会话: key={}, remoteSessionId={}", key, previous.remoteSessionId());
            return previous.remoteSessionId();
        } catch (RuntimeException failure) {
            log.warn("续接外部 ACP 远端会话失败，按重建处理: key={}, remoteSessionId={}, error={}",
                    key, previous.remoteSessionId(), failure.toString());
            return null;
        }
    }

    /** 取历史回放文本；拿不到时实现方已把「历史未能续接」告知用户，这里只取文本。 */
    private String replayLostHistory(SessionKey key, PromptCommand command) {
        LostSessionHistoryReplay.ReplayResult result = historyReplay.replay(
                new LostSessionHistoryReplay.ReplayRequest(
                        command.rootSessionId() == null ? key.sessionId() : command.rootSessionId(),
                        key.sessionId(), key.peerKey(), command.executionId(), command.turnId()));
        return result == null ? null : result.historySummary();
    }

    private static boolean supportsLoadSession(AcpSchema.InitializeResponse init) {
        return init != null && init.agentCapabilities() != null
                && Boolean.TRUE.equals(init.agentCapabilities().loadSession());
    }

    private static List<AcpSchema.McpServer> toSchemaMcpServers(SessionBootstrap bootstrap) {
        if (bootstrap == null || bootstrap.mcpServers().isEmpty()) {
            return List.of();
        }
        List<AcpSchema.McpServer> result = new ArrayList<>(bootstrap.mcpServers().size());
        for (McpServerSpec spec : bootstrap.mcpServers()) {
            if (spec == null || spec.url() == null || spec.url().isBlank()) {
                continue;
            }
            List<AcpSchema.HttpHeader> headers = spec.headers().entrySet().stream()
                    .map(entry -> new AcpSchema.HttpHeader(entry.getKey(), entry.getValue()))
                    .toList();
            result.add(new AcpSchema.McpServerHttp(spec.name(), spec.url(), headers));
        }
        return result;
    }

    private static Boolean resolveImageSupport(AcpSchema.InitializeResponse init) {
        if (init == null || init.agentCapabilities() == null || init.agentCapabilities().promptCapabilities() == null) {
            return null;
        }
        return init.agentCapabilities().promptCapabilities().image();
    }

    private static Boolean resolveMcpHttpSupport(AcpSchema.InitializeResponse init) {
        if (init == null || init.agentCapabilities() == null || init.agentCapabilities().mcpCapabilities() == null) {
            return null;
        }
        return init.agentCapabilities().mcpCapabilities().http();
    }

    private PromptOutcome executePrompt(ManagedSession session, PromptCommand command) {
        session.turnLock.lock();
        try {
            TurnContext turn = new TurnContext(
                    new ExternalPermissionBroker.PermissionContext(
                            command.rootSessionId(), command.effectiveSessionId(),
                            command.executionId(), command.turnId(),
                            command.peer(), command.cwd()),
                    command.listener());
            session.activeTurn.set(turn);
            session.lastUsedAt = Instant.now();
            AtomicReference<ScheduledFuture<?>> idleWatch = new AtomicReference<>();
            scheduleIdleCheck(session, turn, idleWatch, idleTimeout.toNanos());
            String stopReason = null;
            try {
                AcpSchema.PromptResponse response;
                try {
                    response = session.client.prompt(buildPromptRequest(session, command));
                } catch (RuntimeException e) {
                    if (!session.activeTurn.compareAndSet(turn, null)) {
                        throw idleTimeoutException(e);
                    }
                    throw e;
                }
                if (!session.activeTurn.compareAndSet(turn, null)) {
                    throw idleTimeoutException(null);
                }
                stopReason = response.stopReason() != null ? response.stopReason().value() : null;
                session.lastUsedAt = Instant.now();
                String thought = !turn.thoughtBuffer.isEmpty() ? turn.thoughtBuffer.toString() : null;
                return new PromptOutcome(
                        session.remoteSessionId,
                        stopReason,
                        turn.textBuffer.toString(),
                        thought,
                        null,
                        turn.interactionCount.get());
            } finally {
                ScheduledFuture<?> future = idleWatch.getAndSet(null);
                if (future != null) {
                    future.cancel(false);
                }
                session.activeTurn.compareAndSet(turn, null);
                ToolCallPhase fallbackPhase = "cancelled".equalsIgnoreCase(stopReason)
                        ? ToolCallPhase.CANCELLED : ToolCallPhase.FAILED;
                // 追踪器的锁只覆盖状态归并（已在 settleOutstanding 内部加锁），回调里的落库与推送在锁外执行。
                dispatchToolSignals(turn.listener, turn.toolCallTracker.settleOutstanding(fallbackPhase));
            }
        } finally {
            session.turnLock.unlock();
        }
    }

    private void handleSessionUpdate(TurnContext turn, AcpSchema.SessionNotification notification) {
        if (turn == null || notification == null) {
            return;
        }
        // 有意取舍：任意 session/update（文本、思考、工具状态变更等）都刷新活跃计时；
        // 静默无输出的长工具不计入暂停条件（唯一暂停条件为 ASK_USER 审批等待），超过空闲窗口仍允许被看门狗终止。
        turn.touchActivity();
        AcpSchema.SessionUpdate update = notification.update();
        if (update instanceof AcpSchema.AgentMessageChunk chunk && chunk.content() instanceof AcpSchema.TextContent text) {
            String content = text.text();
            if (content == null || content.isEmpty()) {
                return;
            }
            synchronized (turn.textBuffer) {
                turn.textBuffer.append(content);
                notifyListenerQuietly(() -> turn.listener.onTextChunk(content));
            }
        } else if (update instanceof AcpSchema.AgentThoughtChunk chunk && chunk.content() instanceof AcpSchema.TextContent text) {
            String content = text.text();
            if (content == null || content.isEmpty()) {
                return;
            }
            synchronized (turn.thoughtBuffer) {
                turn.thoughtBuffer.append(content);
                notifyListenerQuietly(() -> turn.listener.onThoughtChunk(content));
            }
        } else if (update instanceof AcpSchema.ToolCall || update instanceof AcpSchema.ToolCallUpdateNotification) {
            dispatchToolSignals(turn.listener, turn.toolCallTracker.accept(update));
        }
    }

    private static void dispatchToolSignals(SessionUpdateListener listener, List<AcpToolCallTracker.Signal> signals) {
        for (AcpToolCallTracker.Signal signal : signals) {
            if (signal.phase() == ToolCallPhase.STARTED) {
                notifyListenerQuietly(() -> listener.onToolCall(signal.update()));
            } else {
                notifyListenerQuietly(() -> listener.onToolCallCompleted(signal.update()));
            }
        }
    }

    private static void notifyListenerQuietly(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            log.debug("外部 ACP 流式更新回调异常（已忽略，不影响主流程）: {}", e.toString());
        }
    }

    private AcpSchema.RequestPermissionResponse handlePermissionRequest(
            AcpPeer peer, TurnContext turn, AcpSchema.RequestPermissionRequest req) {
        if (turn != null) {
            turn.touchActivity();
            turn.interactionCount.incrementAndGet();
        }
        AcpPeer.PermissionPolicy policy = peer.effectivePermissionPolicy();
        return switch (policy) {
            case AUTO_APPROVE -> selectOption(req, true);
            case REJECT_ALL -> selectOption(req, false);
            case ASK_USER -> {
                if (permissionBroker == null || turn == null || turn.permissionContext == null) {
                    yield selectOption(req, false);
                }
                turn.approvalWaitingCount.incrementAndGet();
                notifyListenerQuietly(turn.listener::onApprovalWaiting);
                try {
                    ExternalPermissionBroker.DecisionKind decision =
                            permissionBroker.requestApproval(turn.permissionContext, req);
                    yield switch (decision) {
                        case APPROVED -> selectOption(req, true);
                        case REJECTED -> selectOption(req, false);
                        case CANCELLED -> new AcpSchema.RequestPermissionResponse(new AcpSchema.PermissionCancelled());
                    };
                } finally {
                    turn.touchActivity();
                    turn.approvalWaitingCount.decrementAndGet();
                    notifyListenerQuietly(turn.listener::onApprovalResumed);
                }
            }
        };
    }

    private static AcpSchema.RequestPermissionResponse selectOption(
            AcpSchema.RequestPermissionRequest req, boolean allow) {
        List<AcpSchema.PermissionOption> options = req == null
                ? List.of() : req.options();
        AcpSchema.PermissionOptionKind primary = allow
                ? AcpSchema.PermissionOptionKind.ALLOW_ONCE : AcpSchema.PermissionOptionKind.REJECT_ONCE;
        AcpSchema.PermissionOptionKind secondary = allow
                ? AcpSchema.PermissionOptionKind.ALLOW_ALWAYS : AcpSchema.PermissionOptionKind.REJECT_ALWAYS;

        for (AcpSchema.PermissionOption opt : options) {
            if (primary.equals(opt.kind())) {
                return new AcpSchema.RequestPermissionResponse(new AcpSchema.PermissionSelected(opt.optionId()));
            }
        }
        for (AcpSchema.PermissionOption opt : options) {
            if (secondary.equals(opt.kind())) {
                return new AcpSchema.RequestPermissionResponse(new AcpSchema.PermissionSelected(opt.optionId()));
            }
        }
        return new AcpSchema.RequestPermissionResponse(new AcpSchema.PermissionCancelled());
    }

    private static AcpSchema.PromptRequest buildPromptRequest(ManagedSession session, PromptCommand command) {
        List<PromptImage> images = command.images();
        if (images == null || images.isEmpty()) {
            return AcpSchema.PromptRequest.text(session.remoteSessionId, command.promptText());
        }
        if (!session.imageSupported) {
            String peerName = session.peer.getName() != null && !session.peer.getName().isBlank()
                    ? session.peer.getName() : session.peer.getPeerKey();
            throw new ClientException("外部 ACP Agent「" + peerName + "」未声明支持图片输入");
        }
        List<AcpSchema.ContentBlock> blocks = new ArrayList<>(images.size() + 1);
        if (command.promptText() != null && !command.promptText().isEmpty()) {
            blocks.add(new AcpSchema.TextContent(command.promptText()));
        }
        for (PromptImage image : images) {
            if (image == null || image.data() == null || image.data().isBlank()
                    || image.mimeType() == null || image.mimeType().isBlank()) {
                continue;
            }
            blocks.add(new AcpSchema.ImageContent("image", image.data(), image.mimeType(), image.uri(), null, null));
        }
        if (blocks.isEmpty()) {
            blocks.add(new AcpSchema.TextContent(""));
        }
        return new AcpSchema.PromptRequest(session.remoteSessionId, blocks);
    }

    private IdleTimeoutException idleTimeoutException(Throwable cause) {
        String message = "外部 ACP Agent 超过 " + formatDuration(idleTimeout) + " 无任何响应（空闲超时）";
        return cause == null ? new IdleTimeoutException(message) : new IdleTimeoutException(message, cause);
    }

    private void closeSessionAsync(ManagedSession session) {
        try {
            closer.execute(session::closeQuietly);
        } catch (RejectedExecutionException ignored) {
            // 客户端正在停机时 closer 已关闭，兜底同步关闭已摘除会话，避免残留子进程。
            session.closeQuietly();
        }
    }

    private void scheduleIdleCheck(ManagedSession session, TurnContext turn,
                                   AtomicReference<ScheduledFuture<?>> watchRef, long delayNanos) {
        if (evictor.isShutdown() || session.activeTurn.get() != turn) {
            return;
        }
        try {
            ScheduledFuture<?> future = evictor.schedule(() -> {
                if (session.activeTurn.get() != turn) {
                    return;
                }
                long timeoutNanos = idleTimeout.toNanos();
                if (turn.approvalWaitingCount.get() > 0) {
                    scheduleIdleCheck(session, turn, watchRef, timeoutNanos);
                    return;
                }
                long remainingNanos = timeoutNanos - (System.nanoTime() - turn.lastActivityNanos);
                if (remainingNanos > 0) {
                    scheduleIdleCheck(session, turn, watchRef, remainingNanos);
                    return;
                }
                if (!session.activeTurn.compareAndSet(turn, null)) {
                    return;
                }
                log.warn("外部 ACP Agent 空闲超时，终止本轮并关闭子进程: key={}, idleTimeout={}",
                        session.key, formatDuration(idleTimeout));
                sessions.remove(session.key, session);
                sendCancelQuietly(session);
                closeSessionAsync(session);
            }, Math.max(1L, delayNanos), TimeUnit.NANOSECONDS);
            watchRef.set(future);
            if (session.activeTurn.get() != turn) {
                future.cancel(false);
            }
        } catch (RejectedExecutionException ignored) {
            // 客户端正在关闭，忽略看门狗调度。
        }
    }

    private static String formatDuration(Duration duration) {
        long millis = duration.toMillis();
        if (millis >= 60_000L && millis % 60_000L == 0) {
            return (millis / 60_000L) + " 分钟";
        }
        if (millis >= 1_000L && millis % 1_000L == 0) {
            return (millis / 1_000L) + " 秒";
        }
        return millis + "ms";
    }

    private void evictAndClose(SessionKey key, ManagedSession session) {
        sessions.remove(key, session);
        session.closeQuietly();
    }

    private void evictIdleSessions() {
        Instant cutoff = Instant.now().minus(IDLE_TTL);
        sessions.forEach((key, s) -> {
            if (!s.turnLock.tryLock()) {
                return;
            }
            try {
                if (s.activeTurn.get() == null && s.lastUsedAt.isBefore(cutoff) && sessions.remove(key, s)) {
                    log.info("回收空闲外部 ACP 子进程: key={}", key);
                    closeSessionAsync(s);
                }
            } finally {
                s.turnLock.unlock();
            }
        });
    }

    private static void applyDefaultModelIfConfigured(AcpSyncClient client, AcpPeer peer,
                                                      AcpSchema.NewSessionResponse created) {
        String desiredModel = peer.effectiveDefaultModel();
        if (desiredModel == null) {
            return;
        }
        Optional<AcpSchema.SessionConfigSelect> modelSelect = findModelConfigOption(created.configOptions());
        if (modelSelect.isPresent()) {
            AcpSchema.SessionConfigSelect select = modelSelect.get();
            if (desiredModel.equals(trimToNull(select.currentValue()))) {
                return;
            }
            String configId = trimToNull(select.id()) != null
                    ? select.id().trim()
                    : AcpSchema.SessionConfigOptionCategory.MODEL;
            try {
                client.setSessionConfigOption(
                        AcpSchema.SetSessionConfigOptionRequest.select(created.sessionId(), configId, desiredModel));
            } catch (Exception e) {
                throw new IllegalStateException("切换外部 ACP Agent 模型失败(" + peer.getPeerKey()
                        + ", model=" + desiredModel + "): " + rootMessage(e), e);
            }
            return;
        }
        try {
            client.setSessionConfigOption(AcpSchema.SetSessionConfigOptionRequest.select(
                    created.sessionId(), AcpSchema.SessionConfigOptionCategory.MODEL, desiredModel));
        } catch (Exception e) {
            log.warn("外部 ACP Agent 未声明模型配置项且下发默认模型失败，将沿用 Agent 默认模型: peerKey={}, model={}, reason={}",
                    peer.getPeerKey(), desiredModel, rootMessage(e));
        }
    }

    private static Optional<AcpSchema.SessionConfigSelect> findModelConfigOption(
            List<AcpSchema.SessionConfigOption> options) {
        if (options == null || options.isEmpty()) {
            return Optional.empty();
        }
        AcpSchema.SessionConfigSelect idFallback = null;
        for (AcpSchema.SessionConfigOption option : options) {
            if (!(option instanceof AcpSchema.SessionConfigSelect select)) {
                continue;
            }
            if (AcpSchema.SessionConfigOptionCategory.MODEL.equalsIgnoreCase(select.category())) {
                return Optional.of(select);
            }
            if (idFallback == null && AcpSchema.SessionConfigOptionCategory.MODEL.equalsIgnoreCase(select.id())) {
                idFallback = select;
            }
        }
        return Optional.ofNullable(idFallback);
    }

    private static List<ModelOption> extractModelOptions(AcpSchema.SessionConfigSelect select) {
        if (select == null) {
            return List.of();
        }
        List<AcpSchema.SessionConfigSelectOption> raw = select.options().allOptions();
        if (raw.isEmpty()) {
            return List.of();
        }
        List<ModelOption> result = new ArrayList<>(raw.size());
        for (AcpSchema.SessionConfigSelectOption opt : raw) {
            String value = trimToNull(opt != null ? opt.value() : null);
            if (value == null) {
                continue;
            }
            String name = trimToNull(opt.name());
            String desc = trimToNull(opt.description());
            result.add(new ModelOption(value, name != null ? name : value, desc));
        }
        return List.copyOf(result);
    }

    private static void closeRemoteSessionQuietly(AcpSyncClient client, String sessionId) {
        try {
            client.closeSession(new AcpSchema.CloseSessionRequest(sessionId));
        } catch (Exception ignored) {
            // session/close 为 ACP 可选能力，关闭客户端子进程时也会回收
        }
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 关闭外部 ACP 客户端与底层子进程。
     * <p>优先调用 {@link AcpSyncClient#closeGracefully()}（最长阻塞 10s，超时或异常时返回 {@code false}）；
     * 未成功时记录告警并回退到 {@code client.async().close()} 立即关闭会话并终止传输层。
     * 若立即关闭仍失败，仅记录告警并释放当前引用：调用方后续同 key 委派仍可重建新子进程，
     * 但原外部子进程可能残留，需随宿主进程退出或由操作系统清理。</p>
     */
    private static void closeClientQuietly(AcpSyncClient client, Object contextKey) {
        if (client == null) {
            return;
        }
        boolean closedGracefully = false;
        Exception gracefulError = null;
        try {
            closedGracefully = client.closeGracefully();
        } catch (Exception e) {
            gracefulError = e;
        }
        if (closedGracefully) {
            return;
        }
        if (gracefulError != null) {
            log.warn("优雅关闭外部 ACP 子进程异常，转为立即关闭: key={}, error={}", contextKey, gracefulError.toString());
        } else {
            log.warn("优雅关闭外部 ACP 子进程返回 false（超时或关闭失败），转为立即关闭: key={}", contextKey);
        }
        try {
            client.async().close();
        } catch (Exception forceError) {
            log.warn("立即关闭外部 ACP 子进程仍失败，原外部子进程可能残留: key={}, error={}",
                    contextKey, forceError.toString());
        }
    }

    /**
     * 构造官方 {@link StdioAcpClientTransport}；在 Windows 上自动兼容 {@code .cmd/.bat} 命令
     * （例如 {@code npx}、{@code gemini}），避免 {@code ProcessBuilder} 报 {@code CreateProcess error=2}。
     */
    static AcpClientTransport defaultStdioTransport(AcpPeer peer) {
        String command = peer.getCommand().trim();
        List<String> args = new ArrayList<>(peer.safeArgs());
        ResolvedCommand resolved = resolveWindowsCommandIfNeeded(command, args);
        AgentParameters.Builder builder = AgentParameters.builder(resolved.command())
                .args(resolved.args())
                .inheritEnvironment(true);
        if (!peer.safeEnv().isEmpty()) {
            builder.env(peer.safeEnv());
        }
        StdioAcpClientTransport transport = new StdioAcpClientTransport(builder.build());
        transport.setStdErrorHandler(line -> log.debug("外部 ACP[{}] stderr: {}", peer.getPeerKey(), line));
        return transport;
    }

    record ResolvedCommand(String command, List<String> args) {
    }

    static ResolvedCommand resolveWindowsCommandIfNeeded(String command, List<String> args) {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (!os.contains("win")) {
            return new ResolvedCommand(command, args);
        }
        String lower = command.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".exe")) {
            return new ResolvedCommand(command, args);
        }
        if (lower.endsWith(".cmd") || lower.endsWith(".bat")) {
            return wrapWithCmd(command, args);
        }
        // 无扩展名命令：优先在 PATH 中检查是否存在 .exe；否则若存在 .cmd/.bat 则通过 cmd.exe /c 拉起。
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null && !command.contains("\\") && !command.contains("/")) {
            for (String rawDir : pathEnv.split(";")) {
                String dir = stripQuotes(rawDir);
                if (dir.isEmpty()) {
                    continue;
                }
                Path base;
                try {
                    base = Path.of(dir);
                } catch (InvalidPathException ignored) {
                    continue;
                }
                if (Files.isRegularFile(base.resolve(command + ".exe"))) {
                    return new ResolvedCommand(command, args);
                }
                if (Files.isRegularFile(base.resolve(command + ".cmd"))
                        || Files.isRegularFile(base.resolve(command + ".bat"))) {
                    return wrapWithCmd(command, args);
                }
            }
        }
        return new ResolvedCommand(command, args);
    }

    private static ResolvedCommand wrapWithCmd(String command, List<String> args) {
        List<String> wrapped = new ArrayList<>(args.size() + 2);
        wrapped.add("/c");
        wrapped.add(command);
        wrapped.addAll(args);
        return new ResolvedCommand("cmd.exe", wrapped);
    }

    private static String stripQuotes(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.length() >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return trimmed.substring(1, trimmed.length() - 1).trim();
        }
        return trimmed;
    }

    private static String rootMessage(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        return cur.getMessage() != null && !cur.getMessage().isBlank()
                ? cur.getMessage() : cur.getClass().getSimpleName();
    }
}
