package com.summit.lx.workflow.infrastructure.acp;

import com.agentclientprotocol.sdk.client.AcpSyncClient;
import com.agentclientprotocol.sdk.spec.AcpClientTransport;
import com.agentclientprotocol.sdk.spec.AcpSchema;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.acp.domain.AcpRemoteSession;
import com.summit.lx.acp.domain.AcpRemoteSessionRepository;
import com.summit.lx.session.application.event.SessionsPurgedEvent;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.workflow.application.acp.ExternalPermissionBroker;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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
 *   <li>按 {@code (ownerSessionId, peerKey)} 缓存常驻子进程并复用外部 harness 的 {@code remoteSessionId}；</li>
 *   <li>通过 {@link AcpRemoteSessionEndpoint} 严格走原生 {@code session/resume → session/load → session/new}
 *       与 {@code session/fork} 端点，不在本地伪造或重放上下文；</li>
 *   <li>驱动单轮 {@code session/prompt} 流式转发、空闲超时看门狗与 {@link ExternalPermissionBroker} 权限审批桥接。</li>
 * </ul>
 */
@Slf4j
@Component
public class StdioAcpClient implements AcpClient {

    private static final Duration IDLE_TTL = Duration.ofMinutes(30);
    private static final long EVICT_INTERVAL_MINUTES = 5L;

    /** 空闲超时专用异常。 */
    private static final class IdleTimeoutException extends IllegalStateException {
        IdleTimeoutException(String message) {
            super(message);
        }

        IdleTimeoutException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    @FunctionalInterface
    public interface TransportFactory {
        AcpClientTransport create(AcpPeer peer);
    }

    /** 远端会话复用键：按归属会话（根会话或独立子会话）与 peerKey 隔离。 */
    private record SessionKey(long sessionId, String peerKey) {
    }

    /** 一次打开远端会话的结果：连接句柄与本次续接状态。 */
    private record OpenedSession(ManagedSession session, SessionContinuity continuity) {
        boolean needsInitialPrefix() {
            return continuity == SessionContinuity.CREATED || continuity == SessionContinuity.REBUILT_LOST;
        }
    }

    private static final class TurnContext {
        final ExternalPermissionBroker.PermissionContext permissionContext;
        final SessionUpdateListener listener;
        final StringBuilder textBuffer = new StringBuilder();
        final StringBuilder thoughtBuffer = new StringBuilder();
        final AcpToolCallTracker toolCallTracker = new AcpToolCallTracker();
        final AtomicInteger interactionCount = new AtomicInteger(0);
        volatile long lastActivityNanos = System.nanoTime();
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
        final String effectiveCwd;
        final AcpRemoteSessionEndpoint.RemoteCapabilities capabilities;
        final String mcpSignature;
        final AtomicReference<TurnContext> activeTurn;
        final ReentrantLock turnLock = new ReentrantLock();
        final AtomicBoolean closed = new AtomicBoolean(false);
        volatile boolean pointerPersisted;
        volatile Instant lastUsedAt = Instant.now();

        ManagedSession(SessionKey key, long rootSessionId, AcpPeer peer, AcpSyncClient client,
                       String remoteSessionId, String effectiveCwd,
                       AcpRemoteSessionEndpoint.RemoteCapabilities capabilities,
                       String mcpSignature, AtomicReference<TurnContext> activeTurn, boolean pointerPersisted) {
            this.key = key;
            this.rootSessionId = rootSessionId;
            this.peer = peer;
            this.client = client;
            this.remoteSessionId = remoteSessionId;
            this.effectiveCwd = effectiveCwd;
            this.capabilities = capabilities;
            this.mcpSignature = mcpSignature == null ? "" : mcpSignature;
            this.activeTurn = activeTurn;
            this.pointerPersisted = pointerPersisted;
        }

        void closeQuietly() {
            if (closed.compareAndSet(false, true)) {
                StdioAcpProcessLauncher.closeQuietly(client, key);
            }
        }
    }

    private final ExternalPermissionBroker permissionBroker;
    private final StdioAcpProcessLauncher launcher;
    private final AcpRemoteSessionEndpoint endpoint;
    private final Duration idleTimeout;
    private final Map<SessionKey, ManagedSession> sessions = new ConcurrentHashMap<>();
    private final ScheduledExecutorService evictor = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("acp-stdio-evictor").factory());

