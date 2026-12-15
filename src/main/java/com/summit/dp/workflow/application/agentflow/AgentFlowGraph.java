package com.summit.dp.workflow.application.agentflow;

import com.summit.dp.agentflow.application.vo.WorkflowNodeRunVO;
import com.summit.dp.shared.exception.ClientException;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一次运行里冻结下来的节点图：跳转指针只在这次运行自己的节点集合里解析。
 *
 * <p>指针有两套标识：入口与 {@code workflow_runtime.current_node_id} 指的是一行
 * {@code workflow_node_runtime} 的标识，而节点上的 {@code nextIdIf*} 保留的是模板节点标识。
 * 混用这两套 id 会跳到别的节点上去，所以入口按运行行 id 找、后继按模板节点 id 找，两个入口分开。</p>
 *
 * <p>图的合法性（标识唯一、指针不悬空、不自指）在建图时校验一次：这是运行启动前的第二道门禁。
 * 成功链路不成环由模板聚合根在写入时保证，运行期不再重复一份同样的判环实现。</p>
 */
public final class AgentFlowGraph {

    private final Map<Long, WorkflowNodeRunVO> byTemplateId;
    private final Map<Long, WorkflowNodeRunVO> byNodeRunId;

    private AgentFlowGraph(Map<Long, WorkflowNodeRunVO> byTemplateId, Map<Long, WorkflowNodeRunVO> byNodeRunId) {
        this.byTemplateId = byTemplateId;
        this.byNodeRunId = byNodeRunId;
    }

    public static AgentFlowGraph of(List<WorkflowNodeRunVO> nodes) {
        if (nodes == null || nodes.isEmpty()) {
            throw new ClientException("工作流运行没有冻结出任何节点");
        }
        Map<Long, WorkflowNodeRunVO> byTemplateId = new LinkedHashMap<>();
        Map<Long, WorkflowNodeRunVO> byNodeRunId = new HashMap<>();
        for (WorkflowNodeRunVO node : nodes) {
            if (byTemplateId.put(node.templateNodeId(), node) != null) {
                throw new ClientException("冻结节点里模板节点标识重复: " + node.templateNodeId());
            }
            byNodeRunId.put(node.id(), node);
        }
        AgentFlowGraph graph = new AgentFlowGraph(byTemplateId, byNodeRunId);
        graph.nodes().forEach(graph::requireEdgesResolvable);
        return graph;
    }

    /** 入口节点：按运行行标识定位，指针为空说明这份实例根本没定入口。 */
    public WorkflowNodeRunVO requireEntry(Long entryNodeRunId) {
        WorkflowNodeRunVO entry = entryNodeRunId == null ? null : byNodeRunId.get(entryNodeRunId);
        if (entry == null) {
            throw new ClientException("工作流运行缺少入口节点: " + entryNodeRunId);
        }
        return entry;
    }

    /** 后继节点：按模板节点标识定位。 */
    public WorkflowNodeRunVO requireByTemplateId(Long templateNodeId) {
        WorkflowNodeRunVO node = byTemplateId.get(templateNodeId);
        if (node == null) {
            throw new ClientException("跳转目标不在本次运行的节点集合里: " + templateNodeId);
        }
        return node;
    }

    /** 后继节点；没配这条分支时返回 {@code null}，供裁判的路由参照使用。 */
    public WorkflowNodeRunVO findByTemplateId(Long templateNodeId) {
        return templateNodeId == null ? null : byTemplateId.get(templateNodeId);
    }

    public List<WorkflowNodeRunVO> nodes() {
        return List.copyOf(byTemplateId.values());
    }

    /**
     * 用最新结论刷新图里那个节点。
     *
     * <p>图的快照是启动那一刻的，而回环预算要看的是「这个节点已经跑过几次」——
     * 不刷新就会永远拿 0 去比上限，回环永远拦不住。</p>
     */
    public AgentFlowGraph refresh(WorkflowNodeRunVO node) {
        Map<Long, WorkflowNodeRunVO> refreshedByTemplateId = new LinkedHashMap<>(byTemplateId);
        refreshedByTemplateId.put(node.templateNodeId(), node);
        Map<Long, WorkflowNodeRunVO> refreshedByNodeRunId = new HashMap<>(byNodeRunId);
        refreshedByNodeRunId.put(node.id(), node);
        return new AgentFlowGraph(refreshedByTemplateId, refreshedByNodeRunId);
    }

    private void requireEdgesResolvable(WorkflowNodeRunVO node) {
        requireEdge(node, node.nextIdIfSuccess(), "成功");
        requireEdge(node, node.nextIdIfFail(), "失败");
    }

    private void requireEdge(WorkflowNodeRunVO node, Long target, String branch) {
        if (target == null) {
            return;
        }
        if (!byTemplateId.containsKey(target)) {
            throw new ClientException("冻结节点「" + node.title() + "」的" + branch
                    + "后继不在本次运行的节点集合里: " + target);
        }
        if (target.equals(node.templateNodeId())) {
            throw new ClientException("冻结节点「" + node.title() + "」的" + branch + "后继不能指向自己");
        }
    }
}
