package com.summit.dp.workflow.application.port;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 会话事件流的应用层端口：建立订阅流与收尾一次性短命流。
 *
 * <p>与 {@code AgentEventPublisher}（只推送、不含连接能力）分工：连接建立与结束后收尾是
 * SSE 特有的动作，应用层通过本端口提问，具体由基础设施的 SSE 通道实现提供。
 * 应用层因此不再直接依赖具体的推送实现。</p>
 */
public interface SessionEventStream {

    /**
     * 建立订阅指定根会话的事件流。
     *
     * @param rootSessionId 根会话 ID；根会话自身的订阅与子会话事件都路由到该键
     * @return 可写入的事件流
     */
    SseEmitter connect(long rootSessionId);

    /**
     * 收尾一条一次性短命流（命令审批、审批后恢复等）。
     *
     * @param emitter 待收尾的流
     */
    void finish(SseEmitter emitter);
}
