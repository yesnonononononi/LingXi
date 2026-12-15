package com.summit.dp.agentflow.domain.model;

import com.summit.dp.shared.exception.ClientException;
import lombok.Builder;
import lombok.Getter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 工作流模板（聚合根）：标题、说明与整张节点图一起读写。
 *
 * <p>节点不单独成聚合：跳转指针指向同一模板内的节点 id，节点集合与入口指针必须整体提交，
 * 拆开就会出现「入口指着已删节点」的半份模板。</p>
 */
@Getter
public class Workflow {

    private final Long id;
    private WorkflowContent content;
    private List<WorkflowNode> nodes;
    private int runCount;
    private int templateVersion;
    private final Instant createAt;
    private Instant updateAt;

    @Builder
    private Workflow(Long id, WorkflowContent content, List<WorkflowNode> nodes, int runCount,
                     int templateVersion, Instant createAt, Instant updateAt) {
        this.id = Objects.requireNonNull(id, "工作流标识不能为空");
        this.content = Objects.requireNonNull(content, "工作流模板内容不能为空");
        this.nodes = List.copyOf(Objects.requireNonNullElse(nodes, List.of()));
        this.runCount = runCount;
        this.templateVersion = Math.max(templateVersion, 1);
        this.createAt = Objects.requireNonNullElseGet(createAt, Instant::now);
        this.updateAt = Objects.requireNonNullElseGet(updateAt, () -> this.createAt);
        requireValidGraph();
    }

    /** 新建模板：第一版、零次运行。 */
    public static Workflow create(long id, WorkflowContent content, List<WorkflowNode> nodes, Instant now) {
        return new Workflow(id, content, nodes, 0, 1, now, now);
    }

    /**
     * 用新一版内容整份替换模板。
     *
     * <p>模板版本递增，运行实例据此区分自己冻结的是哪一版；同 id 且内容未变的节点
     * 沿用原记录，不刷版本也不刷时间。</p>
     */
    public void revise(WorkflowContent replacement, List<WorkflowNode> incoming, Instant now) {
        this.content = Objects.requireNonNull(replacement, "工作流模板内容不能为空");
        this.nodes = mergeNodes(incoming, now);
        this.templateVersion++;
        this.updateAt = now;
        requireValidGraph();
    }

    /** 启动一次运行：模板侧只记运行次数，节点内容与版本不受影响。 */
    public void countRun(Instant now) {
        this.runCount++;
        this.updateAt = now;
    }

    private List<WorkflowNode> mergeNodes(List<WorkflowNode> incoming, Instant now) {
        Map<Long, WorkflowNode> existing = new HashMap<>();
        for (WorkflowNode node : nodes) {
            existing.put(node.getId(), node);
        }
        List<WorkflowNode> merged = new ArrayList<>();
        for (WorkflowNode node : incoming) {
            WorkflowNode previous = existing.get(node.getId());
            if (previous == null) {
                merged.add(node);
            } else if (previous.hasContent(node.getContent())) {
                merged.add(previous);
            } else {
                merged.add(previous.revised(node.getContent(), now));
            }
        }
        return List.copyOf(merged);
    }

    /** 节点图不变量：标识唯一、入口与后继都指向集合内的节点、跳转不成环。 */
    private void requireValidGraph() {
        Set<Long> ids = new HashSet<>();
        for (WorkflowNode node : nodes) {
            if (!ids.add(node.getId())) {
                throw new ClientException("工作流节点标识重复: " + node.getId());
            }
        }
        Long entry = content.entryNodeId();
        if (entry != null && !ids.contains(entry)) {
            throw new ClientException("工作流入口节点不在节点集合里: " + entry);
        }
        for (WorkflowNode node : nodes) {
            requireEdge(node, node.getContent().nextIdIfSuccess(), ids, "成功");
            requireEdge(node, node.getContent().nextIdIfFail(), ids, "失败");
        }
        requireAcyclic();
    }

    private void requireEdge(WorkflowNode node, Long target, Set<Long> ids, String branch) {
        if (target == null) {
            return;
        }
        if (!ids.contains(target)) {
            throw new ClientException("节点「" + node.getContent().title() + "」的" + branch
                    + "后继不在节点集合里: " + target);
        }
        if (target.equals(node.getId())) {
            throw new ClientException("节点「" + node.getContent().title() + "」的" + branch + "后继不能指向自己");
        }
    }

    /** 成环的模板一启动就是死循环，在写入侧拦住，不留到运行期。 */
    private void requireAcyclic() {
        Map<Long, List<Long>> successors = new HashMap<>();
        for (WorkflowNode node : nodes) {
            WorkflowNodeContent current = node.getContent();
            List<Long> targets = new ArrayList<>(2);
            if (current.nextIdIfSuccess() != null) {
                targets.add(current.nextIdIfSuccess());
            }
            if (current.nextIdIfFail() != null) {
                targets.add(current.nextIdIfFail());
            }
            successors.put(node.getId(), targets);
        }
        Set<Long> visiting = new LinkedHashSet<>();
        Set<Long> settled = new HashSet<>();
        for (Long id : successors.keySet()) {
            walk(id, successors, visiting, settled);
        }
    }

    private void walk(Long id, Map<Long, List<Long>> successors, Set<Long> visiting, Set<Long> settled) {
        if (settled.contains(id)) {
            return;
        }
        if (!visiting.add(id)) {
            throw new ClientException("工作流节点跳转成环: " + id);
        }
        for (Long target : successors.getOrDefault(id, List.of())) {
            walk(target, successors, visiting, settled);
        }
        visiting.remove(id);
        settled.add(id);
    }
}