    @Autowired
    public StdioAcpClient(ExternalPermissionBroker permissionBroker,
                          AcpRemoteSessionRepository remoteSessions) {
        this(permissionBroker, remoteSessions, StdioAcpProcessLauncher::defaultStdioTransport,
                Duration.ofMillis(STREAM_TIMEOUT_MILLIS));
    }

    /** 用例口径：无持久化指针存储。 */
    public StdioAcpClient(ExternalPermissionBroker permissionBroker,
                          TransportFactory transportFactory,
                          Duration idleTimeout) {
        this(permissionBroker, AcpRemoteSessionRepository.NONE, transportFactory, idleTimeout);
    }

    StdioAcpClient(ExternalPermissionBroker permissionBroker,
                   AcpRemoteSessionRepository remoteSessions,
                   TransportFactory transportFactory,
                   Duration idleTimeout) {
        this.permissionBroker = permissionBroker;
        this.launcher = new StdioAcpProcessLauncher(transportFactory);
        this.endpoint = new AcpRemoteSessionEndpoint(remoteSessions);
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
        launcher.shutdown();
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

        SessionContinuity continuity;
        boolean needsInitialPrefix;
        if (session == null) {
            OpenedSession opened = openSession(key, command, effectiveBootstrap);
            session = opened.session();
            continuity = opened.continuity();
            needsInitialPrefix = opened.needsInitialPrefix();
            ManagedSession previous = sessions.put(key, session);
            if (previous != null) {
                previous.closeQuietly();
            }
        } else {
            continuity = SessionContinuity.REUSED;
            needsInitialPrefix = false;
        }

        PromptCommand effectiveCommand = needsInitialPrefix && hasInitialPrefix(effectiveBootstrap)
                ? prependPrefix(command, effectiveBootstrap.initialSystemPrefix())
                : command;

        // 请求体构造与能力校验（如图片支持）在执行前完成，业务校验拒绝绝不误杀健康的常驻子进程。
        AcpSchema.PromptRequest promptRequest = buildPromptRequest(session, effectiveCommand);

        try {
            return executePrompt(session, effectiveCommand, promptRequest, continuity);
        } catch (RuntimeException failure) {
            evictAndClose(key, session);
            throw failure;
        }
    }

    @Override
    public ForkOutcome forkSession(ForkCommand command) {
        Objects.requireNonNull(command, "command");
        AcpPeer peer = Objects.requireNonNull(command.peer(), "peer");
        String normalizedPeerKey = AcpPeer.normalizePeerKey(peer.getPeerKey());
        AcpRemoteSession sourcePointer = endpoint.findPointer(command.sourceSessionId(), normalizedPeerKey)
                .orElse(null);
        if (sourcePointer == null) {
            return null;
        }
        try {
            SessionKey sourceKey = new SessionKey(command.sourceSessionId(), normalizedPeerKey);
            ManagedSession liveSource = sessions.get(sourceKey);
            if (liveSource != null && liveSource.turnLock.tryLock()) {
                try {
                    // 持锁后复核：空闲回收 / 配置变更会先在 map 中摘除再异步关闭，锁内看到的仍是在池会话才可用。
                    if (sessions.get(sourceKey) == liveSource && !liveSource.closed.get()) {
                        liveSource.lastUsedAt = Instant.now();
                        return endpoint.fork(liveSource.client, liveSource.capabilities, sourcePointer, command);
                    }
                } finally {
                    liveSource.turnLock.unlock();
                }
            }
            return forkOnTempClient(peer, sourcePointer, command);
        } catch (ClientException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IllegalStateException("分叉外部 ACP 会话失败(" + peer.getPeerKey() + "): "
                    + StdioAcpProcessLauncher.rootMessage(e), e);
        }
    }

    /** 源会话无常驻连接（或正忙）时单独拉起一个子进程完成分叉，用完即关。 */
    private ForkOutcome forkOnTempClient(AcpPeer peer, AcpRemoteSession sourcePointer, ForkCommand command) {
        AcpSyncClient tempClient = null;
        try {
            tempClient = launcher.buildSessionClient(peer, notification -> {},
                    req -> selectOption(req, false));
            AcpSchema.InitializeResponse init = tempClient.initialize();
            AcpRemoteSessionEndpoint.RemoteCapabilities capabilities =
                    AcpRemoteSessionEndpoint.resolveCapabilities(init);
            return endpoint.fork(tempClient, capabilities, sourcePointer, command);
        } finally {
            StdioAcpProcessLauncher.closeQuietly(tempClient, "fork:" + command.targetSessionId());
        }
    }

