package com.summit.lx.tools.baseTools.sub_agent.communication;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.email.application.command.MailRecipient;
import com.summit.lx.email.application.command.MailSendContext;
import com.summit.lx.email.application.service.EmailService;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.workflow.application.input.CommanderMailWakeService;
import com.summit.lx.workflow.application.input.InputWakeupService;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.communication.MailWakeMisuseDetector;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.communication.SendMailToAgentTool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/** 使用真实收件人判定，防止队员互发邮件时登记根执行的即时或保留唤醒。 */
class SendMailToAgentToolWakeTest {
    private static final long ROOT_SESSION_ID = 405L;
    private static final long ROOT_EXECUTION_ID = 900L;
    private static final long COMMANDER_AGENT_ID = 100L;
    private static final long TEAMMATE_SESSION_ID = 7L;
    private static final long TEAMMATE_AGENT_ID = 7L;

    private final EmailService emailService = mock(EmailService.class);
    private final InputWakeupService resumeCoordinator = mock(InputWakeupService.class);
    private final ExecutionRepository executionRepository = mock(ExecutionRepository.class);
    private final ObjectProvider<ExecutionRepository> executionProvider =
            new StaticListableBeanFactory(Map.of("executions", executionRepository)).getBeanProvider(ExecutionRepository.class);
    /** 成员侧唤醒按收件子会话取未终结执行。 */
    private final com.summit.lx.execution.domain.repository.ExecutionRepository executionRows =
            mock(com.summit.lx.execution.domain.repository.ExecutionRepository.class);
    /** 收件人定位靠子会话行（根会话 = 主理人所在会话）。 */
    private final SessionRepository sessionRepository = mock(SessionRepository.class);
    private final SendMailToAgentTool tool = new SendMailToAgentTool(new ObjectMapper(), emailService,
            new CommanderMailWakeService(executionProvider, resumeCoordinator, executionRows,
                    sessionRepository, mock(TeamService.class)),
            sessionRepository, mock(MailWakeMisuseDetector.class));

    @BeforeEach
    void rootIdentityComesFromItsExecutionSnapshot() {
        Execution root = Execution.builder().id(String.valueOf(ROOT_EXECUTION_ID))
                .agentRequest(AgentRequest.builder().runtimeParameters(AgentRuntimeParameters.builder()
                        .attributes(Map.of(
                                ExecutionAttributes.AGENT_ID, String.valueOf(COMMANDER_AGENT_ID),
                                ExecutionAttributes.SESSION_ID, String.valueOf(ROOT_SESSION_ID))).build()).build())
                .build();
        when(executionRepository.findById(String.valueOf(ROOT_EXECUTION_ID))).thenReturn(Optional.of(root));
        when(sessionRepository.findById(ROOT_SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(ROOT_SESSION_ID).rootSessionId(Session.ROOT_SESSION_ID).name("主理人会话").build()));
        when(sessionRepository.findById(TEAMMATE_SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(TEAMMATE_SESSION_ID).rootSessionId(ROOT_SESSION_ID)
                        .agentId(TEAMMATE_AGENT_ID).name("队友 (1)").build()));
    }

    @Test
    void memberMailToTeammateDoesNotWakeOrRegisterPendingWakeForCommander() {
        ToolExecuteResult result = tool.execute(execution("1234", memberAttributes(), TEAMMATE_SESSION_ID));
        assertTrue(result.isSuccess(), result.getToolOutput());
        verify(emailService).sendMail(new MailRecipient(TEAMMATE_SESSION_ID, TEAMMATE_AGENT_ID), "补充信息",
                new MailSendContext(ROOT_SESSION_ID, 8L, 7002L, 3L, null));
        verifyNoInteractions(resumeCoordinator);
    }

    @Test
    void commanderSupplementToMemberDoesNotWakeItself() {
        ToolExecuteResult result = tool.execute(execution("900", commanderAttributes(), TEAMMATE_SESSION_ID));
        assertTrue(result.isSuccess(), result.getToolOutput());
        verify(emailService).sendMail(new MailRecipient(TEAMMATE_SESSION_ID, TEAMMATE_AGENT_ID), "补充信息",
                new MailSendContext(ROOT_SESSION_ID, COMMANDER_AGENT_ID, ROOT_SESSION_ID, 3L, null));
        verifyNoInteractions(resumeCoordinator);
    }

