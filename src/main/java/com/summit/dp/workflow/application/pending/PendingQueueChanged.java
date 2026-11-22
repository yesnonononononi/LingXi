package com.summit.dp.workflow.application.pending;

/**
 * 待发送队列发生变化：入队、原地修改、撤销、继续、暂停（停止 / 上一轮失败）、派发失败、整队清空。
 *
 * <p><b>为什么只带会话 id、不带快照</b>：快照的权威在数据库。事件里再塞一份，就多出第二份
 * 可能过期的真相 —— 派发过程中「正在发送」这类标记还只活在进程内存里，一旦被当成事实下发，
 * 界面就会显示一个库里并不存在的状态。事件只负责说「该回查了」，回查拿到什么由 DB 决定。</p>
 *
 * <p>待发送队列只存在于根会话（子会话禁止入队），因此 {@code sessionId} 同时就是 SSE 的
 * 路由键（rootSessionId）。</p>
 *
 * @param sessionId 队列所属会话
 */
public record PendingQueueChanged(long sessionId) {
}
