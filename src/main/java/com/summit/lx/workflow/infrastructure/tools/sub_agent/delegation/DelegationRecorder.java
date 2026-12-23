package com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation;

import com.summit.core.agent.AgentRequest;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.workflow.application.chat.SubSessionTurnRecorder;
import com.summit.lx.workflow.application.chat.SubSessionTurnRecorder.ChildTurn;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 委派落账：说出一次委派在归属链上的位置，记录口径交给 {@link SubSessionTurnRecorder}。
 *
 * <p>从 {@code CallSubAgentTool} 拆出的记录职责：编排器只决定「何时记」，本类独占「这次委派归谁、
 * 属于哪一代际」。子轮次与用户消息的写法定在 {@link SubSessionTurnRecorder}，委派与工作流节点共用。</p>
 *
 * <p><b>归属来源</b>：父轮次取自发起本次委派的工具执行的事件元数据，不反查执行对应的轮次；
 * 历史代际同样沿用它 —— 子执行与父执行属于同一根会话的同一代际，子执行不得自行推进代际
 * （那属于重发路径）。</p>
 */
@Component
@RequiredArgsConstructor
public class DelegationRecorder {

    private final SubSessionTurnRecorder turns;

    /**
     * 记录一次委派。
     *
     * @return 子轮次 id（本次委派自己的轮次，用量与消息归属都以它为准）
     * @throws RuntimeException transcript 写失败时原样上抛 —— 消息没写成就<b>不留孤立轮次</b>，
     *                          轮次已在记录方收口为失败终态
     */
    public long record(Long rootSessionId, ToolExecution toolExecution, AgentRequest request,
                       Long numericSubSessionId, String subSessionId, AgentVO agent, String task) {
        Map<String, Object> parentMetadata = toolExecution.getEventMetaData();
        return turns.record(new ChildTurn(rootSessionId, numericSubSessionId,
                ExecutionEventMetadata.turnId(parentMetadata),
                historyRevision(parentMetadata), request, agent, task));
    }

    /** 父元数据缺失代际时回落 1，与根会话默认值一致。 */
    private static long historyRevision(Map<String, Object> parentMetadata) {
        Long parentRevision = ExecutionEventMetadata.parseHistoryRevision(parentMetadata);
        return parentRevision == null || parentRevision <= 0L ? 1L : parentRevision;
    }
}
