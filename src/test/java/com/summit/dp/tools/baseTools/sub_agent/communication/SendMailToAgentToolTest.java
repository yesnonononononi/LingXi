package com.summit.dp.tools.baseTools.sub_agent.communication;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.email.application.command.MailRecipient;
import com.summit.dp.email.application.command.MailSendContext;
import com.summit.dp.email.application.service.EmailService;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.application.input.CommanderMailWakeService;
import com.summit.dp.workflow.infrastructure.tools.arguments.SendMailArgument;
import com.summit.dp.workflow.infrastructure.tools.config.AnnotatedToolTestDefinitions;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.communication.MailWakeMisuseDetector;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.communication.SendMailToAgentTool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 发信工具回归：Schema 与参数类字段名必须一致，且发送者 / 协作根会话（邮箱业务键）/ 根执行
 * （唤醒目标）/ 团队快照一律由服务端从受控上下文解析，收件人只认 {@code subSessionId}。
 *
 * <p>同根同 Agent 可以有多路并行子会话，按 agentId 发信定不了唯一一路 —— 定位参数只有一个，
 * 指向一条确定的子会话。</p>
 */
class SendMailToAgentToolTest {

    private static final long ROOT_SESSION_ID = 405L;
    private static final long SUB_SESSION_ID = 7L;
    private static final long SUB_AGENT_ID = 7L;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final EmailService emailService = mock(EmailService.class);
    private final CommanderMailWakeService commanderMailWakeService = mock(CommanderMailWakeService.class);
    private final SessionRepository sessionRepository = mock(SessionRepository.class);
    /** 唤醒误用判定默认不触发（Mockito 对 Optional 返回值给空）：本类只验投递侧解析与回执口径。 */
    private final MailWakeMisuseDetector wakeMisuseDetector = mock(MailWakeMisuseDetector.class);
    private final SendMailToAgentTool tool = new SendMailToAgentTool(objectMapper, emailService,
            commanderMailWakeService, sessionRepository, wakeMisuseDetector);

    @BeforeEach
    void stubSubSession() {
        when(sessionRepository.findById(SUB_SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(SUB_SESSION_ID).rootSessionId(ROOT_SESSION_ID)
                        .agentId(SUB_AGENT_ID).name("工程师 (1)").build()));
    }

    @Test
    @DisplayName("注册的 JSON Schema 与 SendMailArgument 字段名严格一致，必填是 subSessionId 与 mailContent（wait 可选）")
    void registeredSchemaMatchesArgumentFields() throws Exception {
        ToolDefinition<SendMailToAgentTool> definition =
                AnnotatedToolTestDefinitions.create(SendMailToAgentTool.class, new SendMailToAgentTool(objectMapper, emailService,
                        mock(CommanderMailWakeService.class), mock(SessionRepository.class), mock(MailWakeMisuseDetector.class)));

        assertEquals(ToolCatalog.SEND_MAIL_TO_AGENT, definition.name());

        JsonNode schema = objectMapper.readTree(definition.parametersJsonSchema());
        Set<String> schemaProperties = new LinkedHashSet<>();
        schema.get("properties").fieldNames().forEachRemaining(schemaProperties::add);

        Set<String> argumentFields = Arrays.stream(SendMailArgument.class.getDeclaredFields())
                .map(Field::getName)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        assertEquals(argumentFields, schemaProperties,
                "Schema 属性名与 SendMailArgument 字段名必须一一对应，否则模型调用必然失败");
        assertEquals(Set.of("subSessionId", "mailContent", "wait"), schemaProperties,
                "模型只给「发给哪个子会话」「发什么」与可选的等待开关，等待位本身由服务端从执行上下文取");

        Set<String> required = new LinkedHashSet<>();
        schema.get("required").forEach(node -> required.add(node.asText()));
        assertEquals(Set.of("subSessionId", "mailContent"), required,
                "wait 是可选开关，必填项只有这两个");

        assertFalse(schema.get("additionalProperties").asBoolean(true),
                "禁止模型塞入 emailId / senderId / 根执行 ID 等路由字段");
    }

