package com.summit.dp.agentflow.application.service;

import com.summit.dp.agentflow.application.command.WorkflowNodeRunCommand;
import com.summit.dp.agentflow.application.command.WorkflowRunCreateCommand;
import com.summit.dp.agentflow.application.command.WorkflowRunProgressCommand;
import com.summit.dp.agentflow.application.vo.WorkflowNodeRunVO;
import com.summit.dp.agentflow.application.vo.WorkflowRunVO;

import java.util.List;

/**
 * 工作流运行实例应用服务：启动快照、读取、推进与删除。
 *
 * <p>启动时把模板节点整批拷成冻结副本，之后运行期只认副本，不再回读模板。</p>
 */
public interface WorkflowRunService {

    /** 按模板当前版本启动一份运行实例，同时冻结全部节点并累加模板运行次数。 */
    WorkflowRunVO create(WorkflowRunCreateCommand command);

    /** 读一次运行实例。 */
    WorkflowRunVO findRun(long runId);

    /**
     * 列运行实例，最近的在前；参数全部可缺省（缺省即不按该条件过滤）。
     *
     * @param workspaceId 目标工作区，可为空
     * @param workflowId  模板标识，可为空
     * @param status      运行状态名称，可为空
     */
    List<WorkflowRunVO> listRuns(Long workspaceId, Long workflowId, String status);

    /** 列出一次运行的全部节点实例。 */
    List<WorkflowNodeRunVO> listNodeRuns(long runId);

    /** 记录一次执行结论。 */
    WorkflowNodeRunVO updateNodeRun(long nodeRunId, WorkflowNodeRunCommand command);

    /** 为节点运行实例绑定本轮执行所属的子会话标识，不改动状态与执行次数。 */
    WorkflowNodeRunVO bindNodeSubSession(long nodeRunId, long subSessionId);

    /** 推进运行态：状态、当前节点指针与累计用量。 */
    WorkflowRunVO progress(long runId, WorkflowRunProgressCommand command);

    /** 删除运行实例并连坐清掉它的节点实例。 */
    void deleteRun(long runId);

    /** 该工作区下是否还有未终态（PREPARED / RUNNING / SUSPENDED）的运行。 */
    boolean hasUnfinishedByWorkspace(long workspaceId);

    /** 工作区被删后的历史保留：把该工作区下的运行改挂到「无工作区」。 */
    void detachWorkspace(long workspaceId);

    /** 无驱动线程直接停止运行时，把该运行下仍未终态的节点一并收口为 CANCELLED。 */
    void cancelUnfinishedNodes(long runId);

    /**
     * 启动清扫：把进程崩溃时遗留的未终态运行与节点实例统一收口为 INTERRUPTED。
     *
     * <p>没人推进的运行实例会永远停在页面上转圈；进程重启后驱动线程已不存在，只能靠启动这一下条件更新收口。</p>
     *
     * @return 被收口的运行实例数
     */
    int interruptUnfinished();
}
