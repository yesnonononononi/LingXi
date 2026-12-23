package com.summit.lx.tools.baseTools.sub_agent.communication;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.email.application.command.MailRecipient;
import com.summit.lx.email.application.command.MailSendContext;
import com.summit.lx.email.application.service.EmailService;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.workflow.application.input.CommanderMailWakeService;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.communication.MailWakeMisuseDetector;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.communication.SendMailToAgentTool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 发信工具的「等待主理人回复」回归：{@code wait} 只在「子执行 → 主理人所在根会话」时登记，
 * 登记失败不得把一次已经投出的邮件反报成发信失败。
 *
 * <p>等待位必须落在<b>请求邮件那一行</b>（{@code MailSendContext.awaitReplyExecutionId}），
 * 而不是执行属性 —— 工具写不进执行属性，且等待判据要靠这一列；唤醒仍必须晚于投递。</p>
 */
class SendMailToAgentToolWaitTest {

    private static final long ROOT_SESSION_ID = 405L;
    private static final long ROOT_EXECUTION_ID = 900L;
    private static final long COMMANDER_AGENT_ID = 100L;
    private static final long MEMBER_AGENT_ID = 8L;
    private static final long MEMBER_SESSION_ID = 7002L;
    private static final long TEAMMATE_SESSION_ID = 7L;
    private static final long TEAMMATE_AGENT_ID = 7L;
    private static final long TEAM_ID = 3L;
    private static final long MEMBER_EXECUTION_ID = 1234L;
    private static final String WAIT_IGNORED_MARK = "wait was ignored";
    private static final String WAIT_REGISTER_FAILED_MARK = "wait was not registered";
    /** wait 生效时回执必须原样携带的收尾约束：wait 不会立刻中断当前模型轮。 */
    private static final String ROUND_ENDING_CONSTRAINT = "Do not continue working in this same round on anything that depends on that decision; end your turn.";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final EmailService emailService = mock(EmailService.class);
    private final CommanderMailWakeService commanderMailWakeService = mock(CommanderMailWakeService.class);
    private final SessionRepository sessionRepository = mock(SessionRepository.class);
    private final MailWakeMisuseDetector wakeMisuseDetector = mock(MailWakeMisuseDetector.class);
    private final SendMailToAgentTool tool = new SendMailToAgentTool(objectMapper, emailService,
            commanderMailWakeService, sessionRepository, wakeMisuseDetector);

    @BeforeEach
    void stubSessions() {
        when(commanderMailWakeService.commanderRoleId(ROOT_EXECUTION_ID)).thenReturn(COMMANDER_AGENT_ID);
        when(sessionRepository.findById(ROOT_SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(ROOT_SESSION_ID).rootSessionId(Session.ROOT_SESSION_ID)
                        .name("主理人会话").build()));
        when(sessionRepository.findById(TEAMMATE_SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(TEAMMATE_SESSION_ID).rootSessionId(ROOT_SESSION_ID)
                        .agentId(TEAMMATE_AGENT_ID).name("队友 (1)").build()));
    }

    @Test
    @DisplayName("成员发信给主理人且 wait=true：等待位写上这一封，唤醒仍在投递之后")
    void memberWaitToCommanderRegistersAwaitOnTheSameMessage() {
        ToolExecuteResult result = tool.execute(memberExecution(
                "{\"subSessionId\":405,\"mailContent\":\"请决定接口口径\",\"wait\":true}"));

        assertTrue(result.isSuccess(), result.getToolOutput());
        InOrder order = inOrder(emailService, commanderMailWakeService);
        order.verify(emailService).sendMail(new MailRecipient(ROOT_SESSION_ID, COMMANDER_AGENT_ID), "请决定接口口径",
                new MailSendContext(ROOT_SESSION_ID, MEMBER_AGENT_ID, MEMBER_SESSION_ID, TEAM_ID, MEMBER_EXECUTION_ID));
        order.verify(commanderMailWakeService).wakeIfRecipient(ROOT_EXECUTION_ID, ROOT_SESSION_ID);
        order.verifyNoMoreInteractions();

        String receipt = result.getToolOutput();
        assertTrue(receipt.contains("delivered"), "投递事实必须照旧告知");
        assertTrue(receipt.contains("do not resend"), "等待期间同样禁止重发同一封");
        assertTrue(receipt.contains(ROUND_ENDING_CONSTRAINT),
                "wait 不会立刻中断当前模型轮，回执必须原样点名本轮收尾约束");
    }

