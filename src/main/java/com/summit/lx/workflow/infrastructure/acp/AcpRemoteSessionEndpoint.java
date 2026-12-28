package com.summit.lx.workflow.infrastructure.acp;

import com.agentclientprotocol.sdk.client.AcpSyncClient;
import com.agentclientprotocol.sdk.spec.AcpSchema;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.acp.application.port.AcpClient.ModelOption;
import com.summit.lx.acp.application.port.AcpClient.RemoteSessionCapabilities;
import com.summit.lx.acp.application.port.AcpClient.SessionContinuity;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.acp.domain.AcpRemoteSession;
import com.summit.lx.acp.domain.AcpRemoteSessionRepository;
import com.summit.lx.shared.exception.ClientException;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 原生 ACP 会话协议端点适配器：负责 {@code initialize} 能力解析、远端指针的
 * {@code session/resume → session/load → session/new} 续接路由、{@code session/fork}
 * 原生分叉，以及默认模型配置下发。
 *
 * <p>远端上下文权威归外部 harness；本类只读/写 {@link AcpRemoteSession} 指针，不维护本地上下文。</p>
 */
@Slf4j
final class AcpRemoteSessionEndpoint {

    /** 一次 {@code initialize} 握手解析出的远端能力快照。 */
    record RemoteCapabilities(
            Boolean image,
            Boolean mcpHttp,
            Boolean loadSession,
            Boolean resumeSession,
            Boolean forkSession
    ) {
        boolean supportsImage() {
            return Boolean.TRUE.equals(image);
        }

        boolean supportsMcpHttp() {
            return Boolean.TRUE.equals(mcpHttp);
        }

        boolean supportsLoad() {
            return Boolean.TRUE.equals(loadSession);
        }

        boolean supportsResume() {
            return Boolean.TRUE.equals(resumeSession);
        }

        boolean supportsFork() {
            return Boolean.TRUE.equals(forkSession);
        }

        RemoteSessionCapabilities toPortCapabilities() {
            return new RemoteSessionCapabilities(loadSession, resumeSession, forkSession);
        }
    }

    /** 打开远端会话的入参。 */
    record OpenRequest(
            long ownerSessionId,
            String peerKey,
            AcpPeer peer,
            String cwd,
            List<AcpSchema.McpServer> mcpServers
    ) {
    }

    /** 打开远端会话的结果。 */
    record OpenResult(
            String remoteSessionId,
            String effectiveCwd,
            SessionContinuity continuity
    ) {
        boolean needsInitialPrefix() {
            return continuity == SessionContinuity.CREATED || continuity == SessionContinuity.REBUILT_LOST;
        }
    }

    /** 探测到的模型信息。 */
    record ProbedModels(String currentModel, List<ModelOption> availableModels) {
        static final ProbedModels EMPTY = new ProbedModels(null, List.of());
    }

    private final AcpRemoteSessionRepository remoteSessions;

    AcpRemoteSessionEndpoint(AcpRemoteSessionRepository remoteSessions) {
        this.remoteSessions = Objects.requireNonNull(remoteSessions, "remoteSessions");
    }

    /**
     * 按原生 ACP 端点优先级打开远端会话：有指针时优先 {@code session/resume} → 其次 {@code session/load}，
     * 续接不可用时回退 {@code session/new} 并返回 {@link SessionContinuity#REBUILT_LOST}。
     */
    OpenResult open(AcpSyncClient client, RemoteCapabilities capabilities, OpenRequest request) {
        String effectiveCwd = normalizeCwd(request.cwd());
        if (!request.mcpServers().isEmpty() && !capabilities.supportsMcpHttp()) {
            throw new ClientException("外部 ACP Agent「" + peerDisplayName(request.peer())
                    + "」未声明支持 HTTP MCP 注入，无法担任协作执行者");
        }
        AcpRemoteSession previous = remoteSessions.find(request.ownerSessionId(), request.peerKey()).orElse(null);
        if (previous != null) {
            String restoredId = tryRestore(client, capabilities, previous, request);
            if (restoredId != null) {
                String restoredCwd = normalizeCwd(
                        previous.cwd() == null || previous.cwd().isBlank() ? effectiveCwd : previous.cwd());
                return new OpenResult(restoredId, restoredCwd, SessionContinuity.RESTORED);
            }
        }
        AcpSchema.NewSessionRequest newReq = request.mcpServers().isEmpty()
                ? new AcpSchema.NewSessionRequest(effectiveCwd)
                : new AcpSchema.NewSessionRequest(effectiveCwd, request.mcpServers());
        AcpSchema.NewSessionResponse created = client.newSession(newReq);
        if (created.sessionId().isBlank()) {
            throw new IllegalStateException("外部 ACP Agent 未返回有效的 sessionId");
        }
        applyDefaultModelIfConfigured(client, request.peer(), created.sessionId(), created.configOptions());
        if (previous == null) {
            return new OpenResult(created.sessionId(), effectiveCwd, SessionContinuity.CREATED);
        }
        // 旧指针已被原生端点证明续不上：当场作废，免得新会话首轮失败后旧失效指针留在库里、下一轮又报一次会话重建。
        remoteSessions.delete(request.ownerSessionId(), request.peerKey());
        return new OpenResult(created.sessionId(), effectiveCwd, SessionContinuity.REBUILT_LOST);
    }

