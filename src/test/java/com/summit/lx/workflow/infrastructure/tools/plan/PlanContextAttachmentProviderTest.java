package com.summit.lx.workflow.infrastructure.tools.plan;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallOutcome;
import com.summit.lx.toolcall.domain.model.ToolCallType;
import com.summit.lx.toolcall.domain.repo.ToolCallRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** {@link PlanContextAttachmentProvider} 在压缩附件中保留拍板结论的定向单测。 */
class PlanContextAttachmentProviderTest {

    private final ToolCallConverter converter = new ToolCallConverter(new ObjectMapper());
    private final ToolCallRepository repository = mock(ToolCallRepository.class);
    private final PlanContextAttachmentProvider provider = new PlanContextAttachmentProvider(repository, converter);

    @Test
    void appendsDecisionConclusionsInDecisionOrderAndKeepsLegacyFormatWhenAbsent() {
        String legacyContent = converter.planContent(new ToolCallConverter.PlanContent(
                "旧计划", null, "旧正文", List.of()));
        String richContent = converter.planContent(new ToolCallConverter.PlanContent(
                "新计划", "一句话", "新正文",
                List.of(
                        new ToolCallConverter.PlanDecision("second", "第二问？", List.of("乙")),
                        new ToolCallConverter.PlanDecision("first", "第一问？", List.of("甲")))));
        String richOutput = converter.decisionOutcome(new ToolCallConverter.DecisionOutcomePayload(
                ToolCallOutcome.APPROVED, "", Map.of("first", "甲", "second", "乙"), true));

        when(repository.listByExecutionId(100L)).thenReturn(List.of(
                ToolCall.builder().id("p1").type(ToolCallType.PROMISE).content(legacyContent).build()));
        assertEquals("# 旧计划\n旧正文", provider.attachment(100L).orElseThrow());

        when(repository.listByExecutionId(101L)).thenReturn(List.of(
                ToolCall.builder().id("p2").type(ToolCallType.PROMISE)
                        .content(richContent).rawOutput(richOutput).build()));
        assertEquals("# 新计划\n新正文\n\n## 已拍板结论\n- 第二问？ → 乙\n- 第一问？ → 甲",
                provider.attachment(101L).orElseThrow());

        String rejectedOutput = converter.decisionOutcome(new ToolCallConverter.DecisionOutcomePayload(
                ToolCallOutcome.REJECTED, "重画架构", Map.of("first", "甲"), false));
        when(repository.listByExecutionId(102L)).thenReturn(List.of(
                ToolCall.builder().id("p3").type(ToolCallType.PROMISE)
                        .content(richContent).rawOutput(rejectedOutput).build()));
        assertEquals("# 新计划\n新正文", provider.attachment(102L).orElseThrow(),
                "拒绝态里用户勾选的选项只是参考意见，不当作已拍板结论");
    }
}
