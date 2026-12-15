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
     * 启动清扫：把遗留未终态的节点实例（PREPARED / RUNNING / SUSPENDED）条件更新为 INTERRUPTED。
     *
     * @param now 收口时间（写入 end_at / update_at）
     * @return 被收口的行数
     */
    int interruptUnfinished(Instant now);
}
