package com.summit.dp.workflow.domain.pending.repo;

import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.dp.workflow.domain.pending.model.PendingTask;

import java.util.List;
import java.util.Optional;

/**
 * 待发送任务仓储。
 *
 * <p>所有查询都是「按会话 + 顺序」，没有全表扫描入口：队列天然是会话私有的。</p>
 */
public interface PendingTaskRepository extends RepositoryTemplate<PendingTask, Long> {

    /** 该会话按排队顺序排列的全部任务（快照展示用）。 */
    List<PendingTask> findBySession(long sessionId);

    /**
     * 队头任务，且只有队头是 PENDING 时才返回。
     *
     * <p>门禁在队头：队头不可派发就整队停摆，不向后跳。跳过队头等于打乱用户排的顺序，
     * 也会让「暂停」形同虚设 —— 用户还没点继续，后面的消息已经自己发出去了。</p>
     */
    Optional<PendingTask> findDispatchableHead(long sessionId);

    /**
     * 按给定顺序把该会话的顺序列重编号为 {@code 0..n-1}。
     *
     * <p>只写顺序列，不动任务本身的任何字段；整批改写必须在调用方的事务里完成
     * （见 {@code PendingTaskOrdering}），否则派发扫描可能读到「改了一半」的顺序，
     * 把用户正在往下挪的那条当成队头发出去。</p>
     */
    void renumber(long sessionId, List<Long> orderedIds);

    /** 该会话是否有待发送任务（{@code PendingInputProbe} 的判据）。 */
    boolean existsBySession(long sessionId);

    /** 该会话的任务条数（入队限额用）。 */
    int countBySession(long sessionId);

    /** 全表任务条数：进程级上限用它，避免某个会话之外的地方无限堆积。 */
    int countAll();

    /** 有可派发任务的会话（兜底扫描用）。 */
    List<Long> findDispatchableSessions();

    /** 启动时把上次进程遗留的 PENDING 全部标成待确认，返回受影响行数。 */
    int markLegacyAwaitingConfirm();

    /** 会话删除时清空该会话的任务。 */
    int deleteBySession(long sessionId);

    /**
     * 整笔覆盖「可编辑列」：正文、附件、模型、执行体、计划模式、状态、失败原因、更新时间。
     *
     * <p>不能用通用的 `updateById`：它的空值策略是「非 null 才写」，于是「把模型清回默认」
     * （`model_id = null`）永远不会落库，用户看到的是「改了但没变」。这里用显式 set 覆盖。</p>
     */
    void updateEditable(PendingTask task);
}
