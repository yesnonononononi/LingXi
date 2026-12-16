package com.summit.dp.workflow.application.agentflow;

import com.summit.dp.agentflow.application.service.WorkflowRunService;
import com.summit.dp.agentflow.application.vo.WorkflowNodeRunVO;
import com.summit.dp.agentflow.application.vo.WorkflowRunVO;
import com.summit.dp.agentflow.domain.model.WorkflowRunStatus;
import com.summit.dp.session.application.service.SessionDataPurger;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * 工作流运行删除：终态运行连它的节点轨迹一并清理。
 *
 * <p><b>先收口再删</b>：未终态（PREPARED / RUNNING / SUSPENDED）的运行还在推进，删掉运行行
 * 只会让调度线程写空行，因此直接拒绝并提示先停止。</p>
 *
 * <p><b>轨迹会话按运行标识收拢</b>：独立建模后节点子会话记在 {@code root_session_id = runId} 下；
 * 历史运行的节点子会话还挂在旧聊天会话下，其标识记在节点行的 {@code subSessionId} 上，一并纳入。</p>
 */
@Service
@RequiredArgsConstructor
public class AgentFlowRunDeletionService {

    private final WorkflowRunService runs;
    private final SessionRepository sessions;
    private final SessionDataPurger purger;

    /**
     * 删除一条终态运行及其全部节点轨迹。
     *
     * @param runId 运行实例标识
     */
    @Transactional
    public void delete(long runId) {
        WorkflowRunVO run = runs.findRun(runId);
        if (!WorkflowRunStatus.parse(run.status()).isTerminal()) {
            throw new ClientException("工作流运行尚未结束，请先停止后再删除: " + runId);
        }
        Set<Long> traceIds = traceSessionIds(runId);
        if (!traceIds.isEmpty()) {
            purger.purge(traceIds);
            sessions.deleteByIds(traceIds);
        }
        runs.deleteRun(runId);
    }

    /** 该运行名下的节点轨迹会话：新运行按运行标识查树，历史运行补上节点行记下的子会话标识。 */
    private Set<Long> traceSessionIds(long runId) {
        Set<Long> ids = new LinkedHashSet<>();
        sessions.findSessionTree(runId).forEach(session -> ids.add(session.getId()));
        runs.listNodeRuns(runId).stream()
                .map(WorkflowNodeRunVO::subSessionId)
                .filter(Objects::nonNull)
                .forEach(ids::add);
        return ids;
    }
}
