package com.summit.dp.agentflow.application.service.impl;

import cn.hutool.core.util.IdUtil;
import com.summit.dp.agentflow.application.command.WorkflowNodeRunCommand;
import com.summit.dp.agentflow.application.command.WorkflowRunCreateCommand;
import com.summit.dp.agentflow.application.command.WorkflowRunProgressCommand;
import com.summit.dp.agentflow.application.service.WorkflowAgentGate;
import com.summit.dp.agentflow.application.service.WorkflowRunService;
import com.summit.dp.agentflow.application.vo.WorkflowNodeRunVO;
import com.summit.dp.agentflow.application.vo.WorkflowRunVO;
import com.summit.dp.agentflow.domain.model.Workflow;
import com.summit.dp.agentflow.domain.model.WorkflowNode;
import com.summit.dp.agentflow.domain.model.WorkflowNodeRun;
import com.summit.dp.agentflow.domain.model.WorkflowNodeRunOrigin;
import com.summit.dp.agentflow.domain.model.WorkflowRun;
import com.summit.dp.agentflow.domain.model.WorkflowRunOrigin;
import com.summit.dp.agentflow.domain.model.WorkflowRunStatus;
import com.summit.dp.agentflow.domain.repository.WorkflowNodeRunRepository;
import com.summit.dp.agentflow.domain.repository.WorkflowRepository;
import com.summit.dp.agentflow.domain.repository.WorkflowRunRepository;
import com.summit.dp.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** 工作流运行实例应用服务实现：启动时冻结模板节点，之后只读写副本。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WorkflowRunServiceImpl implements WorkflowRunService {

    /** 运行列表一次最多返回的条数：工作台只看最近一百条。 */
    private static final int RECENT_RUN_LIMIT = 100;

    private final WorkflowRepository workflowRepository;
    private final WorkflowRunRepository runRepository;
    private final WorkflowNodeRunRepository nodeRunRepository;
    private final WorkflowAgentGate agentGate;

    @Override
    @Transactional
    public WorkflowRunVO create(WorkflowRunCreateCommand command) {
        throwIf(command == null, "工作流运行参数不能为空");
        throwIf(command.workflowId() == null, "工作流运行必须指定模板");
        long workflowId = command.workflowId();
        Workflow template = workflowRepository.findById(workflowId)
                .orElseThrow(() -> new ClientException("工作流模板不存在: " + workflowId));
        // 存盘后 Agent 可能已被删：启动前再查一次，不把一条注定跑不起来的运行冻结下去。
        agentGate.requireExisting(template);
        throwIf(template.getNodes().isEmpty(), "工作流模板没有节点，不能启动运行");
        throwIf(template.getContent().entryNodeId() == null, "工作流模板尚未指定入口节点，不能启动运行");

        Instant now = Instant.now();
        long runId = IdUtil.getSnowflakeNextId();
        WorkflowNodeRunOrigin nodeOrigin = new WorkflowNodeRunOrigin(runId);
        List<WorkflowNodeRun> nodeRuns = new ArrayList<>();
        Long entryNodeRunId = null;
        for (WorkflowNode node : template.getNodes()) {
            long nodeRunId = IdUtil.getSnowflakeNextId();
            nodeRuns.add(WorkflowNodeRun.freeze(nodeRunId, nodeOrigin, node, now));
            if (node.getId().equals(template.getContent().entryNodeId())) {
                entryNodeRunId = nodeRunId;
            }
        }
        throwIf(entryNodeRunId == null, "工作流模板入口节点不在节点集合里，不能启动运行");
        nodeRuns.forEach(nodeRunRepository::save);
        WorkflowRun run = WorkflowRun.prepare(runId,
                new WorkflowRunOrigin(template, command.workspaceId(), entryNodeRunId, command.requirement()), now);
        runRepository.save(run);
        template.countRun(now);
        workflowRepository.updateById(template);
        log.info("启动工作流运行: runId={}, workflowId={}, version={}, nodes={}, workspaceId={}",
                runId, workflowId, run.getWorkflowVersion(), nodeRuns.size(), command.workspaceId());
        return WorkflowRunVO.from(run);
    }

    @Override
    public WorkflowRunVO findRun(long runId) {
        return WorkflowRunVO.from(requireRun(runId));
    }

    @Override
    public List<WorkflowRunVO> listRuns(Long workspaceId, Long workflowId, String status) {
        String normalizedStatus = status == null || status.isBlank() ? null : WorkflowRunStatus.parse(status).name();
        return runRepository.search(workspaceId, workflowId, normalizedStatus, RECENT_RUN_LIMIT)
                .stream().map(WorkflowRunVO::from).toList();
    }

    @Override
    public List<WorkflowNodeRunVO> listNodeRuns(long runId) {
        requireRun(runId);
        return nodeRunRepository.findByRunId(runId).stream().map(WorkflowNodeRunVO::from).toList();
    }

    @Override
    @Transactional
    public WorkflowNodeRunVO updateNodeRun(long nodeRunId, WorkflowNodeRunCommand command) {
        throwIf(command == null, "节点执行结论不能为空");
        WorkflowNodeRun nodeRun = nodeRunRepository.findById(nodeRunId)
                .orElseThrow(() -> new ClientException("节点运行实例不存在: " + nodeRunId));
        nodeRun.applyOutcome(command.toOutcome(), Instant.now());
        nodeRunRepository.updateById(nodeRun);
        return WorkflowNodeRunVO.from(nodeRun);
    }

    @Override
    @Transactional
    public WorkflowNodeRunVO bindNodeSubSession(long nodeRunId, long subSessionId) {
        WorkflowNodeRun nodeRun = nodeRunRepository.findById(nodeRunId)
                .orElseThrow(() -> new ClientException("节点运行实例不存在: " + nodeRunId));
        nodeRun.bindSubSession(subSessionId, Instant.now());
        nodeRunRepository.updateById(nodeRun);
        return WorkflowNodeRunVO.from(nodeRun);
    }

    @Override
    @Transactional
    public WorkflowRunVO progress(long runId, WorkflowRunProgressCommand command) {
        throwIf(command == null, "工作流运行推进参数不能为空");
        WorkflowRun run = requireRun(runId);
        run.applyProgress(command.toProgress(run.getInputTokens(), run.getOutputTokens()), Instant.now());
        runRepository.updateById(run);
        return WorkflowRunVO.from(run);
    }

    @Override
    @Transactional
    public void deleteRun(long runId) {
        nodeRunRepository.deleteByRunId(runId);
        runRepository.deleteById(runId);
    }

    @Override
    public boolean hasUnfinishedByWorkspace(long workspaceId) {
        return runRepository.hasUnfinishedByWorkspace(workspaceId);
    }

    @Override
    @Transactional
    public void detachWorkspace(long workspaceId) {
        runRepository.detachWorkspace(workspaceId);
    }

    @Override
    @Transactional
    public void cancelUnfinishedNodes(long runId) {
        nodeRunRepository.cancelUnfinishedByRunId(runId, Instant.now());
    }

    @Override
    @Transactional
    public int interruptUnfinished() {
        List<Long> unfinishedRunIds = runRepository.findUnfinishedIds();
        if (unfinishedRunIds.isEmpty()) {
            return 0;
        }
        Instant now = Instant.now();
        nodeRunRepository.interruptUnfinishedByRunIds(unfinishedRunIds, now);
        return runRepository.interruptUnfinished(now);
    }

    private WorkflowRun requireRun(long runId) {
        return runRepository.findById(runId)
                .orElseThrow(() -> new ClientException("工作流运行实例不存在: " + runId));
    }

    private void throwIf(boolean condition, String error) {
        if (condition) throw new ClientException(error);
    }
}
