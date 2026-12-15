package com.summit.dp.agentflow.domain.repository;

import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.dp.agentflow.domain.model.WorkflowRun;

import java.util.List;

/** 工作流运行实例仓储：按会话与按模板两条查询入口，其余走通用 CRUD。 */
public interface WorkflowRunRepository extends RepositoryTemplate<WorkflowRun, Long> {

    /** 某个会话的全部运行实例，最近的在前。 */
    List<WorkflowRun> findBySessionId(long sessionId);

    /** 某个模板的全部运行实例，最近的在前。 */
    List<WorkflowRun> findByWorkflowId(long workflowId);

    /** 按标识删除；不存在时什么也不做。 */
    void deleteById(long id);
}
