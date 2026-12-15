package com.summit.dp.workflow.infrastructure.agentflow;

import com.summit.core.agent.AgentRequest;
import com.summit.core.conf.SensitiveDataSpec;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.agentflow.application.vo.WorkflowRunVO;
import com.summit.dp.execution.ExecutionEventMetadata;
import com.summit.dp.execution.application.service.RuntimeConfigurationService;
import com.summit.dp.session.application.service.ConversationTranscriptService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.domain.model.ChatTurnStatus;
import com.summit.dp.turn.domain.model.TurnAcceptSnapshot;
import com.summit.dp.turn.domain.model.TurnModelSnapshot;
import com.summit.dp.workflow.infrastructure.harness.ExecutionIdentity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * 工作流节点子会话落账：建子轮次、写入执行事件归属元数据并追加节点任务输入消息。
 *
 * <p>与 {@code DelegationRecorder} 同口径：帧事件投影与消息库查询依赖 {@code chat_turn}
 * 与带 {@code turnId} 的事件元数据，缺这一步时前端子会话面板能看到会话头与用量却显示「暂无消息」。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentFlowSubSessionRecorder {

    private final ChatTurnService chatTurnService;
    private final ConversationTranscriptService transcriptService;
    private final RuntimeConfigurationService runtimeConfigurations;
    private final SessionRepository sessionRepository;

    /**
     * 在创建框架 {@code Execution} 前完成轮次与用户输入建行，并将事件元数据挂到请求上。
     *
     * @param run          所属工作流运行实例
     * @param request      即将建立执行的节点请求
     * @param subSessionId 节点本次独立子会话标识
     * @param agent        节点绑定的 Agent
     * @param taskText     节点组装好的输入任务正文
     */
    public void record(WorkflowRunVO run, AgentRequest request, long subSessionId, AgentVO agent, String taskText) {
        long rootSessionId = run.sessionId();
        Long parentTurnId = run.turnId();
        long historyRevision = resolveHistoryRevision(rootSessionId);

        SensitiveDataSpec modelSpec = request.getModelConfigSpec();
        TextModelConfig model = modelSpec == null
                ? null
                : runtimeConfigurations.resolveModel(modelSpec.getId(), modelSpec.getVersion());
        long childTurnId = chatTurnService.acceptTurn(
                subSessionId,
                rootSessionId,
                parentTurnId,
                ExecutionIdentity.numericOrNull(request.getExecutionId()),
                TurnAcceptSnapshot.plain(model == null
                        ? TurnModelSnapshot.of(null, null, null)
                        : TurnModelSnapshot.of(model.getModelName(), null, model.getReasoningEffort())));

        request.runtimeParametersOrDefault().setEventMetaData(ExecutionEventMetadata.ofSubAgent(
                rootSessionId,
                subSessionId,
                childTurnId,
                parentTurnId,
                historyRevision,
                agent == null ? null : agent.getId(),
                agent == null ? null : agent.getName()));

        try {
            transcriptService.appendUser(subSessionId, rootSessionId, childTurnId, UserMessageEntity.from(taskText));
        } catch (RuntimeException error) {
            markTerminalQuietly(rootSessionId, request.getExecutionId(), ChatTurnStatus.FAILED);
            throw error;
        }
    }

    /**
     * 安全收口尚未交由框架执行或启动前取消的子轮次，避免在库里留下孤立 ACCEPTED 轮次。
     */
    public void markTerminalQuietly(Long rootSessionId, String executionId, ChatTurnStatus status) {
        if (ExecutionIdentity.numericOrNull(executionId) == null || status == null) {
            return;
        }
        try {
            chatTurnService.markTerminal(executionId, status, null, null, null, Instant.now(), rootSessionId);
        } catch (RuntimeException markFailure) {
            log.warn("收口工作流节点子轮次失败: executionId={}, status={}, reason={}",
                    executionId, status, markFailure.toString());
        }
    }

    private long resolveHistoryRevision(long rootSessionId) {
        Long revision = sessionRepository.findById(rootSessionId)
                .map(Session::getHistoryRevision)
                .orElse(1L);
        return revision == null || revision <= 0L ? 1L : revision;
    }
}
