package com.summit.dp.agentflow.domain.repository;

import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.dp.agentflow.domain.model.WorkflowRun;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/** 工作流运行实例仓储：按会话与按模板两条查询入口，其余走通用 CRUD。 */
public interface WorkflowRunRepository extends RepositoryTemplate<WorkflowRun, Long> {

    /** 某个会话的全部运行实例，最近的在前。 */
    List<WorkflowRun> findBySessionId(long sessionId);

    /** 某个模板的全部运行实例，最近的在前。 */
    List<WorkflowRun> findByWorkflowId(long workflowId);

    /** 批量判断哪些会话触发过工作流运行（单次 IN 查询，仅返回存在运行记录的 sessionId）。 */
    Set<Long> findSessionIdsWithRuns(Collection<Long> sessionIds);

    /** 按标识删除；不存在时什么也不做。 */
    void deleteById(long id);

    /** 会话删除的级联清理：把归属这些会话的运行实例一并删掉。 */
    void deleteBySessionIds(Collection<Long> sessionIds);

    /** 查找进程重启时遗留的未终态运行实例标识（PREPARED / RUNNING / SUSPENDED）。 */
    List<Long> findUnfinishedIds();

    /**
     * 启动清扫：把进程崩溃时遗留的未终态运行实例（PREPARED / RUNNING / SUSPENDED）条件更新为 INTERRUPTED。
     *
     * <p>只命中未终态行，重复调用幂等；用条件更新而不是读改写，因此不会与启动时新建立的运行相互覆盖。</p>
     *
     * @param now 收口时间（写入 end_at / update_at）
     * @return 被收口的行数
     */
    int interruptUnfinished(Instant now);
}
