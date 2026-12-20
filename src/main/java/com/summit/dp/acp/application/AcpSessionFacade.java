package com.summit.dp.acp.application;

import com.summit.ddd.application.vo.PageResult;
import com.summit.dp.acp.contract.AcpHistoryPage;
import com.summit.dp.acp.contract.AcpRequests;
import com.summit.dp.acp.contract.ContentBlock;
import com.summit.dp.acp.contract.SessionSnapshot;
import com.summit.dp.acp.infrastructure.AcpSseTransport;
import com.summit.dp.execution.application.service.ExecutionLocator;
import com.summit.dp.session.application.command.SessionCommand;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.model.SessionExecutionBinding;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.SessionMessagePageVO;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.toolcall.api.dto.ToolCallDecisionCommand;
import com.summit.dp.toolcall.api.dto.ToolCallDecisionReceipt;
import com.summit.dp.toolcall.domain.model.ToolCallAction;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.workflow.application.chat.ChatAcceptanceVO;
import com.summit.dp.workflow.application.acp.ExternalPermissionBroker;
import com.summit.dp.workflow.application.chat.ChatCommand;
import com.summit.dp.workflow.application.chat.ChatService;
import com.summit.dp.workflow.application.decision.VersionedToolCallDecisionService;
import com.summit.dp.workflow.application.session.SessionBranchService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * ACP 统一会话门面：复用现有会话、分叉、受理与审批引擎，对外提供同构控制面语义。
 */
@Service
@RequiredArgsConstructor
public class AcpSessionFacade {

    private final SessionService sessionService;
    private final SessionBranchService sessionBranchService;
    private final ChatService chatService;
    private final VersionedToolCallDecisionService decisionService;
    private final ExecutionLocator executionLocator;
    private final AcpConfigService configService;
    private final AcpSseTransport sseTransport;
    private final AcpEventMapper eventMapper;
    private final AcpHistoryMapper historyMapper;

    @Autowired(required = false)
    private ExternalPermissionBroker externalPermissionBroker;

    /** 创建或幂等获取会话，并按需应用初始会话级配置。 */
    public SessionSnapshot create(AcpRequests.CreateSessionRequest request) {
        AcpRequests.CreateSessionRequest body = request == null
                ? new AcpRequests.CreateSessionRequest(null, null, null, null, null, null, null)
                : request;
        SessionExecutionBinding binding = new SessionExecutionBinding(
                parseNullableId(body.teamId(), "teamId"),
                parseNullableId(body.executorAgentId(), "executorAgentId"));
        SessionVO created = sessionService.ensureDraft(body.name(), body.cwd(), binding).getData();
        if (created == null || created.getId() == null) {
            throw new ClientException("创建会话失败");
        }
        if (body.mode() != null || body.modelId() != null || body.permissionMode() != null) {
            return configService.applyPatch(created.getId(),
                    new AcpRequests.ConfigPatchRequest(body.mode(), body.modelId(), body.permissionMode()));
        }
        return configService.toSnapshot(created);
    }

    /** 按可选 {@code cwd} 过滤列出会话。 */
    public List<SessionSnapshot> list(String cwd, Integer page, Integer pageSize) {
        PageResult<SessionVO> result = sessionService.list(page == null ? 1 : page,
                pageSize == null ? 50 : pageSize, cwd).getData();
        if (result == null || result.getRecords() == null) {
            return List.of();
        }
        return result.getRecords().stream().map(configService::toSnapshot).toList();
    }

    /** 加载指定会话的快照视图。 */
    public SessionSnapshot load(long sessionId) {
        SessionVO vo = sessionService.findById(sessionId).getData();
        if (vo == null) {
            throw new ClientException("会话不存在: " + sessionId);
        }
        return configService.toSnapshot(vo);
    }

    /**
     * 一页会话历史（{@code session/load} 回放用）：按轮次游标取块视图，再投影成 ACP 事件序列。
     *
     * <p>游标语义与 {@code /session/{id}/messages} 同一份：{@code nextCursor} 指向更早的一页，
     * 调用方倒序取全后正序回放。历史正在变更时服务层会报错，此处不拿半份历史冒充全量。</p>
     */
    public AcpHistoryPage history(long sessionId, String cursor, Integer size) {
        SessionMessagePageVO page = sessionService.messages(sessionId, cursor, size).getData();
        if (page == null) {
            throw new ClientException("会话不存在: " + sessionId);
        }
        return new AcpHistoryPage(Long.toString(sessionId), historyMapper.turns(page.getTurnViews()),
                page.getNextCursor(), page.isHasMore());
    }

    /**
     * 设置会话标题（对应 ACP {@code session/set_title}），返回改名后的快照。
     *
     * <p>走 {@code SessionService#update} 的改名链路：领域侧 {@code Session.rename} 会把名字归给用户，
     * 此后首条消息的自动改名不再覆盖它，与 ACP 「响应后不再用生成的标题替换」的要求一致。</p>
     */
    public SessionSnapshot rename(long sessionId, String title) {
        if (title == null || title.isBlank()) {
            throw new ClientException("会话标题不能为空");
        }
        sessionService.update(new SessionCommand(sessionId, title.trim()));
        SessionVO renamed = sessionService.findById(sessionId).getData();
        if (renamed == null) {
            throw new ClientException("会话不存在: " + sessionId);
        }
        return configService.toSnapshot(renamed);
    }

