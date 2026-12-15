package com.summit.dp.agentflow.domain.model;

import com.summit.dp.shared.exception.ClientException;

/**
 * 工作流模板的可变内容：标题、说明与入口节点。
 *
 * @param title       模板标题
 * @param description 模板说明，可为空
 * @param entryNodeId 入口节点（模板节点 id）；为空表示草稿态，尚未指定起点
 */
public record WorkflowContent(String title, String description, Long entryNodeId) {

    public static final int MAX_TITLE = 200;

    public WorkflowContent {
        if (title == null || title.isBlank()) {
            throw new ClientException("工作流标题不能为空");
        }
        if (title.length() > MAX_TITLE) {
            throw new ClientException("工作流标题不能超过 " + MAX_TITLE + " 字");
        }
    }
}
