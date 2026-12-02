package com.summit.dp.workflow.infrastructure.memory;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.agent.ToolSpec;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.ExecutionControlSignal;
import com.summit.core.runtime.loop.InterceptorResult;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopMessages;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.execution.ExecutionEventMetadata;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.user_configs.domain.model.BypassFeature;
import com.summit.dp.workflow.application.turn.TurnBodyAnchorRecorder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WikiUpdateReminderInterceptorTest {

    private CompactModelClient compactClient;
    private MemorySettings settings;
    private SessionRepository sessionRepository;
    private TurnBodyAnchorRecorder bodyAnchorRecorder;
    private WikiUpdateReminderInterceptor interceptor;

    @BeforeEach
    void setUp() {
        compactClient = mock(CompactModelClient.class);
        when(compactClient.isActive(BypassFeature.MEMORY_DISTILL)).thenReturn(true);
        settings = new MemorySettings();
        settings.getDistill().setMinToolCalls(20);
        sessionRepository = mock(SessionRepository.class);
        when(sessionRepository.findById(1L))
                .thenReturn(Optional.of(Session.builder().id(1L).rootSessionId(Session.ROOT_SESSION_ID).build()));
        bodyAnchorRecorder = mock(TurnBodyAnchorRecorder.class);
        interceptor = new WikiUpdateReminderInterceptor(compactClient, settings, sessionRepository, bodyAnchorRecorder,
                Optional::empty);
    }

    @Test
    void triggersAtThresholdMatchingDistillationGate() {
        List<Message> belowThresholdAppended = new ArrayList<>();
        Execution at19 = execution(rootAttributes(1L, 2L), List.of(ToolCatalog.WRITE_WIKI), List.of(),
                toolTurn(19, false));
        assertSame(InterceptorResult.NONE, interceptor.onBeforeComplete(context(at19, belowThresholdAppended, null)));
        assertTrue(belowThresholdAppended.isEmpty());

        // 阈值 20 与沉淀门禁同口径：恰好 20 次要提醒。
        List<Message> overAppended = new ArrayList<>();
        Execution at20 = execution(rootAttributes(1L, 2L), List.of(ToolCatalog.WRITE_WIKI), List.of(),
                toolTurn(20, false));
        InterceptorResult triggered = interceptor.onBeforeComplete(context(at20, overAppended, null));
        assertFalse(triggered.next());
        assertTrue(triggered.loopResult().shouldContinue());
        assertEquals(1, overAppended.size());
        UserMessageEntity reminder = assertInstanceOf(UserMessageEntity.class, overAppended.getFirst());
        assertTrue(reminder.hasCompactionMarker());
        assertTrue(reminder.text().contains("write_wiki"));
        // 低水位目标随配置算出（默认上限 3000 → 2250），文案里不再硬编码比例。
        assertTrue(reminder.text().contains("2250 token 以内（低水位目标）"), reminder.text());
        assertTrue(reminder.text().contains(WikiUpdateReminderInterceptor.REMINDER_MARKER));

        // 同一轮再次收尾时已有提醒标记，不再重复提醒。
        List<Message> secondAppended = new ArrayList<>();
        assertSame(InterceptorResult.NONE, interceptor.onBeforeComplete(context(at20, secondAppended, null)));
        assertTrue(secondAppended.isEmpty());

        // 提醒续跑的回复不得抢正文位：注入那一刻必须锁定正文锚点，且重复收尾不再锁第二次。
        verify(bodyAnchorRecorder).lock(any());
    }

    @Test
    void skipsWhenDisabledOrSubSessionOrMissingWorkspaceOrPermissionOrCancelledOrAlreadyWroteWiki() {
        // 已调用过 write_wiki / edit_wiki
        Execution wroteWiki = execution(rootAttributes(1L, 2L), List.of(ToolCatalog.WRITE_WIKI), List.of(),
                toolTurn(21, true));
        assertSame(InterceptorResult.NONE, interceptor.onBeforeComplete(context(wroteWiki, new ArrayList<>(), null)));

        // 只有 edit_wiki 权限时同样要提醒，本轮用过它也视为已写
        Execution onlyEditTool = execution(rootAttributes(1L, 2L), List.of(ToolCatalog.EDIT_WIKI), List.of(),
                toolTurn(20, false));
        List<Message> editPermissionAppended = new ArrayList<>();
        InterceptorResult editTriggered = interceptor.onBeforeComplete(
                context(onlyEditTool, editPermissionAppended, null));
        assertFalse(editTriggered.next());
        assertTrue(editTriggered.loopResult().shouldContinue());
        assertEquals(1, editPermissionAppended.size());

        Execution alreadyEdited = execution(rootAttributes(1L, 2L), List.of(ToolCatalog.EDIT_WIKI), List.of(),
                toolTurn(21, true));
        assertSame(InterceptorResult.NONE, interceptor.onBeforeComplete(context(alreadyEdited, new ArrayList<>(), null)));

        // 子会话（rootSessionId != sessionId）
        Map<String, Object> subAttrs = new HashMap<>(rootAttributes(2L, 2L));
        subAttrs.put(ExecutionAttributes.ROOT_SESSION_ID, "1");
        Execution subSession = execution(subAttrs, List.of(ToolCatalog.WRITE_WIKI), List.of(), toolTurn(21, false));
        assertSame(InterceptorResult.NONE, interceptor.onBeforeComplete(context(subSession, new ArrayList<>(), null)));

        // 未绑定工作区
        Execution noWorkspace = execution(rootAttributes(1L, null), List.of(ToolCatalog.WRITE_WIKI), List.of(),
                toolTurn(21, false));
        assertSame(InterceptorResult.NONE, interceptor.onBeforeComplete(context(noWorkspace, new ArrayList<>(), null)));

        // 无 write_wiki 权限或被禁用
        Execution noTool = execution(rootAttributes(1L, 2L), List.of(ToolCatalog.READ_FILE), List.of(),
                toolTurn(21, false));
        assertSame(InterceptorResult.NONE, interceptor.onBeforeComplete(context(noTool, new ArrayList<>(), null)));

        Execution forbiddenTool = execution(rootAttributes(1L, 2L), List.of(ToolCatalog.WRITE_WIKI),
                List.of(ToolCatalog.WRITE_WIKI), toolTurn(21, false));
        assertSame(InterceptorResult.NONE, interceptor.onBeforeComplete(context(forbiddenTool, new ArrayList<>(), null)));

        // 用户已请求取消
        ExecutionControlSignal cancel = mock(ExecutionControlSignal.class);
        when(cancel.isCancelRequired()).thenReturn(true);
        Execution cancelled = execution(rootAttributes(1L, 2L), List.of(ToolCatalog.WRITE_WIKI), List.of(),
                toolTurn(21, false));
        assertSame(InterceptorResult.NONE, interceptor.onBeforeComplete(context(cancelled, new ArrayList<>(), cancel)));

        // autoMemoryDistill 关闭
        when(compactClient.isActive(BypassFeature.MEMORY_DISTILL)).thenReturn(false);
        Execution disabled = execution(rootAttributes(1L, 2L), List.of(ToolCatalog.WRITE_WIKI), List.of(),
                toolTurn(21, false));
        assertSame(InterceptorResult.NONE, interceptor.onBeforeComplete(context(disabled, new ArrayList<>(), null)));
    }

    @Test
    void skipsAllFormsOfSubSessionsWithoutReminding() {
        // 1. 携带 ROOT_EXECUTION_ID 的委派子执行（即便未写 ROOT_SESSION_ID），零 IO 直接跳过
        Map<String, Object> rootExecAttrs = new HashMap<>(rootAttributes(2L, 2L));
        rootExecAttrs.put(ExecutionAttributes.ROOT_EXECUTION_ID, "8888");
        Execution byRootExec = execution(rootExecAttrs, List.of(ToolCatalog.WRITE_WIKI), List.of(), toolTurn(21, false));
        assertSame(InterceptorResult.NONE, interceptor.onBeforeComplete(context(byRootExec, new ArrayList<>(), null)));

        // 2. 属性携带 ROOT_SESSION_ID != SESSION_ID
        Map<String, Object> rootSessionAttrs = new HashMap<>(rootAttributes(2L, 2L));
        rootSessionAttrs.put(ExecutionAttributes.ROOT_SESSION_ID, "1");
        Execution byRootSessionAttr = execution(rootSessionAttrs, List.of(ToolCatalog.WRITE_WIKI), List.of(),
                toolTurn(21, false));
        assertSame(InterceptorResult.NONE,
                interceptor.onBeforeComplete(context(byRootSessionAttr, new ArrayList<>(), null)));

        // 3. eventMetaData 携带 rootSessionId != sessionId
        AgentRequest metaRequest = AgentRequest.builder()
                .toolSpec(ToolSpec.builder().toolList(List.of(ToolCatalog.WRITE_WIKI)).build())
                .runtimeParameters(AgentRuntimeParameters.builder()
                        .attributes(rootAttributes(2L, 2L))
                        .eventMetaData(ExecutionEventMetadata.of(1L, 2L, null, null, 1L))
                        .build())
                .build();
        Execution byEventMeta = Execution.builder().id("9002").agentRequest(metaRequest)
                .messages(new ArrayList<>(toolTurn(21, false))).build();
        assertSame(InterceptorResult.NONE, interceptor.onBeforeComplete(context(byEventMeta, new ArrayList<>(), null)));
        verifyNoInteractions(sessionRepository);

        // 4. 属性和元数据都没有根归属（如直连或恢复的子会话），通过 SessionRepository#isSubSession() 兜底拦截
        when(sessionRepository.findById(2L))
                .thenReturn(Optional.of(Session.builder().id(2L).rootSessionId(1L).build()));
        Execution bySessionRepo = execution(rootAttributes(2L, 2L), List.of(ToolCatalog.WRITE_WIKI), List.of(),
                toolTurn(21, false));
        assertSame(InterceptorResult.NONE, interceptor.onBeforeComplete(context(bySessionRepo, new ArrayList<>(), null)));
    }

    private Map<String, Object> rootAttributes(Long sessionId, Long workspaceId) {
        Map<String, Object> attrs = new HashMap<>();
        if (sessionId != null) {
            attrs.put(ExecutionAttributes.SESSION_ID, String.valueOf(sessionId));
        }
        if (workspaceId != null) {
            attrs.put(ExecutionAttributes.WORKSPACE_ID, String.valueOf(workspaceId));
        }
        return attrs;
    }

    private List<Message> toolTurn(int count, boolean includeWriteWiki) {
        List<ToolCallRequest> calls = new ArrayList<>(IntStream.range(0, count)
                .mapToObj(i -> new ToolCallRequest("c" + i, ToolCatalog.READ_FILE, i, "{}"))
                .toList());
        if (includeWriteWiki && !calls.isEmpty()) {
            calls.set(0, new ToolCallRequest("cw", ToolCatalog.WRITE_WIKI, 0, "{}"));
        }
        List<Message> msgs = new ArrayList<>();
        msgs.add(UserMessageEntity.from("请重构该模块"));
        msgs.add(AiMessageEntity.builder().text("").toolCalls(calls).build());
        msgs.add(AiMessageEntity.builder().text("完成").toolCalls(List.of()).build());
        return msgs;
    }

    private Execution execution(Map<String, Object> attrs,
                                List<String> toolList,
                                List<String> forbiddenTools,
                                List<Message> messages) {
        AgentRequest request = AgentRequest.builder()
                .toolSpec(ToolSpec.builder().toolList(toolList).forbiddenTools(forbiddenTools).build())
                .runtimeParameters(AgentRuntimeParameters.builder().attributes(attrs).build())
                .build();
        return Execution.builder().id("9001").agentRequest(request).messages(new ArrayList<>(messages)).build();
    }

    private LoopContext context(Execution execution, List<Message> appended, ExecutionControlSignal signal) {
        LoopMessages messages = LoopMessages.builder().execution(execution).build();
        return LoopContext.withCompactionCounter(messages, signal, () -> 0, null, added -> {
            appended.addAll(added);
            execution.getMessages().addAll(added);
        });
    }
}