    /** 从指定轮次分叉新会话。 */
    public SessionSnapshot fork(long sessionId, AcpRequests.ForkSessionRequest request) {
        Long fromTurnId = request == null ? null : parseNullableId(request.fromTurnId(), "fromTurnId");
        if (fromTurnId == null) {
            throw new ClientException("fromTurnId 不能为空");
        }
        SessionVO forked = sessionBranchService.branch(sessionId, fromTurnId).getData();
        if (forked == null) {
            throw new ClientException("分叉会话失败");
        }
        return configService.toSnapshot(forked);
    }

    /** 删除会话并清理其事件序号计数器。 */
    public void delete(long sessionId) {
        sessionService.del(sessionId);
        eventMapper.clearSession(sessionId);
    }

    /** 更新会话级配置（mode / modelId / permissionMode）。 */
    public SessionSnapshot patchConfig(long sessionId, AcpRequests.ConfigPatchRequest request) {
        return configService.applyPatch(sessionId, request);
    }

    /**
     * 受理一轮对话：同步返回 {@code turnId}，流式事件继续走会话级 {@code GET /sessions/{id}/events}。
     */
    public AcpRequests.PromptAcceptedResponse prompt(long sessionId, AcpRequests.PromptRequest request) {
        if (request == null || request.prompt() == null || request.prompt().isEmpty()) {
            throw new ClientException("prompt 不能为空");
        }
        StringBuilder text = new StringBuilder();
        List<String> imageUrls = new ArrayList<>();
        for (ContentBlock block : request.prompt()) {
            if (block instanceof ContentBlock.TextBlock tb && tb.text() != null) {
                if (!text.isEmpty()) {
                    text.append('\n');
                }
                text.append(tb.text());
            } else if (block instanceof ContentBlock.ImageBlock ib) {
                if (ib.uri() != null && !ib.uri().isBlank()) {
                    imageUrls.add(ib.uri());
                } else if (ib.data() != null && !ib.data().isBlank()) {
                    String mime = ib.mimeType() == null || ib.mimeType().isBlank() ? "image/png" : ib.mimeType();
                    imageUrls.add("data:" + mime + ";base64," + ib.data());
                }
            }
        }
        SessionVO session = sessionService.findById(sessionId).getData();
        String cwd = session == null ? null : session.getCwd();
        SubmitMode mode = resolveSubmitMode(request.mode(), session);
        String commandId = request.commandId() == null || request.commandId().isBlank()
                ? UUID.randomUUID().toString()
                : request.commandId().trim();

        ChatCommand command = new ChatCommand(
                text.toString(),
                new ChatCommand.Target(sessionId, null, cwd, null, null),
                mode,
                ChatCommand.Attachments.of(List.of(), imageUrls, List.of()),
                List.of(),
                commandId);
        ChatAcceptanceVO acceptance = chatService.acceptCommand(command).getData();
        if (acceptance == null) {
            throw new ClientException("受理对话请求失败");
        }
        String turnId = acceptance.getTurnId() == null ? null : Long.toString(acceptance.getTurnId());
        String state = acceptance.isStopped() ? "CANCELLED"
                : acceptance.getPendingId() != null ? "QUEUED" : "ACCEPTED";
        return new AcpRequests.PromptAcceptedResponse(
                Long.toString(sessionId), turnId, !acceptance.isStopped(), state);
    }

    /** 订阅会话级 ACP SSE 事件流（传入子会话时自动归并到根会话事件桶）。 */
    public SseEmitter events(long sessionId) {
        if (sessionId <= 0) {
            throw new ClientException("会话标识不合法: " + sessionId);
        }
        long rootSessionId = executionLocator.resolveRootSessionId(sessionId);
        return sseTransport.connect(rootSessionId);
    }

    /** 中断当前正在执行的轮次（含子会话）。 */
    public void cancel(long sessionId) {
        chatService.stop(sessionId);
    }

    /**
     * 响应挂起的人工审批或提问：直接适配 {@link VersionedToolCallDecisionService}，
     * 保留数据库乐观锁、幂等与崩溃续审能力。
     */
    public ToolCallDecisionReceipt respondInteraction(long sessionId, String interactionId,
                                                      AcpRequests.InteractionResponseRequest request) {
        if (request == null || request.action() == null || request.action().isBlank()) {
            throw new ClientException("action 不能为空");
        }
        ToolCallAction action = parseAction(request.action());
        String commandId = request.commandId() == null || request.commandId().isBlank()
                ? UUID.randomUUID().toString()
                : request.commandId().trim();
        if (externalPermissionBroker != null) {
            var externalReceipt = externalPermissionBroker.tryDecide(sessionId, interactionId, commandId, action);
            if (externalReceipt.isPresent()) {
                return externalReceipt.get();
            }
        }
        return decisionService.decide(new ToolCallDecisionCommand(
                sessionId, interactionId, commandId, request.expectedVersion(), action, request.text()));
    }

    private static SubmitMode resolveSubmitMode(String requestedMode, SessionVO session) {
        if (requestedMode != null && !requestedMode.isBlank()) {
            return SubmitMode.parseStrict(requestedMode);
        }
        if (session != null && session.getSubmitMode() != null && !session.getSubmitMode().isBlank()) {
            return SubmitMode.parseStrict(session.getSubmitMode());
        }
        return SubmitMode.AUTO;
    }

    private static ToolCallAction parseAction(String raw) {
        String normalized = raw.trim().toUpperCase();
        return switch (normalized) {
            case "APPROVE", "APPROVED", "ALLOW" -> ToolCallAction.APPROVE;
            case "REJECT", "REJECTED", "DENY" -> ToolCallAction.REJECT;
            case "ANSWER" -> ToolCallAction.ANSWER;
            default -> throw new ClientException("不支持的交互动作: " + raw);
        };
    }

    private static Long parseNullableId(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            throw new ClientException(field + " 格式不正确: " + raw);
        }
    }
}
