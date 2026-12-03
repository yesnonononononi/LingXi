package com.summit.dp.workflow.infrastructure.stream;

import com.summit.core.conversation.event.Event;

/**
 * 只负责推送的事件出口，不含连接建立能力。
 *
 * <p><b>为什么要与 {@link AgentEventTransport} 分开</b>：建立连接（{@code connect}）
 * 与结束连接（{@code finish}）是 SSE 特有的动作 —— WebSocket 的连接由握手建、
 * 由容器关，没有对应概念。若把这两个方法塞进推送接口，WS 实现只能留空方法，
 * 调用方也会误以为「任何通道都能建流」。</p>
 *
 * <p>因此推送点依赖本类型：拿不到建流能力，就不可能写出只在 SSE 下成立的代码；
 * 扇出由 {@code EventTransportHub}（实现本接口）统一完成。</p>
 */
public interface AgentEventPublisher {

    /**
     * 推送一条框架事件。
     *
     * @param rootSessionId 路由用根会话
     * @param event         框架事件
     */
    void publish(long rootSessionId, Event event);

    /**
     * 推送一条业务事件。
     *
     * @param rootSessionId 路由用根会话
     * @param eventName     业务事件名
     * @param payload       已组装完成的载荷
     */
    void publishBusiness(long rootSessionId, String eventName, Object payload);
}
