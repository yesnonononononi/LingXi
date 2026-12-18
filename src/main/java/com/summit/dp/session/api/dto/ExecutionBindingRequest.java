package com.summit.dp.session.api.dto;

/**
 * 执行绑定整笔覆盖入参（{@code PUT /session/{id}/execution-binding}）。
 *
 * <p><b>两字段整笔覆盖</b>：{@code null} 或空串就是「清空该维」——把单 Agent 会话改回无 Agent、
 * 把团队会话解绑回非团队，都靠这一点表达。不存在「没传就不改」的隐含语义。</p>
 *
 * <p><b>id 为什么用字符串收</b>：会话/团队/Agent 主键都是雪花 id，超出 JS
 * {@code Number.MAX_SAFE_INTEGER}，前端按原始形态透传字符串才不会掉精度；
 * 服务端在入口处解析为 {@code Long}。</p>
 *
 * <p>审批档位不在本入参里：它是全局设置（{@code POST /config/current/update}），不随会话保存。</p>
 *
 * @param teamId          协作团队 id；空表示非团队会话
 * @param executorAgentId 单 Agent 执行体 id；空表示本会话不是单 Agent 会话
 */
public record ExecutionBindingRequest(String teamId, String executorAgentId) {
}