    @Test
    @DisplayName("根执行发信：邮箱键取根会话 + 收件子会话，根执行与实际收件人交给唤醒判定")
    void rootExecutionResolvesSenderAndMailboxFromControlledContext() {
        ToolExecuteResult result = tool.execute(execution("900",
                Map.of(ExecutionAttributes.AGENT_ID, "100",
                        ExecutionAttributes.SESSION_ID, "405"),
                "{\"subSessionId\":7,\"mailContent\":\"你好\"}"));

        assertTrue(result.isSuccess(), result.getToolOutput());
        verify(emailService).sendMail(new MailRecipient(SUB_SESSION_ID, SUB_AGENT_ID), "你好",
                new MailSendContext(ROOT_SESSION_ID, 100L, ROOT_SESSION_ID, null));
        verify(commanderMailWakeService).wakeIfRecipient(900L, SUB_SESSION_ID);
        verify(commanderMailWakeService).wakeWaiter(SUB_SESSION_ID);
    }

    @Test
    @DisplayName("子执行发信：根会话、发件会话、根执行与收件人分别传递，团队快照随属性下行")
    void childExecutionResolvesRootSessionAndTeam() {
        ToolExecuteResult result = tool.execute(execution("1234",
                Map.of(ExecutionAttributes.AGENT_ID, "8",
                        ExecutionAttributes.SESSION_ID, "555",
                        ExecutionAttributes.ROOT_SESSION_ID, "405",
                        ExecutionAttributes.ROOT_EXECUTION_ID, "900",
                        ExecutionAttributes.TEAM_ID, "3"),
                "{\"subSessionId\":7,\"mailContent\":\"子代理发的\"}"));

        assertTrue(result.isSuccess(), result.getToolOutput());
        verify(emailService).sendMail(new MailRecipient(SUB_SESSION_ID, SUB_AGENT_ID), "子代理发的",
                new MailSendContext(ROOT_SESSION_ID, 8L, 555L, 3L));
        verify(commanderMailWakeService).wakeIfRecipient(900L, SUB_SESSION_ID);
    }

    @Test
    @DisplayName("受控上下文缺失或脏值时拒绝发信，不猜身份、不调用服务")
    void rejectsWhenControlledContextIsMissingOrDirty() {
        // 未绑定发件角色
        assertFalse(tool.execute(execution("900", Map.of(),
                "{\"subSessionId\":7,\"mailContent\":\"x\"}")).isSuccess());
        // AGENT_ID 是脏值（历史缺陷：直接强转 Long 会 CCE）
        assertFalse(tool.execute(execution("900", Map.of(ExecutionAttributes.AGENT_ID, "not-a-number"),
                "{\"subSessionId\":7,\"mailContent\":\"x\"}")).isSuccess());
        // 缺 SESSION_ID 且不解析 ROOT_SESSION_ID：算不出邮箱业务键与所在会话
        assertFalse(tool.execute(execution("900", Map.of(ExecutionAttributes.AGENT_ID, "100"),
                "{\"subSessionId\":7,\"mailContent\":\"x\"}")).isSuccess());

        verifyNoInteractions(emailService);
        verifyNoInteractions(commanderMailWakeService);
    }

    @Test
    @DisplayName("收件定位校验：subSessionId 缺失、或子会话不属于当前协作会话都拒绝，不调用服务")
    void rejectsMissingOrForeignTarget() {
        Map<String, Object> attributes = Map.of(ExecutionAttributes.AGENT_ID, "100",
                ExecutionAttributes.SESSION_ID, "405");

        ToolExecuteResult noTarget = tool.execute(execution("900", attributes, "{\"mailContent\":\"x\"}"));
        assertFalse(noTarget.isSuccess());
        assertTrue(noTarget.getToolOutput().contains("subSessionId"));

        when(sessionRepository.findById(999L)).thenReturn(Optional.of(
                Session.builder().id(999L).rootSessionId(406L).agentId(SUB_AGENT_ID).build()));
        ToolExecuteResult foreign = tool.execute(execution("900", attributes,
                "{\"subSessionId\":999,\"mailContent\":\"x\"}"));
        assertFalse(foreign.isSuccess(), "别的协作会话的子会话不能被发信");
        assertTrue(foreign.getToolOutput().contains("does not belong to the current collaboration session"));

        assertFalse(tool.execute(execution("900", attributes,
                "{\"subSessionId\":7,\"mailContent\":\"   \"}")).isSuccess());

        verifyNoInteractions(emailService);
    }

