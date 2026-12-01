package com.summit.dp.session.api.dto;

import java.util.List;

/**
 * 批量删除会话入参。
 *
 * <p><b>id 为什么用字符串收</b>：会话主键是雪花 id，超出 JS {@code Number.MAX_SAFE_INTEGER}，
 * 前端按原始形态透传字符串才不会掉精度。服务端在入口处统一解析为 {@code Long}。</p>
 *
 * <p>空入参是明确的参数错误（前端不该发出这种请求），由服务层抛 {@code ClientException}，
 * 不静默返回「删了 0 条」——那会让一个前端 bug 表现为「删除成功但没反应」。</p>
 */
public record SessionBatchDeleteRequest(List<String> ids) {
}
