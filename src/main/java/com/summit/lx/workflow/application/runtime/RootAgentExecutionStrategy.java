package com.summit.lx.workflow.application.runtime;

import com.summit.core.agent.Execution;
import com.summit.core.agent.ExecutionState;
import com.summit.lx.workflow.application.chat.RuntimeContext;

/**
 * 根会话受理、执行与停止策略。
 *
 * <p>由 {@link com.summit.lx.workflow.application.chat.PreparedChatExecutor} 与
 * {@link com.summit.lx.workflow.application.chat.SessionExecutionStopper} 面向本接口编排：
 * 事务边界、运行资格释放（{@code forceRelease}/{@code finishRoot}）、待投递输入唤醒与
 * 锁外 {@code TurnPostEnd} 广播由编排底座统一兜底，各实现类只关注自身执行内核。</p>
 */
public interface RootAgentExecutionStrategy extends AgentKindStrategy {

    /**
     * 受理事务内登记执行行。
     *
     * @param context 已写入 turnId 的运行上下文
     * @return 挂好执行句柄的上下文（不依赖框架 {@link Execution} 时可原样返回）
     */
    RuntimeContext admitExecution(RuntimeContext context);

    /**
     * 执行本轮对话内核并返回终态结果。
     *
     * @param context 已受理的运行上下文
     * @return 本轮执行产物（框架执行对象与终态）
     */
    RootExecutionOutcome execute(RuntimeContext context);

    /** 轮次收尾后是否需要检查待投递输入唤醒；默认在存在数字 executionId 时检查。 */
    default boolean shouldWakeupPendingInput(RuntimeContext context) {
        return true;
    }

    /** 停止或中断根会话时触发该类别专属的取消动作；本地执行走通用控制通道，默认空实现。 */
    default void cancelRoot(long rootSessionId) {
    }

    /** 根会话执行内核的统一返回结果。 */
    record RootExecutionOutcome(Execution execution, ExecutionState terminalState) {

        /** 携带框架执行对象的结果（本地 Harness 运行时）。 */
        public static RootExecutionOutcome ofExecution(Execution execution) {
            ExecutionState state = execution == null ? null : execution.getExecutionState();
            return new RootExecutionOutcome(execution, state);
        }

        /** 仅携带终态的结果（无本地框架执行对象的远端运行时）。 */
        public static RootExecutionOutcome ofTerminalState(ExecutionState terminalState) {
            return new RootExecutionOutcome(null, terminalState);
        }
    }
}
