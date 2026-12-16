package com.summit.dp.agentflow.domain.repository;

import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.dp.agentflow.domain.model.WorkflowRun;

import java.time.Instant;
import java.util.List;

/** 工作流运行实例仓储：按条件查最近运行、按标识删与启动清扫。 */
public interface WorkflowRunRepository extends RepositoryTemplate<WorkflowRun, Long> {

    /**
     * 按条件列运行实例，最近的在前。
     *
     * @param workspaceId 目标工作区，可为空
     * @param workflowId  模板标识，可为空
     * @param status      运行状态名称，可为空
     * @param limit       最多返回条数
     */
    List<WorkflowRun> search(Long workspaceId, Long workflowId, String status, int limit);

    /** 按标识删除；不存在时什么也不做。 */
    void deleteById(long id);

    /** 该工作区下是否还留有未终态（PREPARED / RUNNING / SUSPENDED）的运行。 */
    boolean hasUnfinishedByWorkspace(long workspaceId);

    /**
     * 工作区删除后的历史保留：把挂在被删工作区下的运行改挂到无工作区。
     *
     * @param workspaceId 被删除的工作区标识
     * @return 受影响行数
     */
    int detachWorkspace(long workspaceId);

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
