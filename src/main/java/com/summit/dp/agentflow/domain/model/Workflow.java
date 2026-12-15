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

    /** 节点绑定的 Agent 必须仍然存在：模板存盘与运行启动共用这一道口径。 */
    public void requireAgents(Set<Long> existingAgentIds) {
        for (WorkflowNode node : nodes) {
            Long agentId = node.getContent().agentId();
            if (!existingAgentIds.contains(agentId)) {
                throw new ClientException("节点「" + node.getContent().title() + "」绑定的 Agent 不存在: " + agentId);
            }
        }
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

    /** 节点图不变量：标识唯一、入口与后继都指向集合内的节点、跳转不成无条件死循环。 */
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
        requireSuccessChainAcyclic();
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

    /**
     * 只对成功链路判环：成功分支是无条件跳转，成环就是一条永远走不到尽头的路，运行期没有
     * 「失败」可以打断它，只能在写入侧拦住。
     *
     * <p>失败分支允许跨节点回环（修复回跳的常见形态），它每次经过都带着一个失败事实，
     * 由运行期的单节点执行次数与总步数预算收住。</p>
     */
    private void requireSuccessChainAcyclic() {
        Map<Long, Long> successEdges = new HashMap<>();
        for (WorkflowNode node : nodes) {
            Long target = node.getContent().nextIdIfSuccess();
            if (target != null) {
                successEdges.put(node.getId(), target);
            }
        }
        Set<Long> visiting = new LinkedHashSet<>();
        Set<Long> settled = new HashSet<>();
        for (Long id : successEdges.keySet()) {
            walkSuccess(id, successEdges, visiting, settled);
        }
    }

    private void walkSuccess(Long id, Map<Long, Long> successEdges, Set<Long> visiting, Set<Long> settled) {
        if (settled.contains(id)) {
            return;
        }
        if (!visiting.add(id)) {
            throw new ClientException("工作流成功链路成环: " + id);
        }
        Long target = successEdges.get(id);
        if (target != null) {
            walkSuccess(target, successEdges, visiting, settled);
        }
        visiting.remove(id);
        settled.add(id);
    }
}