    /**
     * 通过原生 ACP {@code session/fork} 从源远端会话派生独立会话并持久化目标会话指针。
     */
    AcpClient.ForkOutcome fork(AcpSyncClient client, RemoteCapabilities capabilities,
                               AcpRemoteSession source, AcpClient.ForkCommand command) {
        if (!capabilities.supportsFork()) {
            throw new ClientException("外部 ACP Agent「" + peerDisplayName(command.peer())
                    + "」未声明支持原生会话分叉（session/fork）");
        }
        String forkCwd = normalizeCwd(
                source.cwd() != null && !source.cwd().isBlank() ? source.cwd() : command.cwd());
        AcpSchema.ForkSessionResponse forked = client.forkSession(
                new AcpSchema.ForkSessionRequest(source.remoteSessionId(), forkCwd, List.of()));
        if (forked == null || forked.sessionId() == null || forked.sessionId().isBlank()) {
            throw new IllegalStateException("外部 ACP Agent 分叉会话未返回有效的 sessionId");
        }
        String normalizedPeerKey = AcpPeer.normalizePeerKey(command.peer().getPeerKey());
        remoteSessions.save(new AcpRemoteSession(
                command.targetSessionId(), normalizedPeerKey, forked.sessionId(), forkCwd));
        log.info("已完成外部 ACP 原生会话分叉: peerKey={}, sourceSessionId={}, targetSessionId={}, sourceRemote={}, targetRemote={}",
                normalizedPeerKey, command.sourceSessionId(), command.targetSessionId(),
                source.remoteSessionId(), forked.sessionId());
        return new AcpClient.ForkOutcome(forked.sessionId(), forkCwd);
    }

    /** 持久化已确认激活的远端会话指针。 */
    void savePointer(long ownerSessionId, String peerKey, String remoteSessionId, String cwd) {
        remoteSessions.save(new AcpRemoteSession(ownerSessionId, peerKey, remoteSessionId, cwd));
    }

    Optional<AcpRemoteSession> findPointer(long ownerSessionId, String peerKey) {
        return remoteSessions.find(ownerSessionId, peerKey);
    }

    void deletePointersByPeer(String peerKey) {
        remoteSessions.deleteByPeerKey(peerKey);
    }

    void deletePointersByOwners(Collection<Long> ownerSessionIds) {
        remoteSessions.deleteByOwnerSessionIds(ownerSessionIds);
    }

    /** 从 {@code initialize} 响应提取全部能力声明。 */
    static RemoteCapabilities resolveCapabilities(AcpSchema.InitializeResponse init) {
        if (init == null || init.agentCapabilities() == null) {
            return new RemoteCapabilities(null, null, null, null, null);
        }
        AcpSchema.AgentCapabilities caps = init.agentCapabilities();
        Boolean image = caps.promptCapabilities() == null ? null : caps.promptCapabilities().image();
        Boolean mcpHttp = caps.mcpCapabilities() == null ? null : caps.mcpCapabilities().http();
        Boolean load = caps.loadSession();
        AcpSchema.SessionCapabilities sessionCaps = caps.sessionCapabilities();
        // 未声明 sessionCapabilities 记 null（未声明），声明了但没提供该端点记 false：与 load/mcpHttp 同为三态。
        Boolean resume = sessionCaps == null ? null : (sessionCaps.resume() != null);
        Boolean fork = sessionCaps == null ? null : (sessionCaps.fork() != null);
        return new RemoteCapabilities(image, mcpHttp, load, resume, fork);
    }

    /** 握手探活阶段读取模型列表并立即关闭探测会话。 */
    static ProbedModels probeModels(AcpSyncClient client, AcpPeer peer) {
        try {
            AcpSchema.NewSessionResponse created = client.newSession(
                    new AcpSchema.NewSessionRequest(System.getProperty("user.dir")));
            String currentModel = null;
            List<ModelOption> availableModels = List.of();
            Optional<AcpSchema.SessionConfigSelect> modelSelect = findModelConfigOption(created.configOptions());
            if (modelSelect.isPresent()) {
                currentModel = trimToNull(modelSelect.get().currentValue());
                availableModels = extractModelOptions(modelSelect.get());
            }
            if (!created.sessionId().isBlank()) {
                closeRemoteSessionQuietly(client, created.sessionId());
            }
            return new ProbedModels(currentModel, availableModels);
        } catch (Exception e) {
            log.debug("外部 ACP Agent 握手成功但探测模型列表跳过: peerKey={}, reason={}",
                    peer.getPeerKey(), StdioAcpProcessLauncher.rootMessage(e));
            return ProbedModels.EMPTY;
        }
    }

