package com.summit.lx.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.summit.core.conversation.ChangedDiff;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.api.ResponseMetrics;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.event.*;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.ContextSectionKind;
import com.summit.core.conversation.message.TokenUsageEntity;
import com.summit.core.tool.ToolCallStatus;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.execution.application.service.ExecutionLocator;
import com.summit.lx.session.application.convert.TurnViewAssembler;
import com.summit.lx.session.application.service.SessionTokenAuditCollector;
import com.summit.lx.session.domain.model.SessionMessage;
import com.summit.lx.session.domain.model.SessionMessageType;
import com.summit.lx.shared.vo.block.BlockOrder;
import com.summit.lx.shared.vo.block.TextBlock;
import com.summit.lx.turn.domain.model.ChatTurnStatus;
import com.summit.lx.workflow.infrastructure.config.JsonConfig;
import com.summit.lx.workflow.infrastructure.listener.agent.AgentEventListener;
import com.summit.lx.workflow.infrastructure.stream.SseEventPublisher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.*;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** 片段偏移、根会话路由及终态后的连接寿命必须同时守住。 */
class AgentEventListenerTest {
    @Test
    void retryRoutesToRootSessionAndRetainsFailedResponseAndTurnIdentity() {
        resolveSession();
        AgentEventListener retryListener = new AgentEventListener(new JsonConfig().objectMapper(), publisher, identity, mock(SessionTokenAuditCollector.class));
        InvokeRetryEvent event = InvokeRetryEvent.builder().executionId(EXECUTION_ID).responseId(RESPONSE_ID)
                .retryCount(2).retryDelay(750).timeUnit(TimeUnit.MILLISECONDS)
                .metaData(Map.of("turnId", Long.toString(TURN_ID), "sessionId", Long.toString(SESSION_ID))).build();
        retryListener.onInvokeRetry(event);
        ArgumentCaptor<ObjectNode> captured = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("INVOKE_RETRY"), captured.capture());
        ObjectNode payload = captured.getValue();
        assertEquals("INVOKE_RETRY", payload.get("type").asText());
        assertEquals(RESPONSE_ID, payload.get("responseId").asText());
        assertEquals(Long.toString(TURN_ID), payload.path("metaData").path("turnId").asText());
        assertEquals("MILLISECONDS", payload.get("timeUnit").asText());
        assertEquals(750, payload.get("retryDelay").asLong());
        assertEquals(true, payload.get("retryDelay").isIntegralNumber());
    }
    private static final String EXECUTION_ID = "2105000000000000001";
    private static final long SESSION_ID = 2105000000000000002L;
    private static final long ROOT_SESSION_ID = 2105000000000000003L;
    private static final long TURN_ID = 2105000000000000004L;
    /** 框架下发的本轮模型调用身份；监听器只透传，不解读。 */
    private static final String RESPONSE_ID = "2105000000000000101";

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final SseEventPublisher publisher = mock(SseEventPublisher.class);
    private final ExecutionLocator identity = mock(ExecutionLocator.class);
    private final AgentEventListener listener =
            new AgentEventListener(objectMapper, publisher, identity, mock(SessionTokenAuditCollector.class));

    /** 「流仍然连着」用的真实传输层：mock emitter 挂在真注册表里，连接数才是可断言的结果。 */
    private final SseEventPublisher livePublisher = new SseEventPublisher() {
        @Override
        protected SseEmitter newEmitter() {
            SseEmitter emitter = mock(SseEmitter.class);
            liveEmitters.add(emitter);
            return emitter;
        }
    };
    private final List<SseEmitter> liveEmitters = new ArrayList<>();
    private final AgentEventListener liveListener =
            new AgentEventListener(objectMapper, livePublisher, identity, mock(SessionTokenAuditCollector.class));

    @BeforeEach
    void setUp() {
    }

    @AfterEach
    void tearDown() {
        livePublisher.close();
    }

    /** 挂一条真实的会话流，返回它的 emitter 以便断言「确实写进去了」。 */
    private SseEmitter mountSessionStream() {
        livePublisher.connect(ROOT_SESSION_ID);
        return liveEmitters.get(liveEmitters.size() - 1);
    }

    @Test
    void partialTextRoutesToRootSession() {
        resolveSession();
        AgentPartialTextEvent event = new AgentPartialTextEvent("agent", EXECUTION_ID, RESPONSE_ID, "你好", 0,
                Map.of("turnId", Long.toString(TURN_ID)), null);

        listener.onPartialText(event);

        ArgumentCaptor<ObjectNode> payload = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("PARTIAL_TEXT"), payload.capture());
        assertEquals("你好", payload.getValue().get("content").asText());
        assertEquals(RESPONSE_ID.toString(), payload.getValue().get("responseId").asText());
        assertEquals(0, payload.getValue().get("offset").asInt());
        assertEquals("PARTIAL_TEXT", payload.getValue().get("type").asText());
        verifySingleIdentityResolution();
    }

    @Test
    void partialTextOffsetsComeFromProducer() {
        resolveSession();
        Map<String, Object> metadata = Map.of("turnId", Long.toString(TURN_ID));
        listener.onPartialText(new AgentPartialTextEvent("agent", EXECUTION_ID, RESPONSE_ID, "🔎", 7, metadata, null));
        listener.onPartialText(new AgentPartialTextEvent("agent", EXECUTION_ID, RESPONSE_ID, "完成", 0, metadata, null));
        listener.onPartialText(new AgentPartialTextEvent("agent", EXECUTION_ID, UUID.randomUUID().toString(), "新响应", 0, metadata, null));

        ArgumentCaptor<ObjectNode> payload = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher, times(3)).publishBusiness(eq(ROOT_SESSION_ID), eq("PARTIAL_TEXT"), payload.capture());
        assertEquals(List.of(7, 0, 0), payload.getAllValues().stream().map(value -> value.get("offset").asInt()).toList());
    }

    @Test
    void thinkingOffsetsDoNotConsumeTextOffsets() {
        resolveSession();
        Map<String, Object> metadata = Map.of("turnId", Long.toString(TURN_ID));
        listener.onPartialThinking(new AgentPartialThinkingEvent("agent", EXECUTION_ID, "分析", 0, RESPONSE_ID, metadata, null));
        listener.onPartialText(new AgentPartialTextEvent("agent", EXECUTION_ID, RESPONSE_ID, "正文", 0, metadata, null));
        listener.onPartialThinking(new AgentPartialThinkingEvent("agent", EXECUTION_ID, "问题", 2, RESPONSE_ID, metadata, null));

        ArgumentCaptor<ObjectNode> thinking = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher, times(2)).publishBusiness(eq(ROOT_SESSION_ID), eq("PARTIAL_THINKING"), thinking.capture());
        assertEquals(List.of(0, 2), thinking.getAllValues().stream().map(value -> value.get("offset").asInt()).toList());
        ArgumentCaptor<ObjectNode> text = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("PARTIAL_TEXT"), text.capture());
        assertEquals(0, text.getValue().get("offset").asInt());
    }

    @Test
    @DisplayName("AI_MESSAGE 带上本轮时序与 token 明细，且毫秒是数值不是字符串")
    void aiMessageCarriesPerRoundMetricsAndTokenUsage() {
        resolveSession();
        // 用生产配置的 mapper（全局 Long→String），确保毫秒不会退化成字符串。
        AgentEventListener jsonListener = new AgentEventListener(
                new JsonConfig().objectMapper(), publisher, identity, mock(SessionTokenAuditCollector.class));
        Map<String, Object> metadata = Map.of("sessionId", Long.toString(SESSION_ID), "turnId", Long.toString(TURN_ID));
        AiMessageEntity aiMessage = AiMessageEntity.builder().text("正文").thinking("").build();
        ChatResponseEntity streamed = ChatResponseEntity.builder().responseId(RESPONSE_ID)
                .aiMessageEntity(aiMessage)
                .metrics(ResponseMetrics.streaming(400, 1200))
                .tokenUsage(TokenUsageEntity.of(120, 100, 20))
                .build();

        jsonListener.onAiMessage(new AgentMessageEvent(streamed, EXECUTION_ID, RESPONSE_ID, metadata));

        ArgumentCaptor<ObjectNode> payload = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("AI_MESSAGE"), payload.capture());
        ObjectNode node = payload.getValue();
        // 全量模型结构仍然不出现，只多出提取出来的两块：
        assertNull(node.get("chatResponseEntity"));
        assertEquals(400, node.get("metrics").get("firstTokenMillis").asInt());
        assertTrue(node.get("metrics").get("outputMillis").isIntegralNumber(),
                "毫秒必须是 JSON 数字：全局 Long→String 会让前端把它当成未知");
        assertEquals(1200, node.get("metrics").get("outputMillis").asInt());
        assertEquals(800, node.get("metrics").get("generationMillis").asInt());
        assertTrue(node.get("metrics").get("streaming").asBoolean());
        assertEquals(120, node.get("tokenUsage").get("totalTokenCount").asInt());
        assertEquals(100, node.get("tokenUsage").get("inputTokenCount").asInt());
        assertEquals(20, node.get("tokenUsage").get("outputTokenCount").asInt());
    }

    @Test
    @DisplayName("非流式没有首 token：字段显式为 null，不当 0；未采集用量不下发")
    void nonStreamingWithoutUsageOmitsFirstTokenAndUsage() {
        resolveSession();
        AiMessageEntity aiMessage = AiMessageEntity.builder().text("正文").thinking("").build();
        ChatResponseEntity blocking = ChatResponseEntity.builder().responseId(RESPONSE_ID)
                .aiMessageEntity(aiMessage)
                .metrics(ResponseMetrics.nonStreaming(600))
                .build();

        listener.onAiMessage(new AgentMessageEvent(blocking, EXECUTION_ID, RESPONSE_ID,
                Map.of("sessionId", Long.toString(SESSION_ID), "turnId", Long.toString(TURN_ID))));

        ArgumentCaptor<ObjectNode> payload = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("AI_MESSAGE"), payload.capture());
        ObjectNode node = payload.getValue();
        assertTrue(node.get("metrics").get("firstTokenMillis").isNull(), "非流式没有首 token，写 null 而不是 0");
        assertEquals(600, node.get("metrics").get("generationMillis").asInt());
        assertNull(node.get("tokenUsage"), "未采集到用量时整块不下发，不伪造全零明细");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void fullResponseSuppliesIsBodyBeforeToolsAndMatchesHistory(boolean hasTools) throws Exception {
        resolveSession();
        Map<String, Object> metadata = Map.of("sessionId", Long.toString(SESSION_ID), "turnId", Long.toString(TURN_ID));
        List<ToolCallRequest> requests = hasTools ? List.of(new ToolCallRequest("c1", "tool", 0, "{}")) : List.of();
        AiMessageEntity aiMessage = AiMessageEntity.builder().text("响应正文").thinking("分析").toolCalls(requests).build();
        ChatResponseEntity response = ChatResponseEntity.builder().responseId(RESPONSE_ID).aiMessageEntity(aiMessage).build();
        listener.onPartialText(new AgentPartialTextEvent("a", EXECUTION_ID, RESPONSE_ID, "响应", 0, metadata, null));
        listener.onCompleteText(AgentCompleteTextEvent.builder().executionId(EXECUTION_ID).responseId(RESPONSE_ID)
                .content("响应正文").metaData(metadata).build());
        verify(publisher, never()).publishBusiness(eq(ROOT_SESSION_ID), eq("AI_MESSAGE"), any());
        ArgumentCaptor<ObjectNode> partial = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("PARTIAL_TEXT"), partial.capture());
        assertNull(partial.getValue().get("isBody"), "片段事件不下发 isBody");

        listener.onAiMessage(new AgentMessageEvent(response, EXECUTION_ID, RESPONSE_ID, metadata));
        ArgumentCaptor<ObjectNode> resolved = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("AI_MESSAGE"), resolved.capture());
        // 实时通道在响应下发时执行尚未终结，无法判断「是否随后挂起」—— 结构上恒为非正文。
        assertFalse(resolved.getValue().get("isBody").asBoolean(), "实时 AI_MESSAGE 事件恒 isBody=false");
        assertEquals("响应正文", resolved.getValue().get("text").asText());
        assertEquals("分析", resolved.getValue().get("thinking").asText());
        assertEquals(RESPONSE_ID, resolved.getValue().get("responseId").asText());
        assertEquals(Long.toString(TURN_ID), resolved.getValue().get("metaData").get("turnId").asText());
        assertNull(resolved.getValue().get("chatResponseEntity"));
        assertEquals(0, resolved.getValue().get("thinkingOrder").asInt());
        assertEquals(1, resolved.getValue().get("order").asInt());

        // 历史/快照通道走装配器的完整规则：同一行只有在 COMPLETED 且为本轮收尾、且无工具请求时才是正文。
        TurnViewAssembler assembler = new TurnViewAssembler(objectMapper, null);
        SessionMessage row = SessionMessage.builder().id(1L).turnId(TURN_ID).responseId(RESPONSE_ID)
                .type(SessionMessageType.AI).text(objectMapper.writeValueAsString(aiMessage)).build();
        TextBlock historical = (TextBlock) assembler
                .assembleBlocks(TURN_ID, List.of(row), Map.of(), ChatTurnStatus.COMPLETED).stream()
                .filter(block -> block instanceof TextBlock).findFirst().orElseThrow();
        assertEquals(!hasTools, historical.isBody(),
                "历史通道：无工具请求的收尾响应在 COMPLETED 时才是正文");
        if (hasTools) {
            listener.onToolCall(new ToolCallStartEvent("c1", EXECUTION_ID, "tool", "{}", RESPONSE_ID, metadata, 0));
            ArgumentCaptor<ObjectNode> tool = ArgumentCaptor.forClass(ObjectNode.class);
            verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("TOOL_CALL"), tool.capture());
            assertEquals(2, tool.getValue().get("order").asInt());
            InOrder delivery = inOrder(publisher);
            delivery.verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("AI_MESSAGE"), any());
            delivery.verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("TOOL_CALL"), any());
        }
    }
    @Test
    void modelRequestOrderIsVisibleBeforeSnapshotEvenWhenToolsStartInReverseOrder() {
        resolveSession();
        Map<String, Object> metadata = Map.of("turnId", Long.toString(TURN_ID));
        listener.onToolCall(new ToolCallStartEvent("second", EXECUTION_ID, "tool", "{}", RESPONSE_ID, metadata, 1));
        listener.onToolCall(new ToolCallStartEvent("first", EXECUTION_ID, "tool", "{}", RESPONSE_ID, metadata, 0));
        ArgumentCaptor<ObjectNode> payload = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher, times(2)).publishBusiness(eq(ROOT_SESSION_ID), eq("TOOL_CALL"), payload.capture());
        assertEquals(List.of(3, 2), payload.getAllValues().stream().map(item -> item.get("order").asInt()).toList());
    }

    @Test
    void executionStartRoutesToRootSession() {
        resolveSession();
        ExecutionStartEvent event = new ExecutionStartEvent(EXECUTION_ID,
                Map.of("turnId", Long.toString(TURN_ID)));

        listener.onExecutionStart(event);

        assertEquals(EXECUTION_ID, publishedEvent(ExecutionStartEvent.class).getValue().executionId());
        verifySingleIdentityResolution();
    }

    @Test
    void contextUpdateRoutesToRootSession() {
        resolveSession();
        ContextUpdateEvent event =
                new ContextUpdateEvent(EXECUTION_ID, ContextUpdateEvent.Phase.UPDATE, null, "用量刷新");

        listener.onContextUpdated(event);

        assertSame(event, publishedEvent(ContextUpdateEvent.class).getValue());
    }

    /** 一轮上下文变化（动态段改写）必须广播出去：前端靠它渲染提示卡与差异预览。 */
    @Test
    void contextChangedRoutesToRootSessionWithChangedSections() {
        resolveSession();
        ContextChangedEvent event = ContextChangedEvent.builder()
                .executionId(EXECUTION_ID)
                .metaData(Map.of("turnId", Long.toString(TURN_ID)))
                .contextRevision(1)
                .reasons(Set.of(ContextChangeReason.DYNAMIC_SECTIONS_CHANGED))
                .changedSections(Map.of(ContextSectionKind.MEMORY, new ChangedDiff("旧记忆", "新记忆")))
                .currentLiveBlocks(3)
                .maxLiveBlocks(8)
                .build();

        listener.onContextChanged(event);

        assertSame(event, publishedEvent(ContextChangedEvent.class).getValue());
    }

    /** 摘要重建是破坏性事实（前缀缓存必失效），同样必须广播。 */
    @Test
    void contextRebuiltRoutesToRootSession() {
        resolveSession();
        ContextRebuiltEvent event = ContextRebuiltEvent.builder()
                .executionId(EXECUTION_ID)
                .metaData(Map.of("turnId", Long.toString(TURN_ID)))
                .contextRevision(2)
                .summaryGeneration(2)
                .messageCount(7)
                .build();

        listener.onContextRebuilt(event);

        assertSame(event, publishedEvent(ContextRebuiltEvent.class).getValue());
    }

    /** 工具生命周期事件同样按根会话广播。 */
    @Test
    void toolLifecycleEventsUseFrameworkPositionWithoutRegisteredModelList() {
        resolveSession();
        Map<String, Object> metadata = Map.of(
                "sessionId", Long.toString(SESSION_ID),
                "turnId", Long.toString(TURN_ID));

        listener.onToolCall(new ToolCallStartEvent("call_1", EXECUTION_ID, "read_file", "{}", RESPONSE_ID, metadata, 7));
        listener.onToolCallOutput(new ToolCallEndEvent("call_1", EXECUTION_ID, RESPONSE_ID, "read_file", "{}", "内容",
                metadata, ToolCallStatus.COMPLETED, 7));

        ArgumentCaptor<ObjectNode> payload = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher, times(2)).publishBusiness(eq(ROOT_SESSION_ID), any(String.class), payload.capture());
        assertEquals("STARTED", payload.getAllValues().get(0).get("resultStatus").asText());
        assertEquals("COMPLETED", payload.getAllValues().get(1).get("resultStatus").asText());
        assertEquals(9, payload.getAllValues().get(0).get("order").asInt());
        assertEquals(9, payload.getAllValues().get(1).get("order").asInt());
        assertEquals(7, payload.getAllValues().get(0).get("requestIndex").asInt());
        assertEquals(7, payload.getAllValues().get(1).get("requestIndex").asInt());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void missingExecutionIdIsDroppedBeforeLookups(String executionId) {
        listener.onExecutionStart(new ExecutionStartEvent(executionId));

        verifyNoInteractions(identity, publisher);
    }

    @Test
    void unknownExecutionIsDropped() {
        when(identity.sessionId(EXECUTION_ID)).thenThrow(new IllegalStateException("unknown execution"));

        listener.onExecutionStart(new ExecutionStartEvent(EXECUTION_ID));

        verifyNoInteractions(publisher);
    }

    @Test
    void unknownRootSessionIsDropped() {
        when(identity.sessionId(EXECUTION_ID)).thenReturn(SESSION_ID);
        when(identity.resolveRootSessionId(SESSION_ID)).thenThrow(new IllegalStateException("unknown session"));

        listener.onExecutionStart(new ExecutionStartEvent(EXECUTION_ID));

        verifyNoInteractions(publisher);
    }

