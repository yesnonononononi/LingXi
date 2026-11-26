package com.summit.dp.session.application.port;

import java.util.Collection;

/**
 * 会话操作与执行状态的互斥闸门：会话还有线程在写时，删除会话、换绑协作团队这类
 * 「让运行中的编排与库中事实对不上」的操作一律先被拦下。
 *
 * <p><b>为什么删除必须先问执行</b>：会话行一删，仍在跑的线程并不知情 —— 它收尾时会保存检查点、
 * 写工具卡片、落终态执行行。这些行全部指向一个已经消失的会话，谁也不会再来清理它们。</p>
 *
 * <p><b>为什么换绑团队也要问</b>：本轮编排身份（团队 → 指挥者 → 系统提示词与工具清单）已在执行
 * 快照里固化，中途换绑会让「本轮按 A 队跑、恢复后按 B 队跑」。挂起态放行 —— 挂起的执行没有线程
 * 在写，恢复前换绑正是用户改主意的时机。</p>
 *
 * <p><b>为什么是拒绝而不是「顺手停掉」</b>：停止是异步的，取消信号发出后线程还要跑一段收尾，
 * 调用方等不到它；要么阻塞等一个不确定的时间，要么留下竞态。直接拒绝最诚实：前端本来就不允许
 * 对运行中的会话做这些操作（{@code isSessionActive}），后端把同一条规则变成硬约束。</p>
 */
public interface SessionExecutionGuard {

    /**
     * 会话树里还有正在跑的执行就抛业务异常。
     *
     * <p>只拦「真的还有线程」的状态：{@code RUNNING} 与刚受理的 {@code CREATED}。
     * {@code SUSPENDED} 不拦 —— 挂起没有任何线程在写。</p>
     *
     * <p>判据只有一份，文案由调用方给：删除与换绑要对用户说的动作不同。</p>
     *
     * @param sessionIds       整棵会话树的会话 id
     * @param rejectionMessage 拒绝时抛给用户的文案
     * @throws com.summit.dp.shared.exception.ClientException 仍有执行在跑
     */
    void requireNoRunningExecution(Collection<Long> sessionIds, String rejectionMessage);

    /** 删除会话树的默认文案。 */
    default void requireNoRunningExecution(Collection<Long> sessionIds) {
        requireNoRunningExecution(sessionIds, "会话仍在执行中，请先停止后再删除");
    }

    /**
     * 整库范围内还有正在跑的执行就抛业务异常（用于全量清空前检查，避免把全量 sessionId 拼进 IN）。
     */
    default void requireNoAnyRunningExecution() {
    }
}
