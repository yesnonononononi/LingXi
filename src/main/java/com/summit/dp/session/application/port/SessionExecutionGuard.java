package com.summit.dp.session.application.port;

import java.util.Collection;

/**
 * 会话操作与执行状态的互斥闸门：会话还挂着一次没走完的执行时，删除会话、换绑协作团队这类
 * 「让已固化的编排与库中事实对不上」的操作一律先被拦下。
 *
 * <p>两道判据的差别只有一个：<b>挂起算不算「还没结束」</b>。</p>
 * <ul>
 *   <li><b>删除</b>（{@link #requireNoRunningExecution}）：只拦真有线程在写的 {@code CREATED} /
 *       {@code RUNNING}。挂起的执行没有线程在跑，删掉会话正等于放弃这次挂起。</li>
 *   <li><b>换绑团队</b>（{@link #requireNoUnfinishedExecution}）：连 {@code SUSPENDED} 也拦。
 *       一轮执行的编排身份（团队 → 主理人 → 系统提示词与成员名单）在执行快照里固化，
 *       恢复不重建提示词 —— 换绑后恢复会出现「主理人顶着旧队人设、委派却按新队解析」，
 *       恢复出来的主理人不认识之前的队员。所以口径是<b>一次完整执行生命周期内不允许换团队</b>，
 *       要换就等这一轮结束（完成 / 失败 / 取消）。</li>
 * </ul>
 *
 * <p><b>为什么是拒绝而不是「顺手停掉」</b>：停止是异步的，取消信号发出后线程还要跑一段收尾，
 * 调用方等不到它；要么阻塞等一个不确定的时间，要么留下竞态。直接拒绝最诚实：前端本来就不允许
 * 对进行中的会话做这些操作（{@code isSessionActive}），后端把同一条规则变成硬约束。</p>
 */
public interface SessionExecutionGuard {

    /**
     * 会话树里还有线程在写就抛业务异常（删除会话的判据）。
     *
     * <p>只拦 {@code RUNNING} 与刚受理的 {@code CREATED}；{@code SUSPENDED} 不拦。</p>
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
     * 会话树里还有<b>未终结</b>的执行（{@code CREATED} / {@code RUNNING} / {@code SUSPENDED}）
     * 就抛业务异常（换绑协作团队的判据）。
     *
     * <p>挂起也要拦：那一轮的编排身份已经固化在快照里，恢复不重建提示词。</p>
     *
     * @param sessionIds       整棵会话树的会话 id
     * @param rejectionMessage 拒绝时抛给用户的文案
     * @throws com.summit.dp.shared.exception.ClientException 还有执行没走完
     */
    void requireNoUnfinishedExecution(Collection<Long> sessionIds, String rejectionMessage);

    /**
     * 整库范围内还有正在跑的执行就抛业务异常（用于全量清空前检查，避免把全量 sessionId 拼进 IN）。
     */
    default void requireNoAnyRunningExecution() {
    }
}