// ------------------------------------------------------------------
    // 终态：照常广播，会话流保持连接
    // ------------------------------------------------------------------

    /**
     * 根执行完成：终态事件照常投递到根会话。
     *
     * <p>这里用 mock publisher 断言「广播了什么」；「流有没有被关」由下面的
     * {@link #terminalEventsKeepSessionStreamConnected} 用真实连接数断言。</p>
     */
    @Test
    @DisplayName("根执行完成：广播终态事件到根会话")
    void rootCompletionBroadcastsTerminalEvent() {
        resolveRootExecution();
        ExecutionCompleteEvent event = new ExecutionCompleteEvent(EXECUTION_ID, null);

        listener.onExecutionCompleted(event);

        verify(publisher).publish(ROOT_SESSION_ID, event);
    }

    @Test
    @DisplayName("失败推送去掉异常类名前缀，保留事件身份和原始事件")
    void stripsExceptionPrefixesBeforeBroadcast() {
        resolveRootExecution();
        String original = "dev.langchain4j.exception.TimeoutException: java.net.http.HttpTimeoutException: request timed out";
        ExecutionErrorEvent event = new ExecutionErrorEvent(original, null, EXECUTION_ID, null, null,
                Map.of("turnId", Long.toString(TURN_ID)));

        listener.onExecutionError(event);

        ArgumentCaptor<ObjectNode> payload = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("EXECUTION_FAILED"), payload.capture());
        assertEquals("request timed out", payload.getValue().path("errMsg").asText());
        assertEquals(EXECUTION_ID, payload.getValue().path("executionId").asText());
        assertEquals(Long.toString(TURN_ID), payload.getValue().path("metaData").path("turnId").asText());
        assertEquals(objectMapper.valueToTree(event).get("timestamp"), payload.getValue().get("timestamp"));
        assertEquals(original, event.getErrMsg());
    }

    /** 适配器退役后线上异常换成框架自有类型：同一套「去掉类名前缀」规则必须继续成立。 */
    @Test
    @DisplayName("框架自有异常同样去掉类名前缀")
    void stripsFrameworkExceptionPrefixesBeforeBroadcast() {
        resolveRootExecution();
        String original = "com.summit.core.exception.RetriableModelException: java.net.http.HttpTimeoutException: request timed out";
        ExecutionErrorEvent event = new ExecutionErrorEvent(original, null, EXECUTION_ID, null, null,
                Map.of("turnId", Long.toString(TURN_ID)));

        listener.onExecutionError(event);

        ArgumentCaptor<ObjectNode> payload = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("EXECUTION_FAILED"), payload.capture());
        assertEquals("request timed out", payload.getValue().path("errMsg").asText());
        assertEquals(EXECUTION_ID, payload.getValue().path("executionId").asText());
        assertEquals(original, event.getErrMsg());
    }

    /** 失败 / 取消与完成同口径：都只广播。 */
    @Test
    @DisplayName("根执行失败 / 取消：照常广播到根会话")
    void failureAndCancellationBroadcastTerminalEvents() {
        resolveRootExecution();
        ExecutionErrorEvent failure = new ExecutionErrorEvent("boom", null, EXECUTION_ID, null, null, null);
        ExecutionCancelledEvent cancelled = new ExecutionCancelledEvent(EXECUTION_ID, null, null);

        listener.onExecutionError(failure);
        listener.onExecutionCancelled(cancelled);

        ArgumentCaptor<ObjectNode> payload = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("EXECUTION_FAILED"), payload.capture());
        assertEquals("boom", payload.getValue().path("errMsg").asText());
        verify(publisher).publish(ROOT_SESSION_ID, cancelled);
    }

    /** 子执行终结（某次委派完成）同样只是广播：事件仍归到根会话那条流上。 */
    @Test
    @DisplayName("子会话执行终结：广播到根会话")
    void subSessionTerminalBroadcastsToRootSession() {
        resolveSession();
        ExecutionCompleteEvent event = new ExecutionCompleteEvent(EXECUTION_ID, null);

        listener.onExecutionCompleted(event);

        verify(publisher).publish(ROOT_SESSION_ID, event);
    }

    /**
     * 完成 / 失败 / 取消走完一遍后，<b>会话流仍然连着</b>。
     *
     * <p>断言的是<b>结果</b>（连接数不变、emitter 仍收到写入），不是「某个方法没被调用」——
     * 后者守着的是一个名字：方法删了断言就失效，方法改名还会假绿。早先这里正是
     * {@code verify(never()).disconnectRoot(...)}，现在换成契约本身。</p>
     */
    @Test
    @DisplayName("完成 / 失败 / 取消：会话流仍然连着（断言连接数，不靠断言方法没被调）")
    void terminalEventsKeepSessionStreamConnected() throws java.io.IOException {
        resolveRootExecution();
        SseEmitter emitter = mountSessionStream();
        int connected = livePublisher.connectedCount();

        liveListener.onExecutionCompleted(new ExecutionCompleteEvent(EXECUTION_ID, null));
        liveListener.onExecutionError(new ExecutionErrorEvent("boom", null, EXECUTION_ID, null, null, null));
        liveListener.onExecutionCancelled(new ExecutionCancelledEvent(EXECUTION_ID, null, null));

        // 终态事件确实写进了这条流（挂载时的 READY 之外，每条终态各一帧）。
        verify(emitter, times(4)).send(any(SseEmitter.SseEventBuilder.class));
        assertEquals(connected, livePublisher.connectedCount(),
                "执行终结不得摘掉会话流：连接还在，前端下一次发送前无需重挂");
    }

    /** 挂起不是终结：恢复后的整轮事件仍要经这条流下发。 */
    @Test
    @DisplayName("挂起照常广播到根会话")
    void suspendedBroadcastsToRootSession() {
        resolveRootExecution();
        ExecutionSuspendedEvent event = new ExecutionSuspendedEvent(EXECUTION_ID);

        listener.onExecutionSuspended(event);

        verify(publisher).publish(ROOT_SESSION_ID, event);
    }

    /** 执行无归属：事件丢弃，也不关任何流（不能凭缺失身份去关别人的会话）。 */
    @Test
    @DisplayName("执行无归属：终态事件丢弃，不关任何流")
    void unknownExecutionTerminalDoesNotCloseStream() {
        when(identity.sessionId(EXECUTION_ID)).thenThrow(new IllegalStateException("unknown execution"));

        listener.onExecutionCompleted(new ExecutionCompleteEvent(EXECUTION_ID, null));

        verifyNoInteractions(publisher);
    }

    // ------------------------------------------------------------------
    // 流式分片的归属路由：元数据完整时零查库，缺失时有界回退，仍不可归属则丢弃。
    // ------------------------------------------------------------------

    /** 子会话 ID：与根会话不同，用来验证发布落点是根而不是子。 */
    private static final long SUB_SESSION_ID = 2105000000000000005L;

    /** 真实分片入口（partial text）连发 5 片：元数据完整时一次库都不查。 */
    @Test
    @DisplayName("流式文本分片：元数据完整时 0 次归属查库，落点是根会话")
    void partialTextWithFullMetadataQueriesNothing() {
        Map<String, Object> metadata = ExecutionEventMetadata.of(ROOT_SESSION_ID, ROOT_SESSION_ID, TURN_ID, null, 0L);

        for (int index = 0; index < 5; index++) {
            listener.onPartialText(new AgentPartialTextEvent("agent", EXECUTION_ID, RESPONSE_ID,
                    "片" + index, index, metadata, null));
        }

        ArgumentCaptor<ObjectNode> payload = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher, times(5)).publishBusiness(eq(ROOT_SESSION_ID), eq("PARTIAL_TEXT"), payload.capture());
        assertEquals("片4", payload.getAllValues().get(4).get("content").asText());
        verifyNoInteractions(identity);
    }

    /** 子会话的流式思考分片：发布到根会话，且不查库。 */
    @Test
    @DisplayName("思考分片来自子会话：发布到根会话，且不查库")
    void partialThinkingFromSubSessionRoutesToRootWithoutQuery() {
        Map<String, Object> metadata = ExecutionEventMetadata.of(ROOT_SESSION_ID, SUB_SESSION_ID, TURN_ID, TURN_ID, 3L);

        listener.onPartialThinking(new AgentPartialThinkingEvent("agent", EXECUTION_ID, "在想", 0, RESPONSE_ID,
                metadata, null));

        ArgumentCaptor<ObjectNode> payload = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("PARTIAL_THINKING"), payload.capture());
        assertEquals(BlockOrder.thinking(), payload.getValue().path("order").asLong());
        verifyNoInteractions(identity);
    }

    /** 工具调用与完整文本同样走元数据：这两条也是高频入口。 */
    @Test
    @DisplayName("工具调用与完整文本：元数据完整时都不查库")
    void toolCallAndCompleteTextUseMetadata() {
        Map<String, Object> metadata = ExecutionEventMetadata.of(ROOT_SESSION_ID, SUB_SESSION_ID, TURN_ID, null, 1L);
        ToolCallStartEvent tool = new ToolCallStartEvent("request-1", EXECUTION_ID, "read_file", "{}",
                RESPONSE_ID, metadata, 0);

        listener.onToolCall(tool);
        listener.onCompleteText(new AgentCompleteTextEvent("agent", EXECUTION_ID, "完整文本", RESPONSE_ID,
                null, metadata, null));

        verify(publisher, times(2)).publishBusiness(eq(ROOT_SESSION_ID), any(String.class), any(ObjectNode.class));
        verifyNoInteractions(identity);
    }

    /** 终态事件（走 publish 而非 publishBusiness）同样吃元数据。 */
    @Test
    @DisplayName("执行完成：元数据完整时按根会话广播，不查库")
    void executionCompletedUsesMetadata() {
        ExecutionCompleteEvent event = new ExecutionCompleteEvent(EXECUTION_ID, null,
                ExecutionEventMetadata.of(ROOT_SESSION_ID, SUB_SESSION_ID, TURN_ID, null, 2L));

        listener.onExecutionCompleted(event);

        verify(publisher).publish(ROOT_SESSION_ID, event);
        verifyNoInteractions(identity);
    }

    /** 旧检查点没有归属键：回退执行归属查询，结果与改造前一致（每个事件恰好 2 次查库）。 */
    @Test
    @DisplayName("元数据缺失：回退查库，落点仍正确（每事件 2 次查询）")
    void missingMetadataFallsBackToLocator() {
        resolveSession();
        Map<String, Object> legacyMetadata = Map.of("turnId", Long.toString(TURN_ID));

        listener.onPartialText(new AgentPartialTextEvent("agent", EXECUTION_ID, RESPONSE_ID, "你好", 0,
                legacyMetadata, null));

        verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("PARTIAL_TEXT"), any(ObjectNode.class));
        verifySingleIdentityResolution();
    }

    /** 只有一半归属（缺根会话键）也必须走兜底，不能拿半截元数据拼一个落点。 */
    @Test
    @DisplayName("元数据只有 sessionId：仍回退查库，落点取查库结果")
    void partialMetadataFallsBackToLocator() {
        resolveSession();
        Map<String, Object> halfMetadata = Map.of("sessionId", Long.toString(SESSION_ID));

        listener.onPartialText(new AgentPartialTextEvent("agent", EXECUTION_ID, RESPONSE_ID, "你好", 0,
                halfMetadata, null));

        verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("PARTIAL_TEXT"), any(ObjectNode.class));
        verifySingleIdentityResolution();
    }

    /** 元数据缺失且执行查不到：丢弃，不发布任何帧，并留一条 warn（绝不改投别的会话）。 */
    @Test
    @DisplayName("完全不可归属：不发布任何帧，并记一条 warn")
    void unattributableChunkIsDroppedWithWarn() {
        when(identity.sessionId(EXECUTION_ID)).thenThrow(new IllegalStateException("执行不存在"));
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger)
                org.slf4j.LoggerFactory.getLogger(AgentEventListener.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            listener.onPartialText(new AgentPartialTextEvent("agent", EXECUTION_ID, RESPONSE_ID, "你好", 0,
                    Map.of(), null));

            verifyNoInteractions(publisher);
            assertTrue(appender.list.stream().anyMatch(logged ->
                            logged.getLevel() == ch.qos.logback.classic.Level.WARN
                                    && logged.getFormattedMessage().contains("丢弃")),
                    "丢弃必须留下 warn，实际日志: " + appender.list);
        } finally {
            logger.detachAppender(appender);
        }
    }

    /** 连执行身份都没有的分片：同样丢弃，不发布。 */
    @Test
    @DisplayName("缺少执行身份：丢弃，不发布任何帧")
    void chunkWithoutExecutionIdIsDropped() {
        listener.onPartialText(new AgentPartialTextEvent("agent", "  ", RESPONSE_ID, "你好", 0,
                ExecutionEventMetadata.of(ROOT_SESSION_ID, SUB_SESSION_ID, TURN_ID, null, 0L), null));

        verifyNoInteractions(publisher);
        verifyNoInteractions(identity);
    }

    /** 工具准备事件透传到根会话，并按工具请求序号补齐展示位置。 */
    @Test
    @DisplayName("工具准备事件：透传至根会话并写入 BlockOrder")
    void toolCallPrepareRoutesToRootSessionWithBlockOrder() {
        resolveSession();
        ToolCallPrepareEvent event = ToolCallPrepareEvent.builder()
                .executionId(EXECUTION_ID)
                .responseId(RESPONSE_ID)
                .agentId("agent")
                .toolCallId("call-prepare-1")
                .toolName("edit_file")
                .index(2)
                .partialArguments("{\"path\":")
                .metaData(Map.of("turnId", Long.toString(TURN_ID)))
                .build();

        listener.onToolCallPrepare(event);

        ArgumentCaptor<ObjectNode> payload = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("TOOL_CALL_PREPARE"), payload.capture());
        ObjectNode body = payload.getValue();
        assertEquals("TOOL_CALL_PREPARE", body.get("type").asText());
        assertEquals(BlockOrder.tool(2), body.get("order").asInt());
        assertEquals(RESPONSE_ID, body.get("responseId").asText());
        assertEquals("call-prepare-1", body.get("toolCallId").asText());
        assertEquals("edit_file", body.get("toolName").asText());
        assertTrue(body.get("shouldShowArgv").asBoolean());
        assertEquals(Long.toString(TURN_ID), body.path("metaData").path("turnId").asText());
        verifySingleIdentityResolution();
    }

    @Test
    @DisplayName("工具事件：shouldShowArgv 仅对白名单内置工具与显式外部 ACP 工具为 true")
    void toolEventsExposeShouldShowArgvByBackendPolicy() {
        resolveSession();
        Map<String, Object> baseMeta = Map.of("turnId", Long.toString(TURN_ID));
        Map<String, Object> acpMeta = Map.of(
                "turnId", Long.toString(TURN_ID),
                "externalSource", Map.of("source", "ACP"));

        listener.onToolCall(new ToolCallStartEvent("c-cmd", EXECUTION_ID, "execute_command", "{\"command\":\"ls\"}",
                RESPONSE_ID, baseMeta, 0));
        listener.onToolCall(new ToolCallStartEvent("c-edit", EXECUTION_ID, "edit_file", "{}",
                RESPONSE_ID, baseMeta, 1));
        listener.onToolCall(new ToolCallStartEvent("c-write", EXECUTION_ID, "write_file", "{}",
                RESPONSE_ID, baseMeta, 2));
        listener.onToolCall(new ToolCallStartEvent("c-read", EXECUTION_ID, "read_file", "{}",
                RESPONSE_ID, baseMeta, 3));
        listener.onToolCall(new ToolCallStartEvent("c-acp", EXECUTION_ID, "Bash", "{\"cmd\":\"ls\"}",
                RESPONSE_ID, acpMeta, 4));
        listener.onToolCallOutput(new ToolCallEndEvent("c-acp", EXECUTION_ID, RESPONSE_ID, "Bash",
                "{\"cmd\":\"ls\"}", "ok", acpMeta, ToolCallStatus.COMPLETED, 4));
        listener.onToolCallPrepare(ToolCallPrepareEvent.builder()
                .executionId(EXECUTION_ID)
                .responseId(RESPONSE_ID)
                .agentId("agent")
                .toolCallId("c-prep-read")
                .toolName("read_file")
                .index(5)
                .partialArguments("{")
                .metaData(baseMeta)
                .build());

        ArgumentCaptor<ObjectNode> starts = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher, times(5)).publishBusiness(eq(ROOT_SESSION_ID), eq("TOOL_CALL"), starts.capture());
        assertEquals(List.of(true, true, true, false, true),
                starts.getAllValues().stream().map(node -> node.get("shouldShowArgv").asBoolean()).toList());

        ArgumentCaptor<ObjectNode> ends = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("TOOL_COMPLETED"), ends.capture());
        assertTrue(ends.getValue().get("shouldShowArgv").asBoolean());

        ArgumentCaptor<ObjectNode> prepares = ArgumentCaptor.forClass(ObjectNode.class);
        verify(publisher).publishBusiness(eq(ROOT_SESSION_ID), eq("TOOL_CALL_PREPARE"), prepares.capture());
        assertFalse(prepares.getValue().get("shouldShowArgv").asBoolean());
    }

    private void resolveSession() {
        when(identity.sessionId(EXECUTION_ID)).thenReturn(SESSION_ID);
        when(identity.resolveRootSessionId(SESSION_ID)).thenReturn(ROOT_SESSION_ID);
    }

    /** 根自身的执行：执行所属会话即根会话。 */
    private void resolveRootExecution() {
        when(identity.sessionId(EXECUTION_ID)).thenReturn(ROOT_SESSION_ID);
        when(identity.resolveRootSessionId(ROOT_SESSION_ID)).thenReturn(ROOT_SESSION_ID);
    }

    private void verifySingleIdentityResolution() {
        verify(identity).sessionId(EXECUTION_ID);
        verify(identity).resolveRootSessionId(SESSION_ID);
        verifyNoMoreInteractions(identity);
    }

    /** 捕获投递到根会话的那条事件；泛型只用于调用点取字段，类型断言交给测试自身。 */
    @SuppressWarnings("unchecked")
    private <T extends Event> ArgumentCaptor<T> publishedEvent(Class<T> type) {
        // 事件面现在统一是 Event：runtime / context 事件不再是 AgentEvent 的子类型，
        // 捕获取宽后按调用点要求的具体类型断言，靠 AgentEvent 捕获会漏掉生命周期与会话事件。
        ArgumentCaptor<Event> captor = ArgumentCaptor.forClass(Event.class);
        verify(publisher).publish(eq(ROOT_SESSION_ID), captor.capture());
        Event value = captor.getValue();
        org.junit.jupiter.api.Assertions.assertTrue(type.isInstance(value),
                "投递的事件类型应为 " + type.getSimpleName() + "，实际 " + value.getClass().getSimpleName());
        return (ArgumentCaptor<T>) (ArgumentCaptor<?>) captor;
    }
}
