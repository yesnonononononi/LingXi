package com.summit.lx.workflow.application.runtime;

import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.workflow.infrastructure.tools.arguments.CallSubAgentToolArgument;

/**
 * 子代理委派与取消策略。
 *
 * <p>由 {@link com.summit.lx.workflow.infrastructure.tools.sub_agent.CallSubAgentTool} 与
 * {@link com.summit.lx.workflow.application.chat.SessionExecutionStopper} 按目标智能体的
 * {@link com.summit.lx.agent.domain.model.AgentKind} 分发，实现新增类别零分支扩展。</p>
 *
 * <p>新类别通常直接继承 {@link AbstractSubAgentDelegationStrategy} 复用「加锁 → 解析/建行子会话 →
 * 待启动登记 → 异常回滚 → 受理回执渲染」通用底座。</p>
 */
public interface SubAgentDelegationStrategy extends AgentKindStrategy {

    /**
     * 当父执行处于只读档位时，校验该类别的目标智能体是否允许被委派。
     *
     * <p>安全边界不提供默认放行实现，每个新增智能体类别必须显式声明自身在只读档下的准入姿态。</p>
     *
     * @param agent 目标智能体
     * @return {@code null} 表示允许；否则返回明确拒绝原因
     */
    ToolExecuteResult validateReadOnlyDelegation(AgentVO agent);

    /** 执行该类别的子代理异步委派（通用参数解析、团队/可委派资格与只读校验已完成）。 */
    ToolExecuteResult delegate(SubAgentDelegationContext context);

    /**
     * 终止单个子会话时触发该类别专属的额外取消动作（如通知远端 ACP 节点取消）。
     *
     * @return {@code true} 表示实际发出了类别专属的取消通知
     */
    default boolean cancelChild(long rootSessionId, long childSessionId, Agent agent) {
        return false;
    }

    /** 子代理委派上下文（收敛工具执行入参）。 */
    record SubAgentDelegationContext(
            ToolExecution toolExecution,
            CallSubAgentToolArgument argument,
            AgentVO agent,
            TeamVO team,
            String workDir
    ) {
    }
}