    @Test
    @DisplayName("主理人自等或队员互等：wait 不登记等待，投递照旧且回执说明未登记")
    void commanderOrTeammateWaitIsNotRegisteredAndReceiptSaysSo() {
        // ① 主理人（根执行）自己带 wait：根执行没有 ROOT_EXECUTION_ID，不构成「子执行等主理人」
        ToolExecuteResult commander = tool.execute(commanderExecution(
                "{\"subSessionId\":7,\"mailContent\":\"补充约束\",\"wait\":true}"));
        assertTrue(commander.isSuccess(), commander.getToolOutput());
        verify(emailService).sendMail(new MailRecipient(TEAMMATE_SESSION_ID, TEAMMATE_AGENT_ID), "补充约束",
                new MailSendContext(ROOT_SESSION_ID, COMMANDER_AGENT_ID, ROOT_SESSION_ID, TEAM_ID, null));
        verify(commanderMailWakeService).wakeWaiter(TEAMMATE_SESSION_ID);
        assertTrue(commander.getToolOutput().contains(WAIT_IGNORED_MARK), "回执必须说明本次没有登记等待");
        assertTrue(commander.getToolOutput().contains("delivered"), "回执口径不得被说明顶掉");

        // ② 队员发给另一个队员：收件会话不是主理人所在根会话
        ToolExecuteResult teammate = tool.execute(memberExecution(
                "{\"subSessionId\":7,\"mailContent\":\"协商修改范围\",\"wait\":true}"));
        assertTrue(teammate.isSuccess(), teammate.getToolOutput());
        verify(emailService).sendMail(new MailRecipient(TEAMMATE_SESSION_ID, TEAMMATE_AGENT_ID), "协商修改范围",
                new MailSendContext(ROOT_SESSION_ID, MEMBER_AGENT_ID, MEMBER_SESSION_ID, TEAM_ID, null));
        assertTrue(teammate.getToolOutput().contains(WAIT_IGNORED_MARK), "收件不是主理人时同样不登记等待");
        assertTrue(teammate.getToolOutput().contains("delivered"));
    }

    @Test
    @DisplayName("登记等待失败（执行标识不是数字）：退化为普通投递，不把发信反报成失败")
    void waitFailureNeverTurnsDeliveryIntoFailure() {
        ToolExecution nonNumeric = ToolExecution.builder().executionId("not-numeric")
                .attributes(Map.of(ExecutionAttributes.AGENT_ID, String.valueOf(MEMBER_AGENT_ID),
                        ExecutionAttributes.SESSION_ID, String.valueOf(MEMBER_SESSION_ID),
                        ExecutionAttributes.ROOT_SESSION_ID, String.valueOf(ROOT_SESSION_ID),
                        ExecutionAttributes.ROOT_EXECUTION_ID, String.valueOf(ROOT_EXECUTION_ID),
                        ExecutionAttributes.TEAM_ID, String.valueOf(TEAM_ID)))
                .args("{\"subSessionId\":405,\"mailContent\":\"请决定接口口径\",\"wait\":true}").build();

        ToolExecuteResult result = tool.execute(nonNumeric);

        assertTrue(result.isSuccess(), result.getToolOutput());
        verify(emailService).sendMail(new MailRecipient(ROOT_SESSION_ID, COMMANDER_AGENT_ID), "请决定接口口径",
                new MailSendContext(ROOT_SESSION_ID, MEMBER_AGENT_ID, MEMBER_SESSION_ID, TEAM_ID, null));
        assertTrue(result.getToolOutput().contains("delivered"), "邮件确实投出去了，回执必须报投递");
        assertTrue(result.getToolOutput().contains(WAIT_REGISTER_FAILED_MARK), "登记失败要在回执里说清楚，不得误报成角色不适用");
        assertFalse(result.getToolOutput().contains(WAIT_IGNORED_MARK), "登记失败不得误用角色不适用的提示");
    }

    private static ToolExecution memberExecution(String args) {
        return ToolExecution.builder().executionId(String.valueOf(MEMBER_EXECUTION_ID))
                .attributes(Map.of(ExecutionAttributes.AGENT_ID, String.valueOf(MEMBER_AGENT_ID),
                        ExecutionAttributes.SESSION_ID, String.valueOf(MEMBER_SESSION_ID),
                        ExecutionAttributes.ROOT_SESSION_ID, String.valueOf(ROOT_SESSION_ID),
                        ExecutionAttributes.ROOT_EXECUTION_ID, String.valueOf(ROOT_EXECUTION_ID),
                        ExecutionAttributes.TEAM_ID, String.valueOf(TEAM_ID)))
                .args(args).build();
    }

    private static ToolExecution commanderExecution(String args) {
        return ToolExecution.builder().executionId(String.valueOf(ROOT_EXECUTION_ID))
                .attributes(Map.of(ExecutionAttributes.AGENT_ID, String.valueOf(COMMANDER_AGENT_ID),
                        ExecutionAttributes.SESSION_ID, String.valueOf(ROOT_SESSION_ID),
                        ExecutionAttributes.TEAM_ID, String.valueOf(TEAM_ID)))
                .args(args).build();
    }
}
