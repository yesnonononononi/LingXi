package com.summit.lx.workflow.infrastructure.tools.checklist;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.Message;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.lx.checklist.application.ChecklistService;
import com.summit.lx.checklist.application.ChecklistVO;
import com.summit.lx.execution.ExecutionAttributes;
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
        assertTrue(text.contains("Currently in progress: stepId 1002"));
        assertTrue(text.contains("Next pending: stepId 1003"));
        assertFalse(text.contains("stepId 1001"));
        assertFalse(text.contains("stepId 1004"));
        assertTrue(text.contains("…"));
        assertTrue(text.contains("continueNextStep=true"));
    }

    @Test
    void focusStepsFollowDomainContinuationOrderAndSurfaceParallelInProgress() {
        ChecklistService service = mock(ChecklistService.class);
        ChecklistContextInjector injector = new ChecklistContextInjector(service);
        Execution execution = newExecution();
        LoopContext context = capturingContext(execution);

        // 乱序推进且后方仍有待处理步骤：下一待处理必须指向进行中之后的步骤，而不是更早的 PENDING
        ChecklistVO withFollowing = snapshot(11L, 0L, List.of(
                step(1, 1101L, "PENDING", "稍后补做的第一步"),
                step(2, 1102L, "IN_PROGRESS", "当前正在处理的第二步"),
                step(3, 1103L, "IN_PROGRESS", "并行处理的第三步"),
                step(4, 1104L, "PENDING", "顺序后续第四步")));
        when(service.findActive(SESSION)).thenReturn(Optional.of(withFollowing));

        injector.injectIfNeeded(context, execution);
        String firstNotice = execution.getMessages().getLast().text();
        assertTrue(firstNotice.contains("Currently in progress: stepId 1102"));
        assertTrue(firstNotice.contains("1 more in-progress step(s)"));
        assertTrue(firstNotice.contains("Next pending: stepId 1104"));
        assertFalse(firstNotice.contains("stepId 1101"));
        assertTrue(firstNotice.contains("continueNextStep=true"));

        // 进行中之后已无待处理步骤，仅前方留有 PENDING：标注其余待处理，且不再误导使用 continueNextStep=true
        ChecklistVO onlyEarlierPending = snapshot(11L, 1L, List.of(
                step(1, 1101L, "PENDING", "稍后补做的第一步"),
                step(2, 1102L, "IN_PROGRESS", "当前正在处理的第二步"),
                step(3, 1103L, "COMPLETED", "已完成第三步")));
        when(service.findActive(SESSION)).thenReturn(Optional.of(onlyEarlierPending));

        injector.injectIfNeeded(context, execution);
        String secondNotice = execution.getMessages().getLast().text();
        assertTrue(secondNotice.contains("Currently in progress: stepId 1102"));
        assertTrue(secondNotice.contains("Remaining pending: stepId 1101"));
        assertFalse(secondNotice.contains("Next pending:"));
        assertFalse(secondNotice.contains("continueNextStep=true"));
    }

    @Test
    void previewCollapsesNewlinesAndPreservesSurrogatePairs() {
        ChecklistService service = mock(ChecklistService.class);
        // 39 个普通字符 + 1 个占 2 个 UTF-16 char 的 emoji，截断上限 40 恰好落在代理对中间
        String contentWithBoundaryEmoji = "a".repeat(39) + "\uD83D\uDE80" + "\n第二行内容";
        ChecklistVO snapshot = snapshot(12L, 0L, List.of(
                step(1, 1201L, "IN_PROGRESS", contentWithBoundaryEmoji)));
        when(service.findActive(SESSION)).thenReturn(Optional.of(snapshot));

        ChecklistContextInjector injector = new ChecklistContextInjector(service);
        Execution execution = newExecution();
        LoopContext context = capturingContext(execution);

        injector.injectIfNeeded(context, execution);

        String text = execution.getMessages().getFirst().text();
        String focusLine = text.lines()
                .filter(line -> line.startsWith("Currently in progress:"))
                .findFirst()
                .orElseThrow();
        assertFalse(focusLine.contains("第二行内容"));
        assertTrue(focusLine.endsWith("a".repeat(39) + "…"));
        for (int i = 0; i < focusLine.length(); i++) {
            assertFalse(Character.isSurrogate(focusLine.charAt(i)), "截断不应残留孤立代理字符");
        }
    }

    @Test
    void staleNudgeFollowsBackoffScheduleWithAccurateCountsAndCap() {
        ChecklistService service = mock(ChecklistService.class);
        ChecklistVO snapshot = snapshot(20L, 2L, List.of(
                step(1, 2001L, "IN_PROGRESS", "分析根因"),
                step(2, 2002L, "PENDING", "验证修复")));
        when(service.findActive(SESSION)).thenReturn(Optional.of(snapshot));

        ChecklistContextInjector injector = new ChecklistContextInjector(service);
        Execution execution = newExecution();
        LoopContext context = capturingContext(execution);

        // 第 1 次注入更新通知
        injector.injectIfNeeded(context, execution);
        assertEquals(1, execution.getMessages().size());

        int expectedMessages = 1;
        int maxSimulatedRounds = ChecklistContextInjector.STALE_NUDGE_ROUNDS.getLast() + 6;
        for (int round = 1; round <= maxSimulatedRounds; round++) {
            injector.injectIfNeeded(context, execution);
            assertEquals(round, execution.getAgentRequest().runtimeParametersOrDefault()
                    .getAttributes().get(ChecklistContextInjector.IDLE_ROUNDS));
            if (ChecklistContextInjector.STALE_NUDGE_ROUNDS.contains(round)) {
                expectedMessages++;
                assertEquals(expectedMessages, execution.getMessages().size());
                String nudge = execution.getMessages().getLast().text();
                assertTrue(nudge.contains("has not been updated for " + round + " consecutive turns"));
                assertTrue(nudge.contains("stepId 2001"));
                assertTrue(nudge.contains("stepId 2002"));
            } else {
                assertEquals(expectedMessages, execution.getMessages().size());
            }
        }
        assertEquals(1 + ChecklistContextInjector.STALE_NUDGE_ROUNDS.size(), execution.getMessages().size());
    }

    @Test
    void focusChangeWithoutVersionBumpCompactionAndCompletionResetIdleState() {
        ChecklistService service = mock(ChecklistService.class);
        // 真实领域规则：PENDING -> IN_PROGRESS 不递增 progressVersion
        ChecklistVO pending = snapshot(30L, 1L, List.of(step(1, 3001L, "PENDING", "第一步")));
        ChecklistVO inProgress = snapshot(30L, 1L, List.of(step(1, 3001L, "IN_PROGRESS", "第一步")));
        ChecklistContextInjector injector = new ChecklistContextInjector(service);
        Execution execution = newExecution();
        LoopContext context = capturingContext(execution);

        when(service.findActive(SESSION)).thenReturn(Optional.of(pending));
        injector.injectIfNeeded(context, execution);
        injector.injectIfNeeded(context, execution);
        assertEquals(1, execution.getAgentRequest().runtimeParametersOrDefault()
                .getAttributes().get(ChecklistContextInjector.IDLE_ROUNDS));

        // 即使 progressVersion 未变，焦点状态切换也会触发新通知并重置静默轮次
        when(service.findActive(SESSION)).thenReturn(Optional.of(inProgress));
        injector.injectIfNeeded(context, execution);
        assertEquals(0, execution.getAgentRequest().runtimeParametersOrDefault()
                .getAttributes().get(ChecklistContextInjector.IDLE_ROUNDS));

        // 累积一轮后模拟压缩清空历史消息：补回通知同时归零计数
        injector.injectIfNeeded(context, execution);
        assertEquals(1, execution.getAgentRequest().runtimeParametersOrDefault()
                .getAttributes().get(ChecklistContextInjector.IDLE_ROUNDS));
        execution.getMessages().clear();
        injector.injectIfNeeded(context, execution);
        assertEquals(1, execution.getMessages().size());
        assertEquals(0, execution.getAgentRequest().runtimeParametersOrDefault()
                .getAttributes().get(ChecklistContextInjector.IDLE_ROUNDS));

        // 清单结束后清理属性
        when(service.findActive(SESSION)).thenReturn(Optional.empty());
        injector.injectIfNeeded(context, execution);
        Map<String, Object> attrs = execution.getAgentRequest().runtimeParametersOrDefault().getAttributes();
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
