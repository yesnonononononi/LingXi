package com.summit.dp.workflow.infrastructure.stream;

import com.summit.core.conversation.event.Event;

/**
 * 事件传输：把**已经组装好的**载荷投给某个根会话的全部活跃连接。
 *
 * <p><b>职责边界</b>：本接口只负责「投给谁、投不出去怎么办」，不含任何业务语义。
 * 归属解析、展示顺序（{@code order}）、错误文案（{@code errMsg}）等增强逻辑全部在
 * {@code AgentEventListener} 完成后再调用本接口，因此新增传输通道<b>不需要也不允许</b>
 * 重新实现一遍增强逻辑。</p>
 *
 * <p><b>为什么是根会话</b>：子执行的事件归入父任务，必须用 rootSessionId 路由，
 * 否则会投错桶。入参为 primitive {@code long}，身份缺失在编译期就不可能通过。</p>
 */
public interface AgentEventTransport extends AgentEventPublisher {

    /**
     * 推送一条框架事件。
     *
     * <p>事件名取自 {@link Event#type()}，与业务事件的差别仅在于事件名来源。</p>
     *
     * @param rootSessionId 路由用根会话
     * @param event         框架事件；载荷由实现负责序列化
     */
    void publish(long rootSessionId, Event event);

    /**
     * 推送一条业务事件（块快照 / 块增量等）。
     *
     * <p>与 {@link #publish(long, Event)} 共用同一套分桶与摘流语义，
     * 传输层不为业务多开一条路。</p>
     *
     * @param rootSessionId 路由用根会话（子会话的事件也必须用根，否则投错桶）
     * @param eventName     业务事件名
     * @param payload       业务载荷；已由调用方组装完成
     */
    void publishBusiness(long rootSessionId, String eventName, Object payload);

    /**
     * 当前活跃连接总数，用于可观测性。
     *
     * @return 全部根会话下的连接数之和
     */
    int connectedCount();
}
