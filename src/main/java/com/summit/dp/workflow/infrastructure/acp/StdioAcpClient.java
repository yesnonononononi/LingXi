package com.summit.dp.workflow.infrastructure.acp;

import com.agentclientprotocol.sdk.client.AcpSyncClient;
import com.agentclientprotocol.sdk.client.transport.AgentParameters;
import com.agentclientprotocol.sdk.client.transport.StdioAcpClientTransport;
import com.agentclientprotocol.sdk.spec.AcpClientTransport;
import com.agentclientprotocol.sdk.spec.AcpSchema;
import com.summit.dp.acp.domain.AcpPeer;
import com.summit.dp.workflow.application.acp.AcpClient;
import com.summit.dp.workflow.application.acp.ExternalPermissionBroker;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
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
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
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
    private static final Duration IDLE_TTL = Duration.ofMinutes(30);
    private static final long EVICT_INTERVAL_MINUTES = 5L;

    @FunctionalInterface
    public interface TransportFactory {
        AcpClientTransport create(AcpPeer peer);
    }

    private record SessionKey(long rootSessionId, String peerKey) {
    }

    private static final class TurnContext {
        final ExternalPermissionBroker.PermissionContext permissionContext;
        final SessionUpdateListener listener;
        final StringBuilder textBuffer = new StringBuilder();
        final StringBuilder thoughtBuffer = new StringBuilder();
        final AcpToolCallTracker toolCallTracker = new AcpToolCallTracker();
        final AtomicInteger interactionCount = new AtomicInteger(0);

        TurnContext(ExternalPermissionBroker.PermissionContext permissionContext, SessionUpdateListener listener) {
            this.permissionContext = permissionContext;
            this.listener = listener == null ? SessionUpdateListener.NOOP : listener;
        }
    }

    private static final class ManagedSession {
        final SessionKey key;
        final AcpPeer peer;
        final AcpSyncClient client;
        final String remoteSessionId;
        final AtomicReference<TurnContext> activeTurn;
        final ReentrantLock turnLock = new ReentrantLock();
        volatile Instant lastUsedAt = Instant.now();

        ManagedSession(SessionKey key, AcpPeer peer, AcpSyncClient client,
                       String remoteSessionId, AtomicReference<TurnContext> activeTurn) {
            this.key = key;
            this.peer = peer;
            this.client = client;
            this.remoteSessionId = remoteSessionId;
            this.activeTurn = activeTurn;
        }

        void closeQuietly() {
            closeClientQuietly(client, key);
        }
    }

    private final ExternalPermissionBroker permissionBroker;
    private final TransportFactory transportFactory;
    private final Duration promptTimeout;
    private final Map<SessionKey, ManagedSession> sessions = new ConcurrentHashMap<>();
    private final ScheduledExecutorService evictor = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("acp-stdio-evictor").factory());

    @Autowired
    public StdioAcpClient(ExternalPermissionBroker permissionBroker) {
        this(permissionBroker, StdioAcpClient::defaultStdioTransport, Duration.ofMillis(STREAM_TIMEOUT_MILLIS));
    }

    public StdioAcpClient(ExternalPermissionBroker permissionBroker,
                          TransportFactory transportFactory,
                          Duration promptTimeout) {
        this.permissionBroker = permissionBroker;
        this.transportFactory = Objects.requireNonNull(transportFactory, "transportFactory");
        this.promptTimeout = promptTimeout == null ? Duration.ofMillis(STREAM_TIMEOUT_MILLIS) : promptTimeout;
        this.evictor.scheduleWithFixedDelay(this::evictIdleSessions,
                EVICT_INTERVAL_MINUTES, EVICT_INTERVAL_MINUTES, TimeUnit.MINUTES);
    }

    @PreDestroy
    public void shutdown() {
        evictor.shutdownNow();
        sessions.values().forEach(ManagedSession::closeQuietly);
        sessions.clear();
    }

    @Override
    public PromptOutcome prompt(PromptCommand command) {
        Objects.requireNonNull(command, "command");
        AcpPeer peer = Objects.requireNonNull(command.peer(), "peer");
        long rootSessionId = command.rootSessionId() != null ? command.rootSessionId() : 0L;
        SessionKey key = new SessionKey(rootSessionId, AcpPeer.normalizePeerKey(peer.getPeerKey()));

        ManagedSession session = sessions.get(key);
        boolean reused = session != null;
        if (session == null) {
            session = openSession(key, peer, command.cwd());
            ManagedSession previous = sessions.put(key, session);
            if (previous != null) {
                previous.closeQuietly();
            }
        }

        try {
            return executePrompt(session, command);
        } catch (RuntimeException firstError) {
            if (!reused) {
                evictAndClose(key, session);
                throw firstError;
            }
            // 复用的子进程可能已意外退出或远端会话失效：清理后重建一次并重试。
            log.warn("复用的外部 ACP 子进程执行失败，重建子进程重试一次: key={}, error={}", key, firstError.toString());
            evictAndClose(key, session);
            ManagedSession reopened = openSession(key, peer, command.cwd());
            sessions.put(key, reopened);
            try {
                return executePrompt(reopened, command);
            } catch (RuntimeException secondError) {
                evictAndClose(key, reopened);
                throw secondError;
            }
        }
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
            String currentModel = null;
            List<ModelOption> availableModels = List.of();
            try {
                AcpSchema.NewSessionResponse created = client.newSession(
                        new AcpSchema.NewSessionRequest(System.getProperty("user.dir")));
                if (created != null) {
                    Optional<AcpSchema.SessionConfigSelect> modelSelect = findModelConfigOption(created.configOptions());
                    if (modelSelect.isPresent()) {
                        currentModel = trimToNull(modelSelect.get().currentValue());
                        availableModels = extractModelOptions(modelSelect.get());
                    }
                    if (created.sessionId() != null && !created.sessionId().isBlank()) {
                        closeRemoteSessionQuietly(client, created.sessionId());
                    }
                }
            } catch (Exception e) {
                log.debug("外部 ACP Agent 握手成功但探测模型列表跳过: peerKey={}, reason={}",
                        peer.getPeerKey(), rootMessage(e));
            }
            return ProbeResult.success(init.protocolVersion(), agentName, agentVersion, currentModel, availableModels);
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
                .filter(s -> s.key.rootSessionId() == rootSessionId && s.activeTurn.get() != null)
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
        ManagedSession target = sessions.get(new SessionKey(rootSessionId, normalized));
        if (target != null && target.activeTurn.get() != null) {
            sendCancelQuietly(target);
        }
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
    }

    private ManagedSession openSession(SessionKey key, AcpPeer peer, String cwd) {
        AtomicReference<TurnContext> turnRef = new AtomicReference<>();
        AcpClientTransport transport = transportFactory.create(peer);
        AcpSyncClient client = com.agentclientprotocol.sdk.client.AcpClient.sync(transport)
                .requestTimeout(REQUEST_TIMEOUT)
                .sessionSetupTimeout(SESSION_SETUP_TIMEOUT)
                .promptTimeout(promptTimeout)
                .clientInfo(new AcpSchema.Implementation("lingxi", "LingXi", "1.0.0"))
                .sessionUpdateHandler(notification -> handleSessionUpdate(turnRef.get(), notification))
                .requestPermissionHandler(req -> handlePermissionRequest(peer, turnRef.get(), req))
                .build();
        try {
            client.initialize();
            String effectiveCwd = (cwd == null || cwd.isBlank()) ? System.getProperty("user.dir") : cwd;
            AcpSchema.NewSessionResponse created = client.newSession(new AcpSchema.NewSessionRequest(effectiveCwd));
            if (created == null || created.sessionId() == null || created.sessionId().isBlank()) {
                throw new IllegalStateException("外部 ACP Agent 未返回有效的 sessionId");
            }
            applyDefaultModelIfConfigured(client, peer, created);
            return new ManagedSession(key, peer, client, created.sessionId(), turnRef);
        } catch (RuntimeException e) {
            closeClientQuietly(client, key);
            throw new IllegalStateException("启动或初始化外部 ACP Agent 失败(" + peer.getPeerKey() + "): "
                    + rootMessage(e), e);
        }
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
            String stopReason = null;
            try {
                AcpSchema.PromptResponse response = session.client.prompt(
                        AcpSchema.PromptRequest.text(session.remoteSessionId, command.promptText()));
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
                ToolCallPhase fallbackPhase = "cancelled".equalsIgnoreCase(stopReason)
                        ? ToolCallPhase.CANCELLED : ToolCallPhase.FAILED;
                dispatchToolSignals(turn.listener, turn.toolCallTracker.settleOutstanding(fallbackPhase));
                session.activeTurn.set(null);
            }
        } finally {
            session.turnLock.unlock();
        }
    }

    private void handleSessionUpdate(TurnContext turn, AcpSchema.SessionNotification notification) {
        if (turn == null || notification == null) {
            return;
        }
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
                    notifyListenerQuietly(turn.listener::onApprovalResumed);
                }
            }
        };
    }

    private static AcpSchema.RequestPermissionResponse selectOption(
            AcpSchema.RequestPermissionRequest req, boolean allow) {
        List<AcpSchema.PermissionOption> options = req == null || req.options() == null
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
                    s.closeQuietly();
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
        if (select == null || select.options() == null) {
            return List.of();
        }
        List<AcpSchema.SessionConfigSelectOption> raw = select.options().allOptions();
        if (raw == null || raw.isEmpty()) {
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

    private static void closeClientQuietly(AcpSyncClient client, Object contextKey) {
        if (client == null) {
            return;
        }
        try {
            client.closeGracefully();
        } catch (Exception e) {
            log.debug("优雅关闭外部 ACP 子进程失败，转为强制关闭: key={}, error={}", contextKey, e.toString());
            try {
                client.close();
            } catch (Exception ignored) {
                // 忽略关闭兜底异常
            }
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
                } catch (java.nio.file.InvalidPathException ignored) {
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
