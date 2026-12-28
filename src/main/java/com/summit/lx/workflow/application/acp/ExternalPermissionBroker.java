package com.summit.lx.workflow.application.acp;

import com.agentclientprotocol.sdk.spec.AcpSchema;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.execution.application.service.ResumeDisposition;
import com.summit.lx.shared.event.BlockEventType;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.vo.ToolCallVO;
import com.summit.lx.toolcall.api.dto.ToolCallDecisionReceipt;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.toolcall.application.port.LiveExternalPermissionRegistry;
import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallAction;
import com.summit.lx.toolcall.domain.model.ToolCallKind;
import com.summit.lx.toolcall.domain.model.ToolCallOutcome;
import com.summit.lx.toolcall.domain.model.ToolCallStatus;
import com.summit.lx.toolcall.domain.model.ToolCallType;
import com.summit.lx.toolcall.domain.repo.ToolCallRepository;
import com.summit.lx.turn.domain.model.ChatTurn;
import com.summit.lx.turn.domain.repo.ChatTurnRepository;
import com.summit.lx.workflow.application.projection.TurnViewBroadcaster;
import com.summit.lx.workflow.infrastructure.stream.AgentEventPublisher;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 外部 ACP 权限审批桥接器：把外部子进程发来的 {@code session/request_permission}
 * 实时投射为 LingXi 主会话的原生 {@code ApprovalCard}（同时向 {@code lx acp} 推送 {@code CARD_PENDING}），
 * 并在用户点击批准/拒绝后立即唤醒外部子进程继续执行。
 */
@Slf4j
@Service
public class ExternalPermissionBroker {

    private static final Duration DEFAULT_WAIT_TIMEOUT = Duration.ofMinutes(10);
    private static final String EXTERNAL_TOOL_PREFIX = "external_acp:";

    public enum DecisionKind {
        APPROVED,
        REJECTED,
        CANCELLED
    }

    public record PermissionContext(
            Long rootSessionId,
            Long sessionId,
            Long executionId,
            Long turnId,
            AcpPeer peer,
            String workDir
    ) {
        public PermissionContext(Long rootSessionId, Long executionId, Long turnId,
                                 AcpPeer peer, String workDir) {
            this(rootSessionId, rootSessionId, executionId, turnId, peer, workDir);
        }

        /** 审批卡片归属会话（异步外部子代理归属子会话，未指定时退回根会话）。 */
        public long effectiveSessionId() {
            return sessionId != null ? sessionId : rootSessionId;
        }
    }

    private record PendingApproval(
            String interactionId,
            long rootSessionId,
            long sessionId,
            String peerKey,
            Long turnId,
            CompletableFuture<DecisionKind> future
    ) {
    }

    private final ToolCallRepository toolCallRepository;
    private final ToolCallConverter toolCallConverter;
    private final TurnViewBroadcaster turnViewBroadcaster;
    private final AgentEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;
    private final LiveExternalPermissionRegistry permissionRegistry;

    @Autowired(required = false)
    private ChatTurnRepository chatTurnRepository;

    private final Map<String, PendingApproval> pendingById = new ConcurrentHashMap<>();

    @Autowired
    public ExternalPermissionBroker(ToolCallRepository toolCallRepository,
                                    ToolCallConverter toolCallConverter,
                                    TurnViewBroadcaster turnViewBroadcaster,
                                    AgentEventPublisher eventPublisher,
                                    ObjectMapper objectMapper,
                                    LiveExternalPermissionRegistry permissionRegistry) {
        this.toolCallRepository = toolCallRepository;
        this.toolCallConverter = toolCallConverter;
        this.turnViewBroadcaster = turnViewBroadcaster;
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapper;
        this.permissionRegistry = permissionRegistry;
    }

