package com.summit.dp.workflow.infrastructure.listener.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.api.ResponseMetrics;
import com.summit.core.conversation.event.*;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.TokenUsageEntity;
import com.summit.core.runtime.AgentStreamListener;
import com.summit.core.runtime.RuntimeListener;
import com.summit.dp.execution.ExecutionEventMetadata;
import com.summit.dp.execution.application.service.ExecutionLocator;
import com.summit.dp.session.application.service.SessionTokenAuditCollector;
import com.summit.dp.shared.audit.LatencyAudit;
import com.summit.dp.shared.vo.block.BlockOrder;
import com.summit.dp.workflow.application.chat.ExecutionErrorText;
import com.summit.dp.workflow.infrastructure.stream.SseEventPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 实时事件保留框架偏移，补齐展示位置后按根会话推送，执行终结不关闭会话流。
 *
 * <p><b>迁移标注（过渡接线）</b>：本类对 {@code onAuditRecorded} / {@code onAuditFailed} 的两个覆写
 * 是<b>过渡接线</b>，待 workflow 统一 {@code ExecutionLifecycleProjectionListener} 落地后迁移到该统一投影，
 * 届时本类的这两个方法应删除，只保留渲染事件与终态的转发职责。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentEventListener implements RuntimeListener, AgentStreamListener, ContextListener {
    private final ObjectMapper objectMapper;
    private final SseEventPublisher sseEventPublisher;
    private final ExecutionLocator executionLocator;
    /**
     * token 审计采集器（{@code session} 模块的纯服务）。
     *
     * <p><b>为什么工作流可以直接持有它</b>：{@code WorkflowDependencyTest} 只禁止业务模块
     * 反向依赖工作流，以及工作流直接访问业务的<b>持久化实现</b>；{@code session.application.service}
     * 属于应用层，与 {@code TurnViewBroadcaster} 直接调用 {@code session.application.*} 同一先例。</p>
     */
    private final SessionTokenAuditCollector sessionTokenAuditCollector;

    /**
     * 已记过首个增量帧的执行：增量帧极密（一个 token 一帧），逐帧打审计点等于淹没数据。
     *
     * <p>终态事件里移除；挂起后长期没人管的执行会留一个 key，那是审计用的临时集合，
     * 数量级是「挂起未收口的执行数」，不做额外清理。</p>
     */
    private final Set<String> firstDeltaLogged = ConcurrentHashMap.newKeySet();

    @Override
    public int order() {
        return 0;
    }

    @Override
    public void onExecutionStart(ExecutionStartEvent event) {
        LatencyAudit.point(event.executionId(), "frameStart");
        broadcast(event);
    }

    @Override
    public void onToolCallPrepare(ToolCallPrepareEvent event) {
        broadcastRenderEvent(event);
    }

    @Override
    public void onToolCall(ToolCallStartEvent event) {
        broadcastRenderEvent(event);
    }

    @Override
    public void onToolCallOutput(ToolCallEndEvent event) {
        broadcastRenderEvent(event);
    }

    @Override
    public void onAiMessage(AgentMessageEvent event) {
        broadcastRenderEvent(event);
    }

    @Override
    public void onExecutionError(ExecutionErrorEvent event) {
        firstDeltaLogged.remove(String.valueOf(event.executionId()));
        BroadcastTarget target = resolveTarget(event);
        if (target == null) return;
        ObjectNode payload = objectMapper.valueToTree(event);
        payload.put("errMsg", ExecutionErrorText.resolve(event));
        sseEventPublisher.publishBusiness(target.rootSessionId(), event.type(), payload);
    }

    @Override
    public void onExecutionCompleted(ExecutionCompleteEvent event) {
        firstDeltaLogged.remove(String.valueOf(event.executionId()));
        broadcast(event);
    }

    @Override
    public void onExecutionCancelled(ExecutionCancelledEvent event) {
        firstDeltaLogged.remove(String.valueOf(event.executionId()));
        broadcast(event);
    }

    @Override
    public void onExecutionSuspended(ExecutionSuspendedEvent event) {
        broadcast(event);
    }

    @Override
    public void onExecutionResumed(ExecutionResumedEvent event) {
        broadcast(event);
    }

    @Override
    public void onPartialText(AgentPartialTextEvent event) {
        broadcastPartial(event);
    }

    @Override
    public void onInvokeRetry(InvokeRetryEvent event) {
        BroadcastTarget target = resolveTarget(event);
        if (target == null) return;
        ObjectNode payload = objectMapper.valueToTree(event);
        // 全局 Long 序列化保护雪花标识，等待时长仍按数值交付。
        payload.put("retryDelay", event.getRetryDelay());
        sseEventPublisher.publishBusiness(target.rootSessionId(), event.type(), payload);
    }

    @Override
    public void onCompleteText(AgentCompleteTextEvent event) {
        broadcastRenderEvent(event);
    }

    @Override
    public void onPartialThinking(AgentPartialThinkingEvent event) {
        broadcastPartial(event);
    }

    /**
     * 增量帧的统一出口：首个帧额外打两个审计点，分别对应「模型给到业务侧」与「写进 SSE」。
     *
     * <p>两者必须分开发，中间那一段就是载荷构建 + 写帧的开销；合成一个点会把推送耗时藏进模型耗时里。</p>
     */
    private void broadcastPartial(Event event) {
        String executionId = event.executionId();
        boolean first = executionId != null && firstDeltaLogged.add(executionId);
        if (first) {
            LatencyAudit.point(executionId, "firstDelta");
        }
        broadcastRenderEvent(event);
        if (first) {
            LatencyAudit.point(executionId, "firstPush");
        }
    }

    private void broadcastRenderEvent(Event event) {
        BroadcastTarget target = resolveTarget(event);
        if (target == null) return;
        ObjectNode payload = objectMapper.valueToTree(event);
        String responseId = switch (event) {
            case AgentPartialTextEvent text -> text.responseId();
            case AgentPartialThinkingEvent thought -> thought.responseId();
            case AgentCompleteTextEvent text -> text.responseId();
            case AgentMessageEvent message -> message.getResponseId();
            case ToolCallPrepareEvent tool -> tool.getResponseId();
            case ToolCallStartEvent tool -> tool.getResponseId();
            case ToolCallEndEvent tool -> tool.getResponseId();
            default -> null;
        };
        if (responseId != null) {
            if (event instanceof AgentPartialTextEvent text && text.content() != null) {
                payload.put("order", BlockOrder.text());
            } else if (event instanceof AgentPartialThinkingEvent thought && thought.content() != null) {
                payload.put("order", BlockOrder.thinking());
            } else if (event instanceof AgentCompleteTextEvent) {
                payload.put("order", BlockOrder.text());
            } else if (event instanceof AgentMessageEvent message) {
                ChatResponseEntity response = message.getChatResponseEntity();
                AiMessageEntity aiMessage = response.getAiMessageEntity();
                // 保留展示契约，完整模型结构只用来确认用途，不再额外缓存。
                payload.remove("chatResponseEntity");
                payload.set("text", objectMapper.valueToTree(aiMessage.text()));
                payload.set("thinking", objectMapper.valueToTree(aiMessage.getThinking()));
                // 逐消息时序与 token 明细：内容必须从被移除的 chatResponseEntity 里显式取出，
                // 否则「这条回复花了多久、用了多少 token」到不了前端，只剩会话级汇总可看。
                putResponseMetrics(payload, response.getMetrics());
                putTokenUsage(payload, response.getTokenUsage());
                // 本通道在响应下发时执行尚未终结，无法判断「是否随后挂起」（框架可在此后返回 suspended），
                // 因此结构上恒为非正文。正文归属由轮次终态快照（TurnViewSnapshot → TurnViewAssembler，
                // 同一规则 BodyPlacement.resolve）在轮次 COMPLETED 时升级为 true。
                payload.put("isBody", false);
                payload.put("order", BlockOrder.text());
                payload.put("thinkingOrder", BlockOrder.thinking());
            } else if (event instanceof ToolCallPrepareEvent tool) {
                payload.put("order", BlockOrder.tool(tool.getIndex()));
            } else if (event instanceof ToolCallStartEvent tool) {
                payload.put("order", BlockOrder.tool(tool.getRequestIndex()));
            } else if (event instanceof ToolCallEndEvent tool) {
                payload.put("order", BlockOrder.tool(tool.getRequestIndex()));
            }
        }
        sseEventPublisher.publishBusiness(target.rootSessionId(), event.type(), payload);
    }

    /**
     * 写入本轮模型时序。
     *
     * <p><b>为什么逐字段 put 而不是 {@code valueToTree}</b>：本工程的 Jackson 全局把
     * {@code Long}/{@code long} 序列化成<b>字符串</b>（防雪花 ID 丢精度），而
     * {@code ResponseMetrics.outputMillis()} 是 {@code long}。走 {@code ObjectNode.put}
     * 直接写数值，不经过那个类型序列化器 —— 前端按 number 解析，字符串会被当成「未知」。
     * {@code firstTokenMillis} 为 null（非流式）时显式写 null，不当 0。</p>
     *
     * @param payload SSE 载荷
     * @param metrics 本轮指标；null = 该响应没有采集到（旧路径），整块不下发
     */
    private void putResponseMetrics(ObjectNode payload, ResponseMetrics metrics) {
        if (metrics == null) {
            return;
        }
        ObjectNode node = payload.putObject("metrics");
        Long firstTokenMillis = metrics.firstTokenMillis();
        if (firstTokenMillis == null) {
            node.putNull("firstTokenMillis");
        } else {
            node.put("firstTokenMillis", firstTokenMillis);
        }
        node.put("outputMillis", metrics.outputMillis());
        node.put("generationMillis", metrics.generationMillis());
        node.put("streaming", metrics.streaming());
    }

    /**
     * 写入本轮 token 用量明细（输入/输出/缓存/推理）。
     *
     * <p><b>为什么用 {@link TokenInfo#from}</b>：它把 {@code TokenUsageEntity} 拍平成与终态事件
     * {@code tokenInfo} 完全同形的五个计数，前端复用同一个类型与同一套解析，
     * 不再维护「嵌套用量」和「扁平用量」两套形状。</p>
     *
     * <p>全零用量视为「未采集到」不下发：{@code totalTokens <= 0} 在本系统里等同于「没拿到」，
     * 模型不可能零 token 回复；下发全零对象只会让前端画出一片空明细。</p>
     *
     * @param payload SSE 载荷
     * @param usage   本轮用量；null 或全零时不下发
     */
    private void putTokenUsage(ObjectNode payload, TokenUsageEntity usage) {
        TokenInfo info = TokenInfo.from(usage);
        if (info == null || info.totalTokenCount() == null || info.totalTokenCount() <= 0) {
            return;
        }
        payload.set("tokenUsage", objectMapper.valueToTree(info));
    }

    @Override
    public void onContextUpdated(ContextUpdateEvent event) {
        broadcast(event);
    }

    /**
     * 一轮上下文与上一轮不同 → 推给前端渲染提示卡。
     *
     * <p>载荷里带 {@code reasons} 与各动态段的 old/new 全文（框架已截断），前端据此渲染差异预览；
     * 业务侧不再另算 diff —— 动态段是整段替换，事实本身就是「整段换掉」。</p>
     */
    @Override
    public void onContextChanged(ContextChangedEvent event) {
        broadcast(event);
    }

    /** 上下文被摘要重建（前缀缓存必然失效）→ 推给前端渲染提示卡。 */
    @Override
    public void onContextRebuilt(ContextRebuiltEvent event) {
        broadcast(event);
    }

    /**
     * token 审计成功事件 → 采集并落库（<b>过渡接线</b>，待 workflow 统一
     * {@code ExecutionLifecycleProjectionListener} 落地后迁移到该统一投影）。
     *
     * <p><b>只认 {@link AgentTokenAuditRecordedEvent}</b>：{@link AgentAuditRecordedEvent} 是审计类事件的
     * 公共父接口，将来可能出现别的审计实现（其他口径 / 其他模型），把它们的载荷当成本口径的
     * {@code contextAudit} 会污染快照。因此这里用 {@code instanceof} 过滤，其它实现类型直接忽略。</p>
     *
     * <p><b>异常隔离由框架负责</b>：{@code RuntimeEventPublisher} 按默认 {@code Behavior.CONTAIN}
     * 捕获监听器异常，审计失败不会影响执行终态。</p>
     *
     * @param event 审计成功事件（框架回调）
     */
    @Override
    public void onAuditRecorded(AgentAuditRecordedEvent event) {
        if (!(event instanceof AgentTokenAuditRecordedEvent tokenAudit)) {
            // 其它审计实现类型不属于本口径：忽略（不是错误，不记 warn 以免噪声）。
            return;
        }
        sessionTokenAuditCollector.collect(event.executionId(), tokenAudit.contextAudit(),
                event.eventMetaData(), tokenAudit.timestamp());
    }

    /**
     * token 审计失败事件 → 记失败态（<b>过渡接线</b>，待 workflow 统一
     * {@code ExecutionLifecycleProjectionListener} 落地后迁移）。
     *
     * <p>同样只认 {@link AgentTokenAuditFailedEvent}；异常由框架 {@code Behavior.CONTAIN} 统一隔离。</p>
     *
     * @param event 审计失败事件（框架回调）
     */
    @Override
    public void onAuditFailed(AgentAuditFailedEvent event) {
        if (!(event instanceof AgentTokenAuditFailedEvent tokenAudit)) {
            return;
        }
        sessionTokenAuditCollector.markFailed(event.executionId(), tokenAudit.errorType(),
                tokenAudit.errorMessage(), event.eventMetaData());
    }

    /** 执行终结只广播，连接由会话流自身的生命周期回收。 */
    private void broadcast(Event event) {
        BroadcastTarget target = resolveTarget(event);
        if (target == null) {
            return;
        }
        sseEventPublisher.publish(target.rootSessionId(), event);
    }

    /**
     * 解析本次广播的落点（所属会话 + 根会话）。
     *
     * <p>流式分片一次回答有数百个 Token 块，为每个块查两次库会把「转发」变成数据库热点：
     * 框架事件在构造时已带上 {@link ExecutionEventMetadata} 的归属快照，能读到的就零查库。</p>
     *
     * <p>元数据缺失时回退执行归属查询，且<b>不加本地缓存</b>：旧检查点可能没有这两个键，
     * 缓存只对「仍在上报的旧执行」有意义，却要额外承担失效、容量与并发三份复杂度，
     * 收益远低于风险。自愈路径是下一轮执行 —— 新构造的元数据一律带全键，回退随即消失。</p>
     *
     * <p>两处都拿不到归属就丢弃：宁可少推一帧，也绝不把未知事件改投到别的会话。</p>
     */
    private BroadcastTarget resolveTarget(Event event) {
        String executionId = event.executionId();
        if (executionId == null || executionId.isBlank()) {
            log.warn("丢弃缺少执行身份的事件: event={}", event);
            return null;
        }
        BroadcastTarget fromMetadata = resolveTargetFromMetadata(event);
        if (fromMetadata != null) {
            return fromMetadata;
        }
        try {
            // 复用会话解析结果，避免 rootSessionId(executionId) 再次查询执行表。
            long sessionId = executionLocator.sessionId(executionId);
            long rootSessionId = executionLocator.resolveRootSessionId(sessionId);
            return new BroadcastTarget(sessionId, rootSessionId);
        } catch (IllegalStateException | NumberFormatException e) {
            log.warn("丢弃无法定位根会话的事件: reason={}", e.getMessage());
            return null;
        }
    }

    /**
     * 从事件元数据解析归属；两个键缺一即返回 {@code null} 交由兜底路径。
     *
     * <p>复用 {@link ExecutionEventMetadata} 的解析规则，不另写一份键名与格式判断：
     * 元数据键是十进制字符串，缺失或不可解析返回 {@code null}。</p>
     */
    private static BroadcastTarget resolveTargetFromMetadata(Event event) {
        Map<String, Object> metadata = event.eventMetaData();
        Long sessionId = ExecutionEventMetadata.sessionId(metadata);
        Long rootSessionId = ExecutionEventMetadata.parseRootSessionId(metadata);
        if (sessionId == null || rootSessionId == null) {
            return null;
        }
        return new BroadcastTarget(sessionId, rootSessionId);
    }

    /** 一次广播的落点：执行所属会话与其根会话。 */
    private record BroadcastTarget(long sessionId, long rootSessionId) {
    }
}
