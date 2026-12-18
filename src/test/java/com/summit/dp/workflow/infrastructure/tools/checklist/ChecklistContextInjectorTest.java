package com.summit.dp.workflow.infrastructure.tools.checklist;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.Message;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.dp.checklist.application.ChecklistService;
import com.summit.dp.checklist.application.ChecklistVO;
import com.summit.dp.execution.ExecutionAttributes;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class ChecklistContextInjectorTest {

    private static final long SESSION = 9501L;

    @Test
    void updateNoticeIncludesFocusStepsWithoutDumpingAllSteps() {
        ChecklistService service = mock(ChecklistService.class);
        ChecklistVO snapshot = snapshot(10L, 1L, List.of(
                step(1, 1001L, "COMPLETED", "已完成步骤"),
                step(2, 1002L, "IN_PROGRESS", "正在重构注入器并确保压缩边界兼容以及验证长步骤摘要在通知里会被准确截断成一段简洁短文本，不会重复计费"),
                step(3, 1003L, "PENDING", "补齐单测"),
                step(4, 1004L, "PENDING", "不应该出现在焦点里的更晚步骤")));
        when(service.findActive(SESSION)).thenReturn(Optional.of(snapshot));

        ChecklistContextInjector injector = new ChecklistContextInjector(service);
        Execution execution = newExecution();
        LoopContext context = capturingContext(execution);

        injector.injectIfNeeded(context, execution);

        assertEquals(1, execution.getMessages().size());
        String text = execution.getMessages().getFirst().text();
        assertTrue(text.contains("stepId 1002"));
        assertTrue(text.contains("stepId 1003"));
        assertFalse(text.contains("stepId 1001"));
        assertFalse(text.contains("stepId 1004"));
        assertTrue(text.contains("…"));
        assertTrue(text.contains("continueNextStep=true"));
    }

    @Test
    void staleNudgeFiresAfterIntervalAndResetsCooldown() {
        ChecklistService service = mock(ChecklistService.class);
        ChecklistVO snapshot = snapshot(20L, 2L, List.of(
                step(1, 2001L, "IN_PROGRESS", "分析根因"),
                step(2, 2002L, "PENDING", "验证修复")));
        when(service.findActive(SESSION)).thenReturn(Optional.of(snapshot));

        ChecklistContextInjector injector = new ChecklistContextInjector(service);
        Execution execution = newExecution();
        LoopContext context = capturingContext(execution);

        // 第 1 次注入更新通知，之后 STALE_NUDGE_INTERVAL - 1 轮不刷屏
        injector.injectIfNeeded(context, execution);
        assertEquals(1, execution.getMessages().size());
        for (int i = 1; i < ChecklistContextInjector.STALE_NUDGE_INTERVAL; i++) {
            injector.injectIfNeeded(context, execution);
            assertEquals(1, execution.getMessages().size());
        }

        // 达到阈值触发静默提醒并带焦点 stepId
        injector.injectIfNeeded(context, execution);
        assertEquals(2, execution.getMessages().size());
        String nudge = execution.getMessages().getLast().text();
        assertTrue(nudge.contains("已连续 " + ChecklistContextInjector.STALE_NUDGE_INTERVAL + " 轮未更新"));
        assertTrue(nudge.contains("stepId 2001"));
        assertTrue(nudge.contains("stepId 2002"));
        assertEquals(0, execution.getAgentRequest().runtimeParametersOrDefault()
                .getAttributes().get(ChecklistContextInjector.IDLE_ROUNDS));

        // 冷却后下一轮不再重复提醒
        injector.injectIfNeeded(context, execution);
        assertEquals(2, execution.getMessages().size());
        assertEquals(1, execution.getAgentRequest().runtimeParametersOrDefault()
                .getAttributes().get(ChecklistContextInjector.IDLE_ROUNDS));
    }

    @Test
    void progressVersionChangeAndChecklistCompletionResetIdleState() {
        ChecklistService service = mock(ChecklistService.class);
        ChecklistVO v1 = snapshot(30L, 1L, List.of(step(1, 3001L, "PENDING", "第一步")));
        ChecklistVO v2 = snapshot(30L, 2L, List.of(step(1, 3001L, "IN_PROGRESS", "第一步")));
        ChecklistContextInjector injector = new ChecklistContextInjector(service);
        Execution execution = newExecution();
        LoopContext context = capturingContext(execution);

        when(service.findActive(SESSION)).thenReturn(Optional.of(v1));
        injector.injectIfNeeded(context, execution);
        injector.injectIfNeeded(context, execution);
        assertEquals(1, execution.getAgentRequest().runtimeParametersOrDefault()
                .getAttributes().get(ChecklistContextInjector.IDLE_ROUNDS));

        when(service.findActive(SESSION)).thenReturn(Optional.of(v2));
        injector.injectIfNeeded(context, execution);
        assertEquals(0, execution.getAgentRequest().runtimeParametersOrDefault()
                .getAttributes().get(ChecklistContextInjector.IDLE_ROUNDS));
        assertEquals("30:2", execution.getAgentRequest().runtimeParametersOrDefault()
                .getAttributes().get(ChecklistContextInjector.IDLE_KEY));

        when(service.findActive(SESSION)).thenReturn(Optional.empty());
        injector.injectIfNeeded(context, execution);
        Map<String, Object> attrs = execution.getAgentRequest().runtimeParametersOrDefault().getAttributes();
        assertFalse(attrs.containsKey(ChecklistContextInjector.IDLE_KEY));
        assertFalse(attrs.containsKey(ChecklistContextInjector.IDLE_ROUNDS));
    }

    private static Execution newExecution() {
        return Execution.builder()
                .id("1001")
                .messages(new ArrayList<>())
                .agentRequest(AgentRequest.builder()
                        .runtimeParameters(AgentRuntimeParameters.builder()
                                .attributes(Map.of(ExecutionAttributes.SESSION_ID, String.valueOf(SESSION)))
                                .build())
                        .build())
                .build();
    }

    private static LoopContext capturingContext(Execution execution) {
        LoopContext context = mock(LoopContext.class);
        doAnswer(invocation -> {
            List<Message> messages = invocation.getArgument(0);
            execution.getMessages().addAll(messages);
            return null;
        }).when(context).appendMessage(anyList());
        return context;
    }

    private static ChecklistVO snapshot(long id, long version, List<ChecklistVO.StepVO> steps) {
        return ChecklistVO.builder()
                .checklistId(id)
                .sessionId(SESSION)
                .title("执行清单")
                .status("ACTIVE")
                .progressVersion(version)
                .steps(steps)
                .build();
    }

    private static ChecklistVO.StepVO step(int seq, long stepId, String status, String content) {
        return ChecklistVO.StepVO.builder()
                .seq(seq)
                .stepId(stepId)
                .status(status)
                .content(content)
                .build();
    }
}