    public ExternalPermissionBroker(ToolCallRepository toolCallRepository,
                                    ToolCallConverter toolCallConverter,
                                    TurnViewBroadcaster turnViewBroadcaster,
                                    AgentEventPublisher eventPublisher,
                                    ObjectMapper objectMapper) {
        this(toolCallRepository, toolCallConverter, turnViewBroadcaster, eventPublisher, objectMapper,
                new LiveExternalPermissionRegistry());
    }

    @PreDestroy
    public void shutdown() {
        cancelMatching(p -> true, "应用已停止，外部审批已自动取消");
    }

    public boolean isPending(String toolCallId) {
        return permissionRegistry.isPending(toolCallId);
    }

    /**
     * 发起一次主会话人工审批并阻塞等待用户决策（或取消/超时）。
     */
    public DecisionKind requestApproval(PermissionContext ctx, AcpSchema.RequestPermissionRequest req) {
        if (ctx == null || ctx.rootSessionId() == null) {
            return DecisionKind.REJECTED;
        }
        String interactionId = "ext-acp-" + UUID.randomUUID();
        String title = buildTitle(ctx.peer(), req);
        String commandSummary = buildCommandSummary(ctx.peer(), req);
        String argsJson = serializeArgs(ctx.peer(), req, title);
        long executionId = ctx.executionId() != null ? ctx.executionId() : 0L;
        Long resolvedTurnId = resolveTurnId(ctx.turnId(), ctx.executionId());

        String contentJson = toolCallConverter.commandContent(
                commandSummary,
                ctx.workDir() == null ? "" : ctx.workDir(),
                "acp",
                ctx.peer() == null ? "external" : ctx.peer().getPeerKey(),
                argsJson);
        String toolName = EXTERNAL_TOOL_PREFIX + (ctx.peer() == null ? "agent" : ctx.peer().getPeerKey());

        long cardSessionId = ctx.effectiveSessionId();
        ToolCall card = ToolCall.builder()
                .id(interactionId)
                .conversationId(cardSessionId)
                .executionId(executionId)
                .toolName(toolName)
                .type(ToolCallType.PROMISE)
                .status(ToolCallStatus.PENDING)
                .title(ToolCall.buildTitleSummary(title))
                .content(contentJson)
                .rawInput(toolCallConverter.rawInput(argsJson))
                .metaData(toolCallConverter.executionMeta(executionId, toolName))
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();

        String peerKey = ctx.peer() == null ? "" : AcpPeer.normalizePeerKey(ctx.peer().getPeerKey());
        CompletableFuture<DecisionKind> future = new CompletableFuture<>();
        PendingApproval pending = new PendingApproval(
                interactionId, ctx.rootSessionId(), cardSessionId, peerKey, resolvedTurnId, future);
        pendingById.put(interactionId, pending);
        permissionRegistry.register(interactionId);

        try {
            toolCallRepository.save(card);
            broadcastCard(ctx.rootSessionId(), cardSessionId, resolvedTurnId, interactionId, title, commandSummary);
            return future.get(DEFAULT_WAIT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            log.warn("外部 ACP 权限审批超时，自动取消: interactionId={}, rootSessionId={}",
                    interactionId, ctx.rootSessionId());
            finalizeCard(interactionId, resolvedTurnId, ToolCallOutcome.CANCELLED, "外部审批超时已自动取消");
            return DecisionKind.CANCELLED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            finalizeCard(interactionId, resolvedTurnId, ToolCallOutcome.CANCELLED, "外部审批已中断");
            return DecisionKind.CANCELLED;
        } catch (Exception e) {
            log.warn("外部 ACP 权限审批异常，自动取消: interactionId={}, error={}", interactionId, e.toString());
            finalizeCard(interactionId, resolvedTurnId, ToolCallOutcome.CANCELLED, "外部审批异常: " + e.getMessage());
            return DecisionKind.CANCELLED;
        } finally {
            pendingById.remove(interactionId, pending);
            permissionRegistry.unregister(interactionId);
        }
    }

    /**
     * 供 {@code AcpSessionFacade#respondInteraction} 拦截处理：
     * 若 {@code interactionId} 属于正在等待的外部 ACP 审批，则校验会话归属与动作合法性后落库、广播并唤醒子进程。
     */
    public Optional<ToolCallDecisionReceipt> tryDecide(long sessionId,
                                                       String interactionId,
                                                       String commandId,
                                                       ToolCallAction action) {
        PendingApproval pending = pendingById.get(interactionId);
        if (pending == null) {
            return Optional.empty();
        }
        if (pending.rootSessionId() != sessionId && pending.sessionId() != sessionId) {
            throw new ClientException("该外部审批交互不属于当前会话");
        }
        if (action != ToolCallAction.APPROVE && action != ToolCallAction.REJECT) {
            throw new ClientException("外部 ACP 权限审批仅支持 approve 或 reject");
        }
        if (!pendingById.remove(interactionId, pending)) {
            return Optional.empty();
        }
        permissionRegistry.unregister(interactionId);
        boolean approved = action == ToolCallAction.APPROVE;
        DecisionKind decision = approved ? DecisionKind.APPROVED : DecisionKind.REJECTED;
        ToolCallOutcome outcome = approved ? ToolCallOutcome.APPROVED : ToolCallOutcome.REJECTED;
        String note = approved ? "用户已批准外部 Agent 执行该操作" : "用户已拒绝外部 Agent 执行该操作";

        ToolCall updated = finalizeCard(interactionId, pending.turnId(), outcome, note);
        pending.future().complete(decision);

        ToolCallVO vo = updated != null ? toolCallConverter.toVO(updated) : null;
        return Optional.of(new ToolCallDecisionReceipt(
                commandId,
                true,
                action.wireValue(),
                vo,
                ResumeDisposition.RUNNING));
    }

    /** 取消某主会话下所有正在等待的外部 ACP 审批（会话停止或取消时调用）。 */
    public void cancelSession(long rootSessionId) {
        cancelMatching(p -> p.rootSessionId() == rootSessionId, "主会话已取消");
    }

    /** 取消某外部 Agent 下所有正在等待的审批（配置变更、停用或删除时调用）。 */
    public void cancelPeer(String peerKey) {
        String normalized = AcpPeer.normalizePeerKey(peerKey);
        if (normalized.isEmpty()) {
            return;
        }
        cancelMatching(p -> normalized.equals(p.peerKey()), "外部 ACP Agent 已停用或配置变更");
    }

    /** 仅取消指定根会话下某个外部 Agent 的挂起审批。 */
    public void cancelPeerInSession(long rootSessionId, String peerKey) {
        String normalized = AcpPeer.normalizePeerKey(peerKey);
        if (normalized.isEmpty()) {
            return;
        }
        cancelMatching(p -> p.rootSessionId() == rootSessionId && normalized.equals(p.peerKey()), "外部子代理已终止");
    }

    /** 精确取消指定归属会话（如单个并行子会话）下某个外部 Agent 的挂起审批，不误伤根会话或其他子会话。 */
    public void cancelSessionPeer(long sessionId, String peerKey) {
        String normalized = AcpPeer.normalizePeerKey(peerKey);
        if (normalized.isEmpty()) {
            return;
        }
        cancelMatching(p -> p.sessionId() == sessionId && normalized.equals(p.peerKey()), "外部子代理已终止");
    }

    private void cancelMatching(Predicate<PendingApproval> predicate, String reason) {
        pendingById.values().stream()
                .filter(predicate)
                .toList()
                .forEach(pending -> {
                    if (pendingById.remove(pending.interactionId(), pending)) {
                        permissionRegistry.unregister(pending.interactionId());
                        finalizeCard(pending.interactionId(), pending.turnId(), ToolCallOutcome.CANCELLED, reason);
                        pending.future().complete(DecisionKind.CANCELLED);
                    }
                });
    }

    private ToolCall finalizeCard(String interactionId, Long turnId, ToolCallOutcome outcome, String reason) {
        ToolCall existing = toolCallRepository.findById(interactionId).orElse(null);
        if (existing == null) {
            return null;
        }
        String rawOutput = toolCallConverter.mutationOutcome(outcome, null, reason);
        if (existing.complete(rawOutput)) {
            toolCallRepository.updateById(existing);
            if (turnId != null && turnViewBroadcaster != null) {
                turnViewBroadcaster.broadcastTurn(turnId, BlockEventType.TURN_SNAPSHOT, null);
            }
        }
        return existing;
    }

    private void broadcastCard(long rootSessionId, long cardSessionId, Long turnId, String interactionId,
                               String title, String commandSummary) {
        if (turnId != null && turnViewBroadcaster != null) {
            turnViewBroadcaster.broadcastTurn(turnId, BlockEventType.TURN_SNAPSHOT, null);
        }
        if (eventPublisher == null) {
            return;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("toolCallId", interactionId);
        payload.put("id", interactionId);
        payload.put("sessionId", cardSessionId);
        payload.put("kind", ToolCallKind.COMMAND.name());
        payload.put("title", title);
        payload.put("command", commandSummary);
        eventPublisher.publishBusiness(rootSessionId, "CARD_PENDING", payload);
    }

    private static String buildTitle(AcpPeer peer, AcpSchema.RequestPermissionRequest req) {
        String agentName = peer != null && peer.getName() != null && !peer.getName().isBlank()
                ? peer.getName() : "外部 ACP Agent";
        String actionTitle = req != null && req.toolCall() != null && req.toolCall().title() != null
                && !req.toolCall().title().isBlank()
                ? req.toolCall().title().trim()
                : "请求执行受控操作";
        return "[" + agentName + "] " + actionTitle;
    }

    private String buildCommandSummary(AcpPeer peer, AcpSchema.RequestPermissionRequest req) {
        StringBuilder sb = new StringBuilder();
        if (req != null && req.toolCall() != null) {
            AcpSchema.ToolCallUpdate tc = req.toolCall();
            if (tc.title() != null && !tc.title().isBlank()) {
                sb.append(tc.title().trim());
            }
            if (tc.rawInput() != null) {
                try {
                    String inputStr = objectMapper.writeValueAsString(tc.rawInput());
                    if (!inputStr.isBlank() && !"{}".equals(inputStr) && !"null".equals(inputStr)) {
                        if (!sb.isEmpty()) {
                            sb.append("\n");
                        }
                        sb.append(inputStr);
                    }
                } catch (Exception ignored) {
                    // 忽略序列化异常，退回标题展示
                }
            }
        }
        if (sb.isEmpty()) {
            sb.append(buildTitle(peer, req));
        }
        return sb.toString();
    }

    private String serializeArgs(AcpPeer peer, AcpSchema.RequestPermissionRequest req, String title) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("description", title);
        if (peer != null) {
            map.put("peerKey", peer.getPeerKey());
            map.put("peerName", peer.getName());
        }
        if (req != null && req.toolCall() != null) {
            map.put("remoteToolCallId", req.toolCall().toolCallId());
            if (req.toolCall().kind() != null) {
                map.put("toolKind", req.toolCall().kind().toString());
            }
            if (req.toolCall().rawInput() != null) {
                map.put("rawInput", req.toolCall().rawInput());
            }
        }
        if (req != null && req.options() != null && !req.options().isEmpty()) {
            List<String> optionNames = req.options().stream()
                    .map(opt -> opt.name() + " (" + opt.kind() + ")")
                    .toList();
            map.put("options", optionNames);
        }
        try {
            return objectMapper.writeValueAsString(map);
        } catch (Exception e) {
            return "{}";
        }
    }

    private Long resolveTurnId(Long turnId, Long executionId) {
        if (turnId != null) {
            return turnId;
        }
        if (executionId == null || executionId <= 0 || chatTurnRepository == null) {
            return null;
        }
        return chatTurnRepository.findByExecutionId(executionId).map(ChatTurn::getId).orElse(null);
    }
}
