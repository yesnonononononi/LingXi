package com.summit.dp.workflow.infrastructure.agentflow;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.Execution;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.agentflow.application.vo.WorkflowRunVO;
import com.summit.dp.execution.ExecutionEventMetadata;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionSource;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.turn.domain.model.ChatTurnStatus;
import com.summit.dp.workflow.application.chat.SubSessionTurnRecorder;
import com.summit.dp.workflow.application.chat.SubSessionTurnRecorder.ChildTurn;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 工作流节点子会话的生命周期：落账（轮次、事件归属、任务消息）、失败收口与模型上下文回写。
 *
 * <p>节点执行与委派是同一类子执行，记录口径统一在 {@link SubSessionTurnRecorder}；
 * 本类只说清节点这边的归属 —— 父轮次是所属运行发起的那一轮，历史代际取根会话当前的代际。</p>
 */
@Component
@RequiredArgsConstructor
public class AgentFlowSubSessionRecorder {

    private final SubSessionTurnRecorder turns;
    private final SessionRepository sessionRepository;
    private final ModelContextService modelContextService;

    /**
     * 在建立框架 {@code Execution} 前完成节点子会话的轮次与用户输入落账。
     *
     * @param run          所属工作流运行实例
     * @param request      即将建立执行的节点请求
     * @param subSessionId 节点本次独立子会话标识
     * @param agent        节点绑定的 Agent
     * @param taskText     节点组装好的输入任务正文
     */
    public void record(WorkflowRunVO run, AgentRequest request, long subSessionId, AgentVO agent, String taskText) {
        long rootSessionId = run.sessionId();
        turns.record(new ChildTurn(rootSessionId, subSessionId, run.turnId(),
                historyRevision(rootSessionId), request, agent, taskText));
        Map<String, Object> enriched = ExecutionEventMetadata.withSessionSource(
                request.runtimeParametersOrDefault().getEventMetaData(),
                SessionSource.WORKFLOW_NODE.name());
        request.runtimeParametersOrDefault().setEventMetaData(enriched);
    }

    /**
     * 收口尚未交由框架执行、或启动前就被取消的子轮次，避免库里留下孤立 ACCEPTED 轮次。
     *
     * @param rootSessionId 根会话标识
     * @param executionId   节点执行的框架执行标识
     * @param status        要落的终态
     */
    public void markTerminalQuietly(long rootSessionId, String executionId, ChatTurnStatus status) {
        turns.markTerminalQuietly(rootSessionId, executionId, status);
    }

    /**
     * 节点跑完后把子会话的模型上下文落成终态那一份，与委派子执行同口径。
     *
     * <p>挂起续跑的那一段不由这里管：续跑路径（命令审批、裁判决策）自己会回写上下文。</p>
     *
     * @param subSessionId 节点本次独立子会话标识
     * @param execution    已进入终态或挂起点的节点执行
     */
    public void persistContext(long subSessionId, Execution execution) {
        modelContextService.replace(subSessionId, execution.getMessages());
    }

    /** 根会话当前的历史代际；取不到或非正数时回落 1，与根会话默认值一致。 */
    private long historyRevision(long rootSessionId) {
        Long revision = sessionRepository.findById(rootSessionId)
                .map(Session::getHistoryRevision)
                .orElse(1L);
        return revision == null || revision <= 0L ? 1L : revision;
    }
}
