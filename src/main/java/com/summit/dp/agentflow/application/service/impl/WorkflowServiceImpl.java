package com.summit.dp.agentflow.application.service.impl;

import cn.hutool.core.util.IdUtil;
import com.summit.dp.agentflow.application.command.WorkflowCommand;
import com.summit.dp.agentflow.application.service.WorkflowAgentGate;
import com.summit.dp.agentflow.application.service.WorkflowService;
import com.summit.dp.agentflow.application.vo.WorkflowVO;
import com.summit.dp.agentflow.domain.model.Workflow;
import com.summit.dp.agentflow.domain.model.WorkflowNode;
import com.summit.dp.agentflow.domain.repository.WorkflowRepository;
import com.summit.dp.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/** 工作流模板应用服务实现：节点图规则在聚合里，这里只负责标识分配、事务与读写。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WorkflowServiceImpl implements WorkflowService {

    private final WorkflowRepository repository;
    private final WorkflowAgentGate agentGate;

    @Override
    public List<WorkflowVO> list() {
        return repository.findAll().stream().map(WorkflowVO::from).toList();
    }

    @Override
    public WorkflowVO findById(long id) {
        return WorkflowVO.from(require(id));
    }

    @Override
    @Transactional
    public WorkflowVO create(WorkflowCommand command) {
        throwIf(command == null, "工作流模板参数不能为空");
        Instant now = Instant.now();
        Workflow template = Workflow.create(IdUtil.getSnowflakeNextId(), command.toContent(),
                nodes(command, now), now);
        agentGate.requireExisting(template);
        repository.save(template);
        log.info("新建工作流模板: id={}, nodes={}", template.getId(), template.getNodes().size());
        return WorkflowVO.from(template);
    }

    @Override
    @Transactional
    public WorkflowVO update(long id, WorkflowCommand command) {
        throwIf(command == null, "工作流模板参数不能为空");
        Workflow template = require(id);
        Instant now = Instant.now();
        template.revise(command.toContent(), nodes(command, now), now);
        agentGate.requireExisting(template);
        repository.updateById(template);
        log.info("更新工作流模板: id={}, version={}, nodes={}",
                template.getId(), template.getTemplateVersion(), template.getNodes().size());
        return WorkflowVO.from(template);
    }

    @Override
    @Transactional
    public void delete(long id) {
        repository.findById(id).ifPresent(repository::delete);
    }

    /** 节点标识在这里分配：命令给了 id 就沿用（画布连线还指着它），没给就是新节点。 */
    private List<WorkflowNode> nodes(WorkflowCommand command, Instant now) {
        return command.nodesOrEmpty().stream()
                .map(node -> WorkflowNode.create(
                        node.id() == null ? IdUtil.getSnowflakeNextId() : node.id(), node.toContent(), now))
                .toList();
    }

    private Workflow require(long id) {
        return repository.findById(id)
                .orElseThrow(() -> new ClientException("工作流模板不存在: " + id));
    }

    private void throwIf(boolean condition, String error) {
        if (condition) throw new ClientException(error);
    }
}
