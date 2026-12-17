package com.summit.dp.agentflow.domain.model;

import com.summit.dp.shared.exception.ClientException;

/**
 * 工作流节点的可变内容。
 *
 * <p>模板节点与运行节点共用同一份规格：运行节点就是它在启动那一刻的冻结副本。
 * 校验放在记录自身，两条路径进来过的都是同一道口径。</p>
 *
 * @param agentId            执行该节点的 Agent
 * @param agentName          冗余的 Agent 名称，便于界面在不回查 Agent 时展示
 * @param title              节点标题
 * @param task               交给 Agent 的任务正文
 * @param acceptanceCriteria 可选的自定义验收标准：只交给只读审查裁判当判据，不进节点执行
 * @param nextIdIfSuccess    成功后的后继节点（模板节点 id）；为空表示到此结束
 * @param nextIdIfFail       失败后的后继节点（模板节点 id）；为空表示不再续跑
 * @param sortOrder          画布与列表顺序
 * @param posX               画布横坐标
 * @param posY               画布纵坐标
 */
public record WorkflowNodeContent(
        Long agentId,
        String agentName,
        String title,
        String task,
        String acceptanceCriteria,
        Long nextIdIfSuccess,
        Long nextIdIfFail,
        int sortOrder,
        int posX,
        int posY) {

    public static final int MAX_TITLE = 200;
    public static final int MAX_AGENT_NAME = 128;

    public WorkflowNodeContent {
        if (agentId == null) {
            throw new ClientException("工作流节点必须指定执行 Agent");
        }
        if (title == null || title.isBlank()) {
            throw new ClientException("工作流节点标题不能为空");
        }
        if (title.length() > MAX_TITLE) {
            throw new ClientException("工作流节点标题不能超过 " + MAX_TITLE + " 字");
        }
        if (task == null || task.isBlank()) {
            throw new ClientException("工作流节点任务不能为空");
        }
        if (agentName != null && agentName.length() > MAX_AGENT_NAME) {
            throw new ClientException("工作流节点 Agent 名称不能超过 " + MAX_AGENT_NAME + " 字");
        }
        // 验收标准是选填的裁判判据：空白归一成没填，不让它冒充「填过」
        acceptanceCriteria = acceptanceCriteria == null || acceptanceCriteria.isBlank()
                ? null : acceptanceCriteria.strip();
    }
}
