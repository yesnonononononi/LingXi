package com.summit.dp.agentflow.infrastructure.repository;

import com.summit.ddd.infrastructure.repository.json.AbstractJsonRepository;
import com.summit.dp.agentflow.domain.model.Workflow;
import com.summit.dp.agentflow.domain.model.WorkflowContent;
import com.summit.dp.agentflow.domain.model.WorkflowNode;
import com.summit.dp.agentflow.domain.model.WorkflowNodeContent;
import com.summit.dp.agentflow.domain.repository.WorkflowRepository;
import com.summit.dp.agentflow.infrastructure.persistence.po.WorkflowNodePO;
import com.summit.dp.agentflow.infrastructure.persistence.po.WorkflowPO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * 工作流模板仓储：JSON 文件存储（{@code config/workflows.json}），模板与节点整份读写。
 */
@Repository
public class WorkflowRepositoryImpl extends AbstractJsonRepository<Workflow, WorkflowPO>
        implements WorkflowRepository {

    public WorkflowRepositoryImpl(
            @Value("${lingxi.config.workflow.path:${user.home}/.lingxi/config/workflows.json}") String path) {
        super(Path.of(path), WorkflowPO.class);
    }

    @Override
    protected Long resolveId(WorkflowPO po) {
        return po.getId();
    }

    @Override
    protected WorkflowPO prepareInsert(WorkflowPO po, long id) {
        Instant now = Instant.now();
        return po.toBuilder()
                .id(id)
                .createAt(po.getCreateAt() == null ? now : po.getCreateAt())
                .updateAt(now)
                .build();
    }

    @Override
    protected WorkflowPO prepareUpdate(WorkflowPO previous, WorkflowPO replacement) {
        return replacement.toBuilder()
                .createAt(previous.getCreateAt())
                .updateAt(Instant.now())
                .build();
    }

    @Override
    public List<Workflow> findAll() {
        return store.access(false, records -> records.stream()
                .sorted(Comparator.comparing(WorkflowPO::getUpdateAt,
                                Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(WorkflowPO::getId, Comparator.reverseOrder()))
                .map(this::toModel)
                .toList());
    }

    @Override
    public void deleteById(long id) {
        store.access(true, records -> records.removeIf(po -> po.getId() != null && po.getId() == id));
    }

    @Override
    protected Workflow toModel(WorkflowPO po) {
        return Workflow.builder()
                .id(po.getId())
                .content(new WorkflowContent(po.getTitle(), po.getDescription(), po.getEntryNodeId()))
                .nodes(po.getNodes() == null ? List.of()
                        : po.getNodes().stream().map(this::toNodeModel).toList())
                .runCount(po.getRunCount() == null ? 0 : po.getRunCount())
                .templateVersion(po.getTemplateVersion() == null ? 1 : po.getTemplateVersion())
                .createAt(po.getCreateAt())
                .updateAt(po.getUpdateAt())
                .build();
    }

    @Override
    protected WorkflowPO toPO(Workflow model) {
        WorkflowContent content = model.getContent();
        return WorkflowPO.builder()
                .id(model.getId())
                .title(content.title())
                .description(content.description())
                .entryNodeId(content.entryNodeId())
                .runCount(model.getRunCount())
                .templateVersion(model.getTemplateVersion())
                .nodes(model.getNodes().stream().map(this::toNodePO).toList())
                .createAt(model.getCreateAt())
                .updateAt(model.getUpdateAt())
                .build();
    }

    private WorkflowNode toNodeModel(WorkflowNodePO po) {
        return WorkflowNode.builder()
                .id(po.getId())
                .content(new WorkflowNodeContent(po.getAgentId(), po.getAgentName(), po.getTitle(), po.getTask(),
                        po.getAcceptanceCriteria(), po.getNextIdIfSuccess(), po.getNextIdIfFail(),
                        valueOf(po.getSortOrder()), valueOf(po.getPosX()), valueOf(po.getPosY())))
                .version(po.getVersion() == null ? 1 : po.getVersion())
                .createAt(po.getCreateAt())
                .updateAt(po.getUpdateAt())
                .build();
    }

    private WorkflowNodePO toNodePO(WorkflowNode node) {
        WorkflowNodeContent content = node.getContent();
        return WorkflowNodePO.builder()
                .id(node.getId())
                .agentId(content.agentId())
                .agentName(content.agentName())
                .title(content.title())
                .task(content.task())
                .acceptanceCriteria(content.acceptanceCriteria())
                .nextIdIfSuccess(content.nextIdIfSuccess())
                .nextIdIfFail(content.nextIdIfFail())
                .sortOrder(content.sortOrder())
                .posX(content.posX())
                .posY(content.posY())
                .version(node.getVersion())
                .createAt(node.getCreateAt())
                .updateAt(node.getUpdateAt())
                .build();
    }

    private int valueOf(Integer value) {
        return value == null ? 0 : value;
    }
}
