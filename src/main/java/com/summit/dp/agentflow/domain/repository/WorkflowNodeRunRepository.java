package com.summit.dp.agentflow.domain.repository;

import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.dp.agentflow.domain.model.WorkflowNodeRun;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** 节点运行实例仓储：始终按所属运行实例成组读写。 */
public interface WorkflowNodeRunRepository extends RepositoryTemplate<WorkflowNodeRun, Long> {

    /** 一次运行的全部节点实例，按模板里的排序位置排列。 */
    List<WorkflowNodeRun> findByRunId(long workflowRuntimeId);

    /** 删运行实例时连坐清掉它的节点实例（与删运行实例同一事务）。 */
    void deleteByRunId(long workflowRuntimeId);

    /** 会话删除的级联清理：把归属这些会话的节点实例一并删掉。 */
    void deleteBySessionIds(Collection<Long> sessionIds);

    /**
     * 启动清扫：只把归属未终态运行的未终态节点实例条件更新为 INTERRUPTED，避免误伤已完结历史运行里未触达的 PREPARED 分支节点。
     *
     * @param runIds 未终态运行实例标识集合
     * @param now    收口时间（写入 end_at / update_at）
     * @return 被收口的行数
     */
    int interruptUnfinishedByRunIds(Collection<Long> runIds, Instant now);

    /**
     * 无驱动线程直接停止运行时，把该运行下仍未终态的节点实例一并收口为 CANCELLED。
     *
     * @param workflowRuntimeId 运行实例标识
     * @param now               收口时间（写入 end_at / update_at）
     * @return 被收口的行数
     */
    int cancelUnfinishedByRunId(long workflowRuntimeId, Instant now);
}