    @Test
    @DisplayName("注册的工具描述必须讲清投递是异步的、且无回复通道")
    void registeredDescriptionExplainsAsynchronousDelivery() throws Exception {
        ToolDefinition<SendMailToAgentTool> definition =
                AnnotatedToolTestDefinitions.create(SendMailToAgentTool.class, new SendMailToAgentTool(objectMapper, emailService,
                        mock(CommanderMailWakeService.class), mock(SessionRepository.class), mock(MailWakeMisuseDetector.class)));

        String description = definition.description();
        assertTrue(description.contains("asynchronous"),
                "必须点明投递是异步的，否则模型会以为发完就能同步拿到回复");
        assertTrue(description.contains("next model round"),
                "必须说明对方在它自己的下一轮才读到");
        assertTrue(description.contains("no reply channel"),
                "必须说明本调用不返回回复");
        assertTrue(description.contains("never resend"),
                "必须明确禁止「因为没收到回复就重发」——这正是重复投递的成因");
    }

    @Test
    @DisplayName("成功回执必须与描述同口径：已投递 + 对方下一轮读到 + 不要重发")
    void successAckStatesDeliveryAndAdvisesWaiting() {
        ToolExecuteResult result = tool.execute(execution("900",
                Map.of(ExecutionAttributes.AGENT_ID, "100",
                        ExecutionAttributes.SESSION_ID, "405"),
                "{\"subSessionId\":7,\"mailContent\":\"开场立论\"}"));

        String ack = result.getToolOutput();
        assertTrue(result.isSuccess());
        assertTrue(ack.contains("delivered"), "必须让模型确认这封确实发出去了");
        assertTrue(ack.contains("7"), "回执要带上收件子会话，便于模型对齐上下文");
        assertTrue(ack.contains("next model round"), "要说明对方何时读到，与工具描述一致");
        assertTrue(ack.contains("do not resend"),
                "必须给出「别重发」的行动指引，掐断「怀疑没发出去 → 重发」的循环");
    }

    @Test
    @DisplayName("唤醒误用提醒接进回执：判定命中时追加，未命中时回执口径不变")
    void wakeMisuseReminderIsAppendedToReceipt() {
        when(wakeMisuseDetector.detect(anyMap(), eq(SUB_SESSION_ID), eq(ROOT_SESSION_ID)))
                .thenReturn(Optional.of("注意：你正在尝试以不正确的方式委派并唤醒成员"));

        ToolExecuteResult warned = tool.execute(execution("900",
                Map.of(ExecutionAttributes.AGENT_ID, "100",
                        ExecutionAttributes.SESSION_ID, "405"),
                "{\"subSessionId\":7,\"mailContent\":\"继续做\"}"));

        assertTrue(warned.getToolOutput().contains("你正在尝试以不正确的方式委派并唤醒成员"),
                "命中误用时必须把提醒追加进回执，否则模型以为任务已经安排下去了");
        assertTrue(warned.getToolOutput().contains("delivered"), "提醒是追加项，不得顶掉原有的投递口径");

        when(wakeMisuseDetector.detect(anyMap(), eq(SUB_SESSION_ID), eq(ROOT_SESSION_ID))).thenReturn(Optional.empty());
        ToolExecuteResult plain = tool.execute(execution("900",
                Map.of(ExecutionAttributes.AGENT_ID, "100",
                        ExecutionAttributes.SESSION_ID, "405"),
                "{\"subSessionId\":7,\"mailContent\":\"再发一次\"}"));
        assertFalse(plain.getToolOutput().contains("不正确的方式"), "未命中不得追加提醒");
    }

    private static ToolExecution execution(String executionId, Map<String, Object> attributes, String args) {
        return ToolExecution.builder()
                .executionId(executionId)
                .attributes(attributes)
                .args(args)
                .build();
    }
}
