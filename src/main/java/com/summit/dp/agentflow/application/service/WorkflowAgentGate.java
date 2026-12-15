package com.summit.dp.agentflow.application.service;

import com.summit.dp.agent.application.service.AgentService;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.agentflow.domain.model.Workflow;
import com.summit.dp.agentflow.domain.model.WorkflowNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 节点绑定的 Agent 必须真实存在的门禁：模板存盘与运行启动各查一次，两处共用同一道口径。
 *
 * <p>Agent 会在模板存盘之后被删掉。存盘不拦，用户能存下一份永远跑不起来的模板；
 * 启动不拦，则要等节点真跑起来才发现 Agent 没了，前面几个节点白跑。</p>
 */
@Component
@RequiredArgsConstructor
public class WorkflowAgentGate {

    private final AgentService agentService;

    /** 模板里每个节点绑定的 Agent 都要在 {@code agents.json} 里查得到。 */
    public void requireExisting(Workflow template) {
        List<WorkflowNode> nodes = template.getNodes();
        if (nodes.isEmpty()) {
            return;
        }
        template.requireAgents(existingAgentIds(
                nodes.stream().map(node -> node.getContent().agentId()).toList()));
    }

    private Set<Long> existingAgentIds(Collection<Long> agentIds) {
        List<AgentVO> found = agentService.queryIn(agentIds).getData();
        if (found == null) {
            return Set.of();
        }
        return found.stream()
                .map(AgentVO::getId)
                .collect(Collectors.toSet());
    }
}
