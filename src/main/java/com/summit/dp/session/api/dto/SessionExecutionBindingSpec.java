package com.summit.dp.session.api.dto;

/**
 * 创建会话时可一并指定的执行绑定（{@code POST /session/create} 的嵌套分量）。
 *
 * <p>比 {@link ExecutionBindingRequest} 少一个 {@code teamId} 分量：新建会话不携带团队
 * （没有全局团队，残留团队曾是跨会话污染的主路径）。</p>
 *
 * <p>id 一律以字符串收（雪花 id 超 JS 安全整数），服务端解析为 {@code Long}。</p>
 *
 * @param executorAgentId 单 Agent 执行体 id；空表示无 Agent
 * @param permissionMode  权限档位名（只能取会话菜单可选档位）；空按默认档
 */
public record SessionExecutionBindingSpec(String executorAgentId, String permissionMode) {
}
