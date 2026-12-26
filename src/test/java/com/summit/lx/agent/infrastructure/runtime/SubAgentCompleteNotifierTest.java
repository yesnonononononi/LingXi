package com.summit.lx.agent.infrastructure.runtime;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.agent.ExecutionState;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.lx.email.application.command.MailRecipient;
import com.summit.lx.email.application.command.MailSendContext;
import com.summit.lx.email.application.service.EmailService;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.workflow.application.input.CommanderMailWakeService;
import com.summit.lx.workflow.application.input.InputWakeupService;
import com.summit.lx.workflow.infrastructure.lifecycle.SubAgentChangeDigest;
import com.summit.lx.workflow.infrastructure.lifecycle.SubAgentCompleteNotifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class SubAgentCompleteNotifierTest {

    /** 内置默认智能体：未指定执行体的会话由它承载。 */
    private static final long DEFAULT_AGENT_ID = 1L;

    private final ExecutionRepository executions = mock(ExecutionRepository.class);
    private final EmailService emails = mock(EmailService.class);
    private final ObjectProvider<ExecutionRepository> provider = mock(ObjectProvider.class);
    private final SubAgentChangeDigest changeDigest = mock(SubAgentChangeDigest.class);
    private final CommanderMailWakeService wakeService = new CommanderMailWakeService(
            provider, mock(InputWakeupService.class),
            mock(com.summit.lx.execution.domain.repository.ExecutionRepository.class),
            mock(SessionRepository.class), mock(TeamService.class));

    private SubAgentCompleteNotifier createNotifier() {
        return new SubAgentCompleteNotifier(emails, changeDigest, wakeService);
    }

    @Test
    void usesBusinessAgentAndRootSessionWithExecutionScopedKey() {
        when(provider.getObject()).thenReturn(executions);
        when(executions.findById("900")).thenReturn(Optional.of(root()));
        SubAgentCompleteNotifier notifier = createNotifier();
        notifier.notifyCommander(child("1234", ExecutionState.COMPLETED));
        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(emails).sendMailOnce(eq(new MailRecipient(800L, 7L)), content.capture(), eq(new MailSendContext(800L, 8L, 555L, 2L)),
                eq("sub-agent-finished:1234:7"));
        assertTrue(content.getValue().contains("成员 @8 的子任务已完成"));
        assertTrue(content.getValue().contains("子会话：555"));
        assertTrue(content.getValue().contains("执行：1234"));
        notifier.notifyCommander(child("1235", ExecutionState.COMPLETED));
        verify(emails).sendMailOnce(eq(new MailRecipient(800L, 7L)), any(), eq(new MailSendContext(800L, 8L, 555L, 2L)),
                eq("sub-agent-finished:1235:7"));
    }

    @Test
    void reportsFailureAndCancellationWithoutClaimingSuccess() {
        when(provider.getObject()).thenReturn(executions);
        when(executions.findById("900")).thenReturn(Optional.of(root()));
        SubAgentCompleteNotifier notifier = createNotifier();
        notifier.notifyCommander(child("1234", ExecutionState.FAILED));
        notifier.notifyCommander(child("1235", ExecutionState.CANCELLED));
        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(emails).sendMailOnce(eq(new MailRecipient(800L, 7L)), content.capture(), any(), eq("sub-agent-finished:1234:7"));
        assertTrue(content.getValue().contains("执行失败"));
        verify(emails).sendMailOnce(eq(new MailRecipient(800L, 7L)), content.capture(), any(), eq("sub-agent-finished:1235:7"));
        assertTrue(content.getValue().contains("已取消"));
    }

    @Test
    void failedNoticeContainsExceptionMessageAndAsksCommanderToAct() {
        when(provider.getObject()).thenReturn(executions);
        when(executions.findById("900")).thenReturn(Optional.of(root()));
        SubAgentCompleteNotifier notifier = createNotifier();
        IllegalStateException failure = new IllegalStateException("HTTP 429: retry quota exhausted");
        Execution failed = child("1234", ExecutionState.RUNNING);
        failed.fail(failure.getMessage());

        notifier.notifyCommander(failed);

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(emails).sendMailOnce(eq(new MailRecipient(800L, 7L)), content.capture(), eq(new MailSendContext(800L, 8L, 555L, 2L)),
                eq("sub-agent-finished:1234:7"));
        assertTrue(content.getValue().contains("异常信息：" + failure.getMessage()));
        assertTrue(content.getValue().contains("请立即评估失败影响"));
        assertTrue(content.getValue().contains("修复、补做或重新委派"));
    }

    @Test
    void failedNoticeWithNoExceptionMessageExplainsMissingDetail() {
        when(provider.getObject()).thenReturn(executions);
        when(executions.findById("900")).thenReturn(Optional.of(root()));
        SubAgentCompleteNotifier notifier = createNotifier();
        Execution failed = child("1234", ExecutionState.RUNNING);
        failed.fail(new IllegalStateException().getMessage());

        notifier.notifyCommander(failed);

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(emails).sendMailOnce(eq(new MailRecipient(800L, 7L)), content.capture(), any(), eq("sub-agent-finished:1234:7"));
        assertTrue(content.getValue().contains("异常信息：异常未提供详细信息"));
    }

    @Test
    void suspensionCannotSendTerminalNotice() {
        SubAgentCompleteNotifier notifier = createNotifier();
        assertThrows(ClientException.class, () -> notifier.notifyCommander(child("1234", ExecutionState.SUSPENDED)));
        verify(emails, never()).sendMailOnce(any(), any(), any(), any());
        verify(provider, never()).getObject();
    }

    @ParameterizedTest
    @EnumSource(value = ExecutionState.class, names = {"COMPLETED", "FAILED", "CANCELLED"})
    void terminalNoticeForwardsFinalTextWithoutThinking(ExecutionState state) {
        when(provider.getObject()).thenReturn(executions);
        when(executions.findById("900")).thenReturn(Optional.of(root()));
        Execution finished = child("1234", state);
        String finalText = "验收通过。\n报告：.lingxi/qa-report.md\n" + "验证记录与产物路径。".repeat(600);
        finished.setAiMessage(AiMessageEntity.builder().text(finalText).thinking("内部思考内容").build());

        createNotifier().notifyCommander(finished);

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(emails).sendMailOnce(eq(new MailRecipient(800L, 7L)), content.capture(), eq(new MailSendContext(800L, 8L, 555L, 2L)),
                eq("sub-agent-finished:1234:7"));
        assertTrue(content.getValue().startsWith("【系统自动通知】"));
        assertTrue(content.getValue().endsWith("子 Agent 最终答复（系统转交原文）：\n" + finalText));
        assertFalse(content.getValue().contains("内部思考内容"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  \n\t"})
    void missingFinalTextIsExplicit(String text) {
        when(provider.getObject()).thenReturn(executions);
        when(executions.findById("900")).thenReturn(Optional.of(root()));
        Execution finished = child("1234", ExecutionState.COMPLETED);
        finished.setAiMessage(AiMessageEntity.builder().text(text).thinking("只有思考").build());

        createNotifier().notifyCommander(finished);

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(emails).sendMailOnce(eq(new MailRecipient(800L, 7L)), content.capture(), any(), any());
        assertTrue(content.getValue().endsWith("本次执行未产生最终答复。"));
        assertFalse(content.getValue().contains("只有思考"));
    }

    @Test
    void absentAssistantMessageIsExplicit() {
        when(provider.getObject()).thenReturn(executions);
        when(executions.findById("900")).thenReturn(Optional.of(root()));

        createNotifier().notifyCommander(child("1234", ExecutionState.CANCELLED));

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(emails).sendMailOnce(eq(new MailRecipient(800L, 7L)), content.capture(), any(), any());
        assertTrue(content.getValue().endsWith("本次执行未产生最终答复。"));
    }

    @ParameterizedTest
    @EnumSource(value = ExecutionState.class, names = {"FAILED", "CANCELLED"})
    void toolRoundTextIsNotForwardedAsFinalAnswer(ExecutionState state) {
        when(provider.getObject()).thenReturn(executions);
        when(executions.findById("900")).thenReturn(Optional.of(root()));
        Execution finished = child("1234", state);
        finished.setAiMessage(AiMessageEntity.builder().text("我先运行验收")
                .toolCalls(List.of(ToolCallRequest.builder().id("tool-1").name("验收工具").build())).build());

        createNotifier().notifyCommander(finished);

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(emails).sendMailOnce(eq(new MailRecipient(800L, 7L)), content.capture(), any(), any());
        assertTrue(content.getValue().endsWith("本次执行未产生最终答复。"));
        assertFalse(content.getValue().contains("我先运行验收"));
    }

    @Test
    void soloRootReceivesSoloChildTerminalNotice() {
        when(provider.getObject()).thenReturn(executions);
        when(executions.findById("900")).thenReturn(Optional.of(soloRoot()));
        SubAgentCompleteNotifier notifier = createNotifier();

        notifier.notifyCommander(soloChild("1234", ExecutionState.COMPLETED));

        verify(emails).sendMailOnce(eq(new MailRecipient(800L, DEFAULT_AGENT_ID)), any(),
                eq(new MailSendContext(800L, 8L, 555L, null)), eq("sub-agent-finished:1234:" + DEFAULT_AGENT_ID));

        notifier.notifyAbandoned(900L, 555L);

        verify(emails).sendMailOnce(eq(new MailRecipient(800L, DEFAULT_AGENT_ID)),
                eq("子会话 555 未能建立执行，请检查受理失败原因。"),
                eq(new MailSendContext(800L, DEFAULT_AGENT_ID, 800L, null)),
                eq("sub-agent-abandoned:900:555"));
    }

    @Test
    void teamRootWithoutCommanderStillFails() {
        when(provider.getObject()).thenReturn(executions);
        Execution brokenTeamRoot = Execution.builder().id("900").agentId("")
                .agentRequest(AgentRequest.builder().runtimeParameters(AgentRuntimeParameters.builder()
                        .attributes(Map.of(ExecutionAttributes.SESSION_ID, "800", ExecutionAttributes.TEAM_ID, "2"))
                        .build()).build()).build();
        when(executions.findById("900")).thenReturn(Optional.of(brokenTeamRoot));
        SubAgentCompleteNotifier notifier = createNotifier();

        ClientException error = assertThrows(ClientException.class,
                () -> notifier.notifyCommander(child("1234", ExecutionState.COMPLETED)));
        assertTrue(error.getMessage().contains("协作根执行未绑定主理人"));
        verify(emails, never()).sendMailOnce(any(), any(), any(), any());
    }

    @Test
    void omitsChangeSectionWhenDigestIsEmpty() {
        when(provider.getObject()).thenReturn(executions);
        when(executions.findById("900")).thenReturn(Optional.of(root()));
        when(changeDigest.digest("1234")).thenReturn(Optional.empty());
        Execution finished = child("1234", ExecutionState.COMPLETED);
        String finalText = "交付完成";
        finished.setAiMessage(AiMessageEntity.builder().text(finalText).build());

        createNotifier().notifyCommander(finished);

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(emails).sendMailOnce(eq(new MailRecipient(800L, 7L)), content.capture(), any(),
                eq("sub-agent-finished:1234:7"));
        assertFalse(content.getValue().contains("本次委派登记到以下文件改动"));
        assertEquals("【系统自动通知】成员 @8 的子任务已完成（子会话：555，执行：1234）。请核验工作目录中的产物并继续后续安排。"
                + "\n\n子 Agent 最终答复（系统转交原文）：\n" + finalText, content.getValue());
    }

    @Test
    void attachesChangeSectionBeforeFinalAnswer() {
        when(provider.getObject()).thenReturn(executions);
        when(executions.findById("900")).thenReturn(Optional.of(root()));
        String changeLine = "- D:\\Code\\LingXi\\src\\X.java（改 2 次，新建）";
        String section = "本次委派登记到以下文件改动（来自文件工具记录，命令行写入不在其中）：\n" + changeLine;
        when(changeDigest.digest("1234")).thenReturn(Optional.of(section));
        Execution finished = child("1234", ExecutionState.COMPLETED);
        String finalText = "交付完成";
        finished.setAiMessage(AiMessageEntity.builder().text(finalText).build());

        createNotifier().notifyCommander(finished);

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(emails).sendMailOnce(eq(new MailRecipient(800L, 7L)), content.capture(), any(),
                eq("sub-agent-finished:1234:7"));
        String body = content.getValue();
        assertTrue(body.contains("\n\n" + section + "\n\n子 Agent 最终答复（系统转交原文）：\n" + finalText));
        assertTrue(body.indexOf(changeLine) < body.indexOf("子 Agent 最终答复"));
    }

    @Test
    void stillSendsNoticeWhenDigestThrowsRuntimeException() {
        when(provider.getObject()).thenReturn(executions);
        when(executions.findById("900")).thenReturn(Optional.of(root()));
        when(changeDigest.digest("1234")).thenThrow(new RuntimeException("模拟文件记录库异常"));
        Execution finished = child("1234", ExecutionState.COMPLETED);
        String finalText = "交付完成";
        finished.setAiMessage(AiMessageEntity.builder().text(finalText).build());
        SubAgentCompleteNotifier notifier = createNotifier();

        assertDoesNotThrow(() -> notifier.notifyCommander(finished));

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(emails).sendMailOnce(eq(new MailRecipient(800L, 7L)), content.capture(), any(),
                eq("sub-agent-finished:1234:7"));
        assertFalse(content.getValue().contains("本次委派登记到以下文件改动"));
        assertTrue(content.getValue().endsWith("子 Agent 最终答复（系统转交原文）：\n" + finalText));
    }

    private static Execution root() {
        return Execution.builder().id("900").agentId("")
                .agentRequest(AgentRequest.builder().runtimeParameters(AgentRuntimeParameters.builder()
                        .attributes(Map.of(ExecutionAttributes.SESSION_ID, "800", ExecutionAttributes.AGENT_ID, "7"))
                        .build()).build()).build();
    }

    private static Execution soloRoot() {
        // 未指定执行体的根会话也带着身份：它由内置默认智能体承载，不再有「无 Agent」的搜索槽位。
        return Execution.builder().id("900").agentId("")
                .agentRequest(AgentRequest.builder().runtimeParameters(AgentRuntimeParameters.builder()
                        .attributes(Map.of(ExecutionAttributes.SESSION_ID, "800",
                                ExecutionAttributes.AGENT_ID, String.valueOf(DEFAULT_AGENT_ID)))
                        .build()).build()).build();
    }

    private static Execution child(String executionId, ExecutionState state) {
        return Execution.builder().id(executionId).agentId("").executionState(state)
                .agentRequest(AgentRequest.builder().runtimeParameters(AgentRuntimeParameters.builder()
                        .attributes(Map.of(ExecutionAttributes.SESSION_ID, "555", ExecutionAttributes.AGENT_ID, "8",
                                ExecutionAttributes.ROOT_SESSION_ID, "800", ExecutionAttributes.ROOT_EXECUTION_ID, "900",
                                ExecutionAttributes.TEAM_ID, "2")).build()).build()).build();
    }

    private static Execution soloChild(String executionId, ExecutionState state) {
        return Execution.builder().id(executionId).agentId("").executionState(state)
                .agentRequest(AgentRequest.builder().runtimeParameters(AgentRuntimeParameters.builder()
                        .attributes(Map.of(ExecutionAttributes.SESSION_ID, "555", ExecutionAttributes.AGENT_ID, "8",
                                ExecutionAttributes.ROOT_SESSION_ID, "800", ExecutionAttributes.ROOT_EXECUTION_ID, "900"))
                        .build()).build()).build();
    }
}