    /** 尝试按 {@code session/resume} → {@code session/load} 顺序恢复既有远端会话。 */
    private String tryRestore(AcpSyncClient client, RemoteCapabilities capabilities, AcpRemoteSession previous,
                              OpenRequest request) {
        String cwd = previous.cwd() == null || previous.cwd().isBlank()
                ? normalizeCwd(request.cwd()) : previous.cwd();
        if (capabilities.supportsResume()) {
            try {
                AcpSchema.ResumeSessionResponse resumed = client.resumeSession(
                        new AcpSchema.ResumeSessionRequest(previous.remoteSessionId(), cwd, request.mcpServers()));
                reconcileDefaultModelAfterRestore(client, request.peer(), previous.remoteSessionId(),
                        resumed == null ? null : resumed.configOptions());
                log.info("已通过 session/resume 恢复外部 ACP 远端会话: ownerSessionId={}, peerKey={}, remoteSessionId={}",
                        previous.ownerSessionId(), previous.peerKey(), previous.remoteSessionId());
                return previous.remoteSessionId();
            } catch (RuntimeException failure) {
                log.warn("session/resume 恢复外部 ACP 会话失败: ownerSessionId={}, peerKey={}, remoteSessionId={}, error={}",
                        previous.ownerSessionId(), previous.peerKey(), previous.remoteSessionId(), failure.toString());
            }
        }
        if (capabilities.supportsLoad()) {
            try {
                AcpSchema.LoadSessionResponse loaded = client.loadSession(
                        new AcpSchema.LoadSessionRequest(previous.remoteSessionId(), cwd, request.mcpServers()));
                reconcileDefaultModelAfterRestore(client, request.peer(), previous.remoteSessionId(),
                        loaded == null ? null : loaded.configOptions());
                log.info("已通过 session/load 恢复外部 ACP 远端会话: ownerSessionId={}, peerKey={}, remoteSessionId={}",
                        previous.ownerSessionId(), previous.peerKey(), previous.remoteSessionId());
                return previous.remoteSessionId();
            } catch (RuntimeException failure) {
                log.warn("session/load 恢复外部 ACP 会话失败，将新建远端会话: ownerSessionId={}, peerKey={}, remoteSessionId={}, error={}",
                        previous.ownerSessionId(), previous.peerKey(), previous.remoteSessionId(), failure.toString());
            }
        } else if (!capabilities.supportsResume()) {
            log.info("外部 ACP Agent 未声明 resume/load 能力，无法恢复远端会话: ownerSessionId={}, peerKey={}, remoteSessionId={}",
                    previous.ownerSessionId(), previous.peerKey(), previous.remoteSessionId());
        }
        return null;
    }

    /**
     * 续接既有远端会话后核对默认模型：对端会保存会话自己的模型状态，恢复回来的值不一定还是配置里的默认模型。
     *
     * <p>校正失败只告警：已经续上的历史比模型一致更重要，不能因为切换失败把续接判成失败、再退回新建会话。</p>
     */
    private static void reconcileDefaultModelAfterRestore(AcpSyncClient client, AcpPeer peer, String remoteSessionId,
                                                         List<AcpSchema.SessionConfigOption> configOptions) {
        try {
            applyDefaultModelIfConfigured(client, peer, remoteSessionId, configOptions);
        } catch (RuntimeException failure) {
            log.warn("续接后的外部 ACP 会话默认模型未能校正，沿用对端当前模型: peerKey={}, remoteSessionId={}, error={}",
                    peer.getPeerKey(), remoteSessionId, StdioAcpProcessLauncher.rootMessage(failure));
        }
    }

    private static void applyDefaultModelIfConfigured(AcpSyncClient client, AcpPeer peer, String remoteSessionId,
                                                      List<AcpSchema.SessionConfigOption> configOptions) {
        String desiredModel = peer.effectiveDefaultModel();
        if (desiredModel == null) {
            return;
        }
        Optional<AcpSchema.SessionConfigSelect> modelSelect = findModelConfigOption(configOptions);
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
                        AcpSchema.SetSessionConfigOptionRequest.select(remoteSessionId, configId, desiredModel));
            } catch (Exception e) {
                throw new IllegalStateException("切换外部 ACP Agent 模型失败(" + peer.getPeerKey()
                        + ", model=" + desiredModel + "): " + StdioAcpProcessLauncher.rootMessage(e), e);
            }
            return;
        }
        try {
            client.setSessionConfigOption(AcpSchema.SetSessionConfigOptionRequest.select(
                    remoteSessionId, AcpSchema.SessionConfigOptionCategory.MODEL, desiredModel));
        } catch (Exception e) {
            log.warn("外部 ACP Agent 未声明模型配置项且下发默认模型失败，将沿用 Agent 默认模型: peerKey={}, model={}, reason={}",
                    peer.getPeerKey(), desiredModel, StdioAcpProcessLauncher.rootMessage(e));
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
            // session/close 为可选能力，关闭子进程时由对端统一回收
        }
    }

    static String normalizeCwd(String cwd) {
        return (cwd == null || cwd.isBlank()) ? System.getProperty("user.dir") : cwd;
    }

    static String peerDisplayName(AcpPeer peer) {
        return peer.getName() != null && !peer.getName().isBlank() ? peer.getName() : peer.getPeerKey();
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