    @Test
    void memberMailToCommanderWakesOnlyRootAfterDelivery() {
        ToolExecuteResult result = tool.execute(execution("1234", memberAttributes(), ROOT_SESSION_ID));
        assertTrue(result.isSuccess(), result.getToolOutput());
        InOrder order = inOrder(emailService, resumeCoordinator);
        order.verify(emailService).sendMail(new MailRecipient(ROOT_SESSION_ID, COMMANDER_AGENT_ID), "补充信息",
                new MailSendContext(ROOT_SESSION_ID, 8L, 7002L, 3L, null));
        order.verify(resumeCoordinator).resumeIfInputPending(ROOT_EXECUTION_ID);
        order.verifyNoMoreInteractions();
    }

    @Test
    void wakeFailureDoesNotTurnDeliveredMailIntoFailure() {
        doThrow(new IllegalStateException("恢复派发失败")).when(resumeCoordinator).resumeIfInputPending(anyLong());
        ToolExecuteResult result = tool.execute(execution("1234", memberAttributes(), ROOT_SESSION_ID));
        assertTrue(result.isSuccess(), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("delivered"));
        verify(emailService).sendMail(new MailRecipient(ROOT_SESSION_ID, COMMANDER_AGENT_ID), "补充信息",
                new MailSendContext(ROOT_SESSION_ID, 8L, 7002L, 3L, null));
    }

    @Test
    void missingRootRefusesDeliveryInsteadOfGuessingCommander() {
        when(executionRepository.findById(String.valueOf(ROOT_EXECUTION_ID))).thenReturn(Optional.empty());
        ToolExecuteResult result = tool.execute(execution("1234", memberAttributes(), ROOT_SESSION_ID));
        assertFalse(result.isSuccess(), "认不出主理人角色时不猜身份，直接把原因报回模型");
        verifyNoInteractions(emailService, resumeCoordinator);
    }

    @Test
    void failedDeliveryDoesNotWakeCommander() {
        doThrow(new IllegalStateException("投递失败")).when(emailService)
                .sendMail(new MailRecipient(ROOT_SESSION_ID, COMMANDER_AGENT_ID), "补充信息",
                        new MailSendContext(ROOT_SESSION_ID, 8L, 7002L, 3L, null));
        assertFalse(tool.execute(execution("1234", memberAttributes(), ROOT_SESSION_ID)).isSuccess());
        verifyNoInteractions(resumeCoordinator);
    }

    @Test
    void invalidArgumentsDoNotDeliverOrWake() {
        ToolExecution invalid = ToolExecution.builder().executionId("900").attributes(commanderAttributes())
                .args("{\"mailContent\":\"x\"}").build();
        assertFalse(tool.execute(invalid).isSuccess());
        verifyNoInteractions(emailService, resumeCoordinator, executionRepository);
    }

    @Test
    void wakeWaiterFailureDoesNotTurnDeliveredMailIntoFailure() {
        when(executionRows.findUnfinishedBySessions(java.util.List.of(TEAMMATE_SESSION_ID)))
                .thenThrow(new IllegalStateException("未终结执行查询失败"));

        ToolExecuteResult result = tool.execute(execution("1234", memberAttributes(), TEAMMATE_SESSION_ID));

        assertTrue(result.isSuccess(), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("delivered"), "邮件已经投出去，唤醒失败不得反报成发信失败");
        verify(emailService).sendMail(new MailRecipient(TEAMMATE_SESSION_ID, TEAMMATE_AGENT_ID), "补充信息",
                new MailSendContext(ROOT_SESSION_ID, 8L, 7002L, 3L, null));
        verifyNoInteractions(resumeCoordinator);
    }

    private static Map<String, Object> commanderAttributes() {
        return Map.of(ExecutionAttributes.AGENT_ID, String.valueOf(COMMANDER_AGENT_ID),
                ExecutionAttributes.SESSION_ID, String.valueOf(ROOT_SESSION_ID), ExecutionAttributes.TEAM_ID, "3");
    }

    private static Map<String, Object> memberAttributes() {
        return Map.of(ExecutionAttributes.AGENT_ID, "8", ExecutionAttributes.SESSION_ID, "7002",
                ExecutionAttributes.ROOT_SESSION_ID, String.valueOf(ROOT_SESSION_ID),
                ExecutionAttributes.ROOT_EXECUTION_ID, String.valueOf(ROOT_EXECUTION_ID), ExecutionAttributes.TEAM_ID, "3");
    }

    private static ToolExecution execution(String executionId, Map<String, Object> attributes, long recipientSessionId) {
        return ToolExecution.builder().executionId(executionId).attributes(attributes)
                .args(String.format("{\"subSessionId\":%d,\"mailContent\":\"补充信息\"}", recipientSessionId)).build();
    }
}
