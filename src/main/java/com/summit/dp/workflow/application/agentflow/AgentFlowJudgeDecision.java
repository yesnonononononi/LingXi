package com.summit.dp.workflow.application.agentflow;

import com.summit.dp.shared.exception.ClientException;

/**
 * 只读裁判故障时用户在界面上做的抉择。
 *
 * <p>裁判自己没判成时，运行停在当前节点等这一票 —— 四种去向对应四种真实意图：
 * 认为节点其实做成了、认为它就是没做成、再问一次裁判、还是干脆放弃这条运行。</p>
 */
public enum AgentFlowJudgeDecision {

    /** 按成功继续：当作节点已通过，沿成功分支往下走。 */
    CONTINUE_SUCCESS,
    /** 按失败跳转：带裁判给出的原因走失败分支（没有失败分支就收口失败）。 */
    ROUTE_FAIL,
    /** 重试审查：再问一次只读裁判，仍故障就继续停在原地等抉择。 */
    RETRY_JUDGE,
    /** 终止运行：节点与运行都按失败收口，不再续跑。 */
    TERMINATE;

    public static AgentFlowJudgeDecision parse(String value) {
        if (value == null || value.isBlank()) {
            throw new ClientException("裁判故障抉择不能为空");
        }
        try {
            return valueOf(value.trim());
        } catch (IllegalArgumentException error) {
            throw new ClientException("未知的裁判故障抉择: " + value);
        }
    }
}
