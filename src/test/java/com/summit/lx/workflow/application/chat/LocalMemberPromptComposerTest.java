package com.summit.lx.workflow.application.chat;

import com.summit.core.agent.ToolSpec;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.team.application.vo.TeamAgentVO;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.tools.application.port.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 本地成员子代理的系统提示词拼装：角色话术 + 项目记忆，可写/只读按工具权限切换。 */
class LocalMemberPromptComposerTest {

    /** 可写档：不关心记忆段的用例用显式可写清单代替「toolSpec 传 null」这种隐式默认。 */
    private static final ToolSpec WRITABLE_SPEC = ToolSpec.builder()
            .toolList(List.of(ToolCatalog.WRITE_FILE)).build();

    private static LocalMemberPromptComposer composer() {
        return new LocalMemberPromptComposer((workspace, toolSpec) -> "");
    }

    private static LocalMemberPromptComposer.Request request(AgentVO member, TeamVO team, ToolSpec toolSpec) {
        return new LocalMemberPromptComposer.Request(member, team, 500L, null, toolSpec);
    }

    @Test
    void memberKeepsRoleAndRosterWithoutPerDelegationContext() {
        AgentVO member = new AgentVO();
        member.setId(6L);
        member.setPrompt("成员人设");
        member.setDescription("通用描述");
        AgentVO commander = new AgentVO();
        commander.setId(5L);
        commander.setName("主理人");
        commander.setDescription("统筹描述");
        TeamVO team = TeamVO.builder().commanderAgentId(5L).rules("团队规则文本").description("团队描述")
                .teamAgents(List.of(
                        TeamAgentVO.builder().agentId(6L).responsibility("前端界面研发").agent(member).build(),
                        TeamAgentVO.builder().agentId(5L).responsibility("架构拍板与进度统筹").agent(commander).build()))
                .build();

        String prompt = composer().compose(request(member, team, WRITABLE_SPEC));

        assertTrue(prompt.startsWith("成员人设\n"));
        assertTrue(prompt.contains("Your responsibility in this team: 前端界面研发"), "成员自身身份段应注入本团队责任");
        assertFalse(prompt.contains("Your responsibility in this team: 通用描述"));
        assertTrue(prompt.contains("团队规则文本"), "团队规则是唯一被注入提示词的团队列");
        assertFalse(prompt.contains("团队描述"), "团队描述只作展示，不进提示词");
        assertTrue(prompt.contains("- id: 5"));
        assertTrue(prompt.contains("- responsibility: 架构拍板与进度统筹"), "队友名单应输出责任而非原描述");
        assertFalse(prompt.contains("统筹描述"));
        assertFalse(prompt.contains("- id: 6"));
        assertFalse(prompt.contains("任务上下文"), "委派上下文每次委派都不同，不属于系统提示词: " + prompt);
        assertFalse(prompt.contains(RenderSyntaxPrompt.SECTION), "成员提示词刻意不带渲染语法段: " + prompt);
    }

    @Test
    void missingTeamIsAStandaloneWorkerNotATeamMember() {
        AgentVO member = new AgentVO();
        member.setId(6L);
        member.setPrompt("成员人设");

        String prompt = composer().compose(request(member, null, WRITABLE_SPEC));
        // 没有团队就没有主理人与队友名单：走独任执行者话术，交付口径不变
        assertFalse(prompt.contains("the commander's subSessionId is"), "无团队时不该出现主理人说法: " + prompt);
        assertFalse(prompt.contains("No other team members"));
        assertTrue(prompt.contains("Delivery Requirements"));
        assertFalse(prompt.contains("任务上下文"));
    }

    @Test
    void readOnlySubAgentsDropDiskWriteRequirementsAndExplainReadOnlyBoundary() {
        AgentVO member = new AgentVO();
        member.setId(6L);
        member.setPrompt("只读探索员");
        AgentVO commander = new AgentVO();
        commander.setId(5L);
        commander.setName("主理人");
        TeamVO team = TeamVO.builder().commanderAgentId(5L).description("团队描述")
                .teamAgents(List.of(TeamAgentVO.of(member), TeamAgentVO.of(commander))).build();
        ToolSpec readOnlySpec = ToolSpec.builder()
                .toolList(List.of(ToolCatalog.READ_FILE, ToolCatalog.SEARCH_FILES,
                        ToolCatalog.LOAD_MEMORY, ToolCatalog.SEARCH_WIKI))
                .build();
        ToolSpec writableSpec = ToolSpec.builder()
                .toolList(List.of(ToolCatalog.READ_FILE, ToolCatalog.WRITE_FILE))
                .build();

        LocalMemberPromptComposer composer = composer();
        String soloReadOnly = composer.compose(request(member, null, readOnlySpec));
        assertTrue(soloReadOnly.contains("read-only permissions"), soloReadOnly);
        assertFalse(soloReadOnly.contains("Artifacts and verification records must be written to the workspace directory"), soloReadOnly);

        String teamReadOnly = composer.compose(request(member, team, readOnlySpec));
        assertTrue(teamReadOnly.contains("nor write permissions"), teamReadOnly);
        assertFalse(teamReadOnly.contains("write artifacts and verification records to the workspace directory"), teamReadOnly);

        String writableSolo = composer.compose(request(member, null, writableSpec));
        assertTrue(writableSolo.contains("Artifacts and verification records must be written to the workspace directory"), writableSolo);

        // Plan 语义（READ_ONLY_REVIEW）只把写工具塞进黑名单，静态清单里仍然保留：
        // 判据必须看黑名单，否则只读会话会被误判成可写并继续被要求写盘。
        ToolSpec planSpec = ToolSpec.builder()
                .toolList(List.of(ToolCatalog.READ_FILE, ToolCatalog.WRITE_FILE))
                .forbiddenTools(List.of(ToolCatalog.WRITE_FILE))
                .build();
        String planSolo = composer.compose(request(member, null, planSpec));
        assertTrue(planSolo.contains("read-only permissions"), planSolo);
        assertFalse(planSolo.contains("Artifacts and verification records must be written to the workspace directory"), planSolo);
        String planTeam = composer.compose(request(member, team, planSpec));
        assertTrue(planTeam.contains("nor write permissions"), planTeam);
    }
}
