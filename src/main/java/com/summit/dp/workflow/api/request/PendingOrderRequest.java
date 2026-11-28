package com.summit.dp.workflow.api.request;

import java.util.List;

/**
 * 待发送队列重排入参：本会话队列的<b>全量 id 顺序</b>。
 *
 * <p>为什么不用「插到某条之前」：相对位置要算偏移，还要处理「目标那条刚好被派发掉」的空档，
 * 最后仍然要回落到一次全量写入。全量列表让「缺 id / 多 id / 重复 id」都能一眼判死。</p>
 */
public record PendingOrderRequest(List<String> ids) {
}
