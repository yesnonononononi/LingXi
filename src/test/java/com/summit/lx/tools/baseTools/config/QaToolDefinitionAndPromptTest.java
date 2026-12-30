package com.summit.lx.tools.baseTools.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolDefinition;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.email.application.service.EmailService;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.team.application.vo.TeamAgentVO;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.application.chat.TeamPromptComposer;
import com.summit.lx.workflow.application.input.CommanderMailWakeService;
import com.summit.lx.workflow.infrastructure.tools.config.AnnotatedToolTestDefinitions;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.CallSubAgentTool;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.communication.MailWakeMisuseDetector;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.communication.SendMailToAgentTool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * 交付总监独立验证（QA 严过关）—— T02（工具定义 / 提示词纠偏）对抗性用例。
 *
 * <p>两支独立证据：① {@code memberPrompt} <b>渲染出的字符串</b>里出现主理人 subSessionId
 * （用正则锁死整句，避免「名单里恰好也有这个 id」的假绿）；② {@code send_mail_to_agent}
 * 的 description 与 {@code subSessionId} 描述已是<b>双向</b>措辞。</p>
 */
class QaToolDefinitionAndPromptTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final EmailService emailService = mock(EmailService.class);

    private static AgentVO agent(Long id, String name, String description) {
        AgentVO vo = new AgentVO();
        vo.setId(id);
        vo.setName(name);
        vo.setDescription(description);
        return vo;
    }

    @Test
    @DisplayName("T02 memberPrompt：渲染结果里出现主理人 subSessionId（正则锁整句，非仅方法签名）")
    void memberPromptRendersCommanderAgentId() {
        // 主理人会话 77，成员 88；名单里天然也含 77，正则必须锁到「主理人的 subSessionId 是 77」整句。
        List<TeamAgentVO> team = List.of(TeamAgentVO.of(agent(77L, "交付总监", "统筹")),
                TeamAgentVO.of(agent(88L, "工程师", "写代码")));

        String prompt = TeamPromptComposer.memberPrompt("人设",
                new TeamPromptComposer.TeamContext(team, 88L, 77L, "协作团队"), true);

        assertTrue(Pattern.compile("the commander's subSessionId is 77").matcher(prompt).find(),
                "必须显式渲染出主理人 subSessionId 整句，否则成员只能从名单猜 id");
        assertTrue(prompt.contains("send_mail_to_agent"), "成员须知道中途沟通的工具");
        assertTrue(prompt.contains("Do not use `send_mail_to_agent` to send final delivery results or completion notices"),
                "须明确禁止用邮件发送最终交付结果或完工通知，避免与系统自动转交重复");
    }

    @Test
    @DisplayName("T02 memberPrompt：主理人 subSessionId 缺失时用占位文案，不产生 null 字面量")
    void memberPromptHandlesMissingCommander() {
        String prompt = TeamPromptComposer.memberPrompt("人设",
                new TeamPromptComposer.TeamContext(List.of(TeamAgentVO.of(agent(88L, "工程师", "x"))), 88L, null, "团队"), true);
        assertTrue(prompt.contains("the commander's subSessionId is not provided"));
        assertFalse(prompt.contains("null"));
    }

    @Test
    @DisplayName("T02 call_sub_agent schema：不再有 runtime_mode（收敛为单一异步口径），必填仍为 agentId/task")
    void callSubAgentSchemaHasNoRuntimeMode() throws Exception {
        ToolDefinition<CallSubAgentTool> definition =
                AnnotatedToolTestDefinitions.create(CallSubAgentTool.class, mock(CallSubAgentTool.class));

        assertEquals(ToolCatalog.CALL_SUB_AGENT, definition.name());
        JsonNode schema = objectMapper.readTree(definition.parametersJsonSchema());

        assertTrue(schema.get("properties").get("runtime_mode") == null,
                "双模式已收敛为单一异步口径，schema 不得再暴露 runtime_mode");
        assertFalse(definition.description().contains("runtime_mode"));
        assertTrue(definition.description().contains("blocking") == false, "不得再暴露 blocking 分叉");

        Set<String> required = new TreeSet<>();
        schema.get("required").forEach(node -> required.add(node.asText()));
        assertEquals(Set.of("agentId", "task"), required);
        assertTrue(schema.get("properties").get("agentId") != null);
        assertTrue(schema.get("properties").get("peerKey") == null);
        assertFalse(schema.get("additionalProperties").asBoolean(true));
    }

    @Test
    @DisplayName("T02 call_sub_agent description：单一异步口径，且验收以产物与验证记录为准、内部故障自行处理")
    void callSubAgentDescriptionDescribesSingleAsyncMode() {
        String description = AnnotatedToolTestDefinitions.create(CallSubAgentTool.class, mock(CallSubAgentTool.class)).description();

        assertFalse(description.contains("blocking"), "阻塞式委派已删除，描述不得再提 blocking");
        assertFalse(description.contains("runtime_mode"), "描述不得再提 runtime_mode");
        assertTrue(description.toLowerCase().contains("asynchron"), "须说明委派是异步协作式");
        assertTrue(description.contains("email (send_mail_to_agent) is supplementary"));
        assertTrue(description.contains("Verify workspace artifacts and validation records"));
        assertTrue(description.contains("complete the work or re-delegate"),
                "验收以产物为准，投递内容不作准：交付缺失或代理失败时须自己补做或重新委派");
    }

    @Test
    @DisplayName("T02 send_mail_to_agent：description 与 subSessionId 描述均为双向措辞")
    void sendMailDefinitionIsBidirectional() throws Exception {
        ToolDefinition<SendMailToAgentTool> definition =
                AnnotatedToolTestDefinitions.create(SendMailToAgentTool.class, new SendMailToAgentTool(emailService,
                        mock(CommanderMailWakeService.class), mock(SessionRepository.class), mock(MailWakeMisuseDetector.class)));

        String description = definition.description();
        assertTrue(description.toLowerCase().contains("commander"),
                "description 须承认「发给主理人」这一方向");
        assertTrue(description.toLowerCase().contains("teammate"),
                "description 须承认「发给队友」这一方向");
        assertTrue(description.contains("asynchronous"),
                "须点明投递是异步的，否则模型会以为发完就能同步拿到回复");
        assertTrue(description.contains("Do not use this tool to send final delivery results or completion notices"));
        assertTrue(description.contains("even without email"));

        JsonNode schema = objectMapper.readTree(definition.parametersJsonSchema());
        String subSessionId = schema.get("properties").get("subSessionId").get("description").asText();
        assertTrue(subSessionId.toLowerCase().contains("commander"),
                "subSessionId 描述必须对「成员发回主理人」这一方向成立");
        assertTrue(subSessionId.toLowerCase().contains("teammate"),
                "subSessionId 描述必须对「主理人发给成员」这一方向成立");
    }
}