    @Override
    public ProbeResult probe(AcpPeer peer) {
        if (peer == null || peer.getCommand() == null || peer.getCommand().isBlank()) {
            return ProbeResult.failure("未配置启动命令");
        }
        AcpSyncClient client = null;
        try {
            client = launcher.buildProbeClient(peer);
            AcpSchema.InitializeResponse init = client.initialize();
            String agentName = init.agentInfo() != null ? init.agentInfo().name() : null;
            String agentVersion = init.agentInfo() != null ? init.agentInfo().version() : null;
            AcpRemoteSessionEndpoint.RemoteCapabilities caps = AcpRemoteSessionEndpoint.resolveCapabilities(init);
            AcpRemoteSessionEndpoint.ProbedModels models = AcpRemoteSessionEndpoint.probeModels(client, peer);
            return ProbeResult.success(init.protocolVersion(), agentName, agentVersion,
                    models.currentModel(), models.availableModels(),
                    caps.image(), caps.mcpHttp(), caps.toPortCapabilities());
        } catch (Exception e) {
            String msg = StdioAcpProcessLauncher.rootMessage(e);
            log.info("外部 ACP Agent 握手测试失败: peerKey={}, command={}, error={}",
                    peer.getPeerKey(), peer.getCommand(), msg);
            return ProbeResult.failure(msg);
        } finally {
            StdioAcpProcessLauncher.closeQuietly(client, "probe:" + peer.getPeerKey());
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

    @Override
    public void cancelChildSession(long rootSessionId, long childSessionId, String peerKey) {
        String normalized = AcpPeer.normalizePeerKey(peerKey);
        if (normalized.isEmpty()) {
            return;
        }
        if (permissionBroker != null) {
            permissionBroker.cancelSessionPeer(childSessionId, normalized);
        }
        ManagedSession session = sessions.get(new SessionKey(childSessionId, normalized));
        if (session != null && session.rootSessionId == rootSessionId && session.activeTurn.get() != null) {
            sendCancelQuietly(session);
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
    }

    @Override
    public void purgePeerSessions(String peerKey) {
        String normalized = AcpPeer.normalizePeerKey(peerKey);
        if (normalized.isEmpty()) {
            return;
        }
        closePeerSessions(normalized);
        endpoint.deletePointersByPeer(normalized);
    }

    /** 会话被清理：关闭内存中对应会话子进程并回收其远端会话指针。 */
    @EventListener
    public void onSessionsPurged(SessionsPurgedEvent event) {
        if (event == null || event.sessionIds().isEmpty()) {
            return;
        }
        Set<Long> purged = Set.copyOf(event.sessionIds());
        sessions.entrySet().removeIf(entry -> {
            if (purged.contains(entry.getKey().sessionId())) {
                entry.getValue().closeQuietly();
                return true;
            }
            return false;
        });
        endpoint.deletePointersByOwners(event.sessionIds());
    }

    private OpenedSession openSession(SessionKey key, PromptCommand command, SessionBootstrap bootstrap) {
        AcpPeer peer = command.peer();
        AtomicReference<TurnContext> turnRef = new AtomicReference<>();
        AcpSyncClient client = launcher.buildSessionClient(
                peer,
                notification -> handleSessionUpdate(turnRef.get(), notification),
                req -> handlePermissionRequest(peer, turnRef.get(), req));
        try {
            AcpSchema.InitializeResponse init = client.initialize();
            AcpRemoteSessionEndpoint.RemoteCapabilities caps = AcpRemoteSessionEndpoint.resolveCapabilities(init);
            List<AcpSchema.McpServer> mcpServers = toSchemaMcpServers(bootstrap);
            AcpRemoteSessionEndpoint.OpenResult opened = endpoint.open(
                    client, caps,
                    new AcpRemoteSessionEndpoint.OpenRequest(
                            key.sessionId(), key.peerKey(), peer, command.cwd(), mcpServers));
            boolean pointerPersisted = opened.continuity() == SessionContinuity.RESTORED;
            if (pointerPersisted) {
                endpoint.savePointer(key.sessionId(), key.peerKey(), opened.remoteSessionId(), opened.effectiveCwd());
            }
            ManagedSession session = new ManagedSession(
                    key, command.rootSessionId(), peer, client,
                    opened.remoteSessionId(), opened.effectiveCwd(), caps,
                    bootstrap.mcpSignature(), turnRef, pointerPersisted);
            return new OpenedSession(session, opened.continuity());
        } catch (ClientException e) {
            StdioAcpProcessLauncher.closeQuietly(client, key);
            throw e;
        } catch (RuntimeException e) {
            StdioAcpProcessLauncher.closeQuietly(client, key);
            throw new IllegalStateException("启动或初始化外部 ACP Agent 失败(" + peer.getPeerKey() + "): "
                    + StdioAcpProcessLauncher.rootMessage(e), e);
        }
    }

    private PromptOutcome executePrompt(ManagedSession session, PromptCommand command,
                                        AcpSchema.PromptRequest promptRequest, SessionContinuity continuity) {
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
                    response = session.client.prompt(promptRequest);
                } catch (RuntimeException e) {
                    if (!session.activeTurn.compareAndSet(turn, null)) {
                        throw idleTimeoutException(e);
                    }
                    throw e;
                }
                if (!session.activeTurn.compareAndSet(turn, null)) {
                    throw idleTimeoutException(null);
                }
                if (!session.pointerPersisted) {
                    // 仅在远端确认处理了首轮请求后才落指针，避免首轮即崩留下空壳绑定。
                    endpoint.savePointer(session.key.sessionId(), session.key.peerKey(),
                            session.remoteSessionId, session.effectiveCwd);
                    session.pointerPersisted = true;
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
                        turn.interactionCount.get(),
                        continuity);
            } finally {
                ScheduledFuture<?> future = idleWatch.getAndSet(null);
                if (future != null) {
                    future.cancel(false);
                }
                session.activeTurn.compareAndSet(turn, null);
                ToolCallPhase fallbackPhase = "cancelled".equalsIgnoreCase(stopReason)
                        ? ToolCallPhase.CANCELLED : ToolCallPhase.FAILED;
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

    private AcpSchema.RequestPermissionResponse handlePermissionRequest(
            AcpPeer peer, TurnContext turn, AcpSchema.RequestPermissionRequest req) {
        if (turn != null) {
            turn.touchActivity();
            turn.interactionCount.incrementAndGet();
        }
        return switch (peer.effectivePermissionPolicy()) {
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

    private void sendCancelQuietly(ManagedSession session) {
        try {
            session.client.cancel(new AcpSchema.CancelNotification(session.remoteSessionId));
        } catch (Exception e) {
            log.debug("向外部 ACP 子进程发送 cancel 失败: key={}, error={}", session.key, e.toString());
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
                launcher.closeAsync(session::closeQuietly);
            }, Math.max(1L, delayNanos), TimeUnit.NANOSECONDS);
            watchRef.set(future);
            if (session.activeTurn.get() != turn) {
                future.cancel(false);
            }
        } catch (RejectedExecutionException ignored) {
            // 客户端正在关闭，忽略看门狗调度。
        }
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
                    launcher.closeAsync(s::closeQuietly);
                }
            } finally {
                s.turnLock.unlock();
            }
        });
    }

    private IdleTimeoutException idleTimeoutException(Throwable cause) {
        String message = "外部 ACP Agent 超过 " + formatDuration(idleTimeout) + " 无任何响应（空闲超时）";
        return cause == null ? new IdleTimeoutException(message) : new IdleTimeoutException(message, cause);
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

    private static AcpSchema.PromptRequest buildPromptRequest(ManagedSession session, PromptCommand command) {
        List<PromptImage> images = command.images();
        if (images == null || images.isEmpty()) {
            return AcpSchema.PromptRequest.text(session.remoteSessionId, command.promptText());
        }
        if (!session.capabilities.supportsImage()) {
            throw new ClientException("外部 ACP Agent「" + AcpRemoteSessionEndpoint.peerDisplayName(session.peer)
                    + "」未声明支持图片输入");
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

    private static AcpSchema.RequestPermissionResponse selectOption(
            AcpSchema.RequestPermissionRequest req, boolean allow) {
        List<AcpSchema.PermissionOption> options = req == null ? List.of() : req.options();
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
}
