package com.summit.lx.agent.infrastructure.workflow;

import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.team.application.vo.TeamAgentVO;
import com.summit.lx.workflow.application.chat.TeamPromptComposer;
import com.summit.lx.workflow.application.chat.TeamPromptComposer.TeamContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 协作提示词话术回归：指挥者与团队成员必须看到<b>同一份</b>团队成员名单渲染。
 *
 * <p>团队成员现在也有 {@code send_mail_to_agent}，发信要填 {@code toAgentId}——
 * 名单格式一旦两边分叉，成员就会猜 id 或写给不存在的角色。这里把「同一份话术」锁死。</p>
 */
class TeamPromptComposerTest {

    private static final String TEAM_RULES = "后端研发协作团队规则";

    private static final List<TeamAgentVO> TEAM = List.of(
            teamMember(5L, "产品经理", "负责需求拆解与验收", "统筹需求拆解与交付验收"),
            teamMember(6L, "架构师", "负责系统设计", null),
            teamMember(7L, "开发工程师", "负责编码实现", "负责后端核心模块编码"));

    /** 主理人所在会话的 subSessionId：成员发信/窥探靠它定位主理人。 */
    private static final long COMMANDER_SESSION_ID = 500L;

    private static final TeamContext COMMANDER =
            TeamContext.commander(TEAM, 5L, COMMANDER_SESSION_ID, TEAM_RULES);
    private static final TeamContext MEMBER = new TeamContext(TEAM, 6L, COMMANDER_SESSION_ID, TEAM_RULES);

    @Test
    @DisplayName("同一份名单渲染：两边共用 teamRoster，行格式完全一致，优先用责任、缺省回落描述，只剔除自身")
    void commanderAndMemberShareTheSameRosterWording() {
        String commanderRoster = TeamPromptComposer.teamRoster(TEAM, 5L, "（空）");
        String memberRoster = TeamPromptComposer.teamRoster(TEAM, 6L, "（空）");

        assertTrue(commanderRoster.contains("### TEAM ROSTER\n"), "名单标题必须独占一行，不能和首条粘连");
        assertTrue(commanderRoster.contains("- id: 6") && commanderRoster.contains("- name: 架构师")
                        && commanderRoster.contains("- responsibility: 负责系统设计"),
                "责任缺省时应回落为 Agent 自身描述");
        assertTrue(commanderRoster.contains("- id: 7") && commanderRoster.contains("- name: 开发工程师")
                        && commanderRoster.contains("- responsibility: 负责后端核心模块编码"),
                "已填责任时应使用责任而不是 Agent 自身描述");
        assertFalse(commanderRoster.contains("负责编码实现"), "已填责任时不得再输出 Agent 原描述");
        assertFalse(commanderRoster.contains("- id: 5"), "指挥者自身不出现在名单里");

        assertTrue(memberRoster.contains("- id: 5") && memberRoster.contains("- responsibility: 统筹需求拆解与交付验收")
                        && memberRoster.contains("- id: 7"),
                "成员名单：保留指挥者与其他队友，均展示责任");
        assertFalse(memberRoster.contains("- id: 6"), "成员自身不出现在名单里");

        assertTrue(TeamPromptComposer.commanderPrompt("人设", COMMANDER)
                        .contains(commanderRoster),
                "指挥者提示词里嵌的就是这份渲染");
        assertTrue(TeamPromptComposer.memberPrompt("人设", MEMBER, true)
                        .contains(memberRoster),
                "成员提示词里嵌的也是这份渲染");
    }

    @Test
    @DisplayName("指挥者与队员自身身份段均注入本团队责任（缺省回落描述），并保留 Agent 原人设")
    void selfResponsibilityInjectedIntoCommanderMemberAndExternalMember() {
        String commander = TeamPromptComposer.commanderPrompt("主理人人设", COMMANDER);
        assertTrue(commander.startsWith("主理人人设\n"));
        assertTrue(commander.contains("Your responsibility in this team: 统筹需求拆解与交付验收"),
                "指挥者有显式责任时优先注入责任");
        assertFalse(commander.contains("Your responsibility in this team: 负责需求拆解与验收"));

        String memberFallback = TeamPromptComposer.memberPrompt("架构师人设", MEMBER, true);
        assertTrue(memberFallback.startsWith("架构师人设\n"));
        assertTrue(memberFallback.contains("Your responsibility in this team: 负责系统设计"),
                "队员责任缺省时回落为 Agent 自身描述");

        TeamContext devMember = new TeamContext(TEAM, 7L, COMMANDER_SESSION_ID, TEAM_RULES);
        String devPrompt = TeamPromptComposer.memberPrompt("开发人设", devMember, true);
        assertTrue(devPrompt.contains("Your responsibility in this team: 负责后端核心模块编码"),
                "队员有显式责任时优先注入责任");
        assertFalse(devPrompt.contains("Your responsibility in this team: 负责编码实现"));

        String externalPrompt = TeamPromptComposer.externalMemberPrompt("外部人设", TEAM, 7L);
        assertTrue(externalPrompt.contains("外部人设") && externalPrompt.contains("Your responsibility in this team: 负责后端核心模块编码"));

        String externalFallback = TeamPromptComposer.externalMemberPrompt("外部人设", TEAM, 6L);
        assertTrue(externalFallback.contains("Your responsibility in this team: 负责系统设计"));
    }

    @Test
    @DisplayName("职责段按角色区分：指挥者可委派，成员明确没有委派能力")
    void roleSectionsDifferByResponsibility() {
        String commander = TeamPromptComposer.commanderPrompt("人设", COMMANDER);
        assertTrue(commander.contains("### Commander Responsibilities"), "指挥者职责段");
        assertTrue(commander.contains("You are the team commander"));
        assertTrue(commander.contains("call_sub_agent"), "指挥者有委派能力");
        assertTrue(commander.contains(TEAM_RULES), "团队规则随提示词下发");
        assertFalse(commander.contains("### Member Responsibilities"), "指挥者不叫「团队成员」");

        String member = TeamPromptComposer.memberPrompt("人设", MEMBER, true);
        assertTrue(member.contains("### Member Responsibilities"), "成员职责段");
        assertTrue(member.contains("You do not have delegation capability"), "明确成员不能转派任务");
        assertTrue(member.contains(TEAM_RULES), "团队规则随提示词下发");
        assertFalse(member.contains("### Commander Responsibilities"), "成员没有主理人职责这一说");
    }

    @Test
    @DisplayName("成员提示词显式带出主理人 subSessionId：成员发信填 subSessionId，不必猜 id")
    void memberPromptCarriesCommanderSessionId() {
        String member = TeamPromptComposer.memberPrompt("人设", MEMBER, true);
        assertTrue(member.contains("send_mail_to_agent"), "成员可通过邮件补充通知");
        assertTrue(member.contains("the commander's subSessionId is 500"),
                "必须显式写出主理人 subSessionId，否则成员只能猜（send_mail_to_agent 的 subSessionId 是必填入参）");

        String memberWithoutCommander = TeamPromptComposer.memberPrompt("人设",
                new TeamContext(TEAM, 6L, null, TEAM_RULES), true);
        assertTrue(memberWithoutCommander.contains("the commander's subSessionId is not provided"), "缺主理人会话 id 时用占位文案，不产生 null 字面量");
    }

    @Test
    @DisplayName("主理人按阻塞返回值与协作产物收口，内部交付故障自行处理")
    void commanderOwnsDeliveryWithoutMemberMail() {
        String prompt = TeamPromptComposer.commanderPrompt("人设", COMMANDER);

        assertTrue(prompt.contains("Delegation is asynchronous and collaborative") && prompt.contains("continue other main-thread steps"));
        assertTrue(prompt.contains("Delivery notes and emails are not acceptance proof")
                && prompt.contains("verify actual artifacts and verification records in the workspace"));
        assertTrue(prompt.contains("list of modified files, self-check results (exact commands run and outcomes), and open items"));
        assertTrue(prompt.contains("inspect files and run checks yourself first"));
        assertTrue(prompt.contains("fill the gap yourself or re-delegate"));
        assertTrue(prompt.contains("When receiving a sub-task failure notice, immediately assess impact using the error details and existing artifacts"));
        assertTrue(prompt.contains("do not wait for other teammates to finish"));
        assertTrue(prompt.contains("confirm reverting breaks the regression test"));
        assertFalse(prompt.contains("wait for user decision to re-delegate"));
    }

    @Test
    @DisplayName("主理人的唤醒手段唯一锁定 call_sub_agent，禁止把邮件当唤醒/催办通道")
    void commanderWakesTeammatesOnlyThroughDelegation() {
        String prompt = TeamPromptComposer.commanderPrompt("人设", COMMANDER);

        assertTrue(prompt.contains("Use only `call_sub_agent` to start a new task or restart a finished teammate"),
                "唤醒手段必须唯一锁定在 call_sub_agent");
        assertTrue(prompt.contains("Do not use `send_mail_to_agent` to start tasks or repeatedly nudge"),
                "必须显式禁止把邮件当唤醒通道");
        assertTrue(prompt.contains("emails remain queued until it runs again"),
                "明确结束后的队员不会被邮件启动，再次运行才会读信");
        assertFalse(TeamPromptComposer.memberPrompt("人设", MEMBER, true)
                        .contains("Use only `call_sub_agent` to start a new task or restart a finished teammate"),
                "这条约束属于主理人职责，不得串到成员提示词里");
    }

    @Test
    @DisplayName("成员以落盘产物和验证记录交付，且禁止用邮件发送最终交付结果或完工通知")
    void memberDeliversArtifactsAndExplicitValidation() {
        String prompt = TeamPromptComposer.memberPrompt("人设", MEMBER, true);

        assertTrue(prompt.contains("list of modified files, self-check results (exact commands run and outcomes), and open items"));
        assertTrue(prompt.contains("the commander verifies actual artifacts"));
        assertTrue(prompt.contains("write artifacts and verification records to the workspace directory"));
        assertTrue(prompt.contains("Do not use `send_mail_to_agent` to send final delivery results or completion notices"));
        assertTrue(prompt.contains("Delivery notices are supplemental"));
        assertTrue(prompt.contains("explicitly report any checks not run"));
    }

    @Test
    @DisplayName("队员直接协调共享文件，无需通知主理人；主理人可向运行中的队员补充信息")
    void teamMailSupportsDirectCoordinationAndSupplementaryInformation() {
        String member = TeamPromptComposer.memberPrompt("人设", MEMBER, true);
        assertTrue(member.contains("same file") && member.contains("same workspace"));
        assertTrue(member.contains("reply to an email you received from that teammate"), "互发靠邮件注入文本里的 subSessionId 定位");
        assertTrue(member.contains("without notifying the commander"));
        assertTrue(member.contains("file paths, planned edit range, execution order, and handoff conditions"));
        assertTrue(member.contains("Emails between teammates do not notify or wake the commander"));
        assertTrue(member.contains("silence does not equal agreement"));
        assertTrue(member.contains("notify the commander only for unresolvable conflicts, scope changes, or blockers requiring commander decisions"));
        assertTrue(member.contains("The commander may also email supplemental requirements, constraints, or new findings"));

        String commander = TeamPromptComposer.commanderPrompt("人设", COMMANDER);
        assertTrue(commander.contains("send supplemental requirements, constraints, interface agreements, or new findings to a sub-session"));
        assertTrue(commander.contains("without notifying you"));
        assertTrue(commander.contains("send supplemental info with `send_mail_to_agent` targeting that lane's `subSessionId`"));
    }

    @Test
    @DisplayName("只读成员与可写成员共用同一份名单与邮件规范，只换身份、写入禁区与交付口径")
    void readOnlyMemberKeepsSharedWording() {
        String writable = TeamPromptComposer.memberPrompt("人设", MEMBER, true);
        String readOnly = TeamPromptComposer.memberPrompt("人设", MEMBER, false);

        String roster = TeamPromptComposer.teamRoster(TEAM, 6L, "(No other team members)");
        assertTrue(readOnly.contains(roster), "名单渲染必须与可写成员逐字一致");
        assertTrue(readOnly.contains("Emails between teammates do not notify or wake the commander"), "邮件协调规范不得因只读而缩水");
        assertTrue(readOnly.contains("The commander may also email supplemental requirements, constraints, or new findings"));
        assertTrue(readOnly.contains("the commander's subSessionId is 500"), "只读成员同样要能写信给主理人");

        assertTrue(readOnly.contains("read-only collaborating team member"), "身份段声明只读");
        assertTrue(readOnly.contains("nor write permissions"), "明确只读边界");
        assertTrue(readOnly.contains("for the commander to handle"), "写不了的事说清楚交给谁");
        assertFalse(readOnly.contains("write artifacts and verification records to the workspace directory"), "只读成员不得收到落盘要求");
        assertFalse(readOnly.contains("silence does not equal agreement"), "只读成员不存在抢写问题");

        assertTrue(writable.contains("write artifacts and verification records to the workspace directory"));
        assertFalse(writable.contains("nor write permissions"));
    }

    @Test
    @DisplayName("通用子代理话术：只读版不要求落盘，可写版要求产物进工作目录，均带主理人通信指引")
    void soloWorkerKeepsOneTemplate() {
        String writable = TeamPromptComposer.soloWorkerPrompt("人设", COMMANDER_SESSION_ID, true);
        String readOnly = TeamPromptComposer.soloWorkerPrompt("人设", COMMANDER_SESSION_ID, false);

        assertTrue(writable.contains("# Delivery Requirements"), "可写子代理按交付要求下发");
        assertTrue(writable.contains("Artifacts and verification records must be written to the workspace directory"));
        assertTrue(writable.contains("the delegator's subSessionId is 500"), "通用子代理必须拿到主理人 subSessionId");
        assertTrue(writable.contains("send_mail_to_agent"));
        assertTrue(writable.contains("Do not use `send_mail_to_agent` to send final delivery results or completion notices"));
        assertFalse(writable.contains("read-only permissions"));

        assertTrue(readOnly.contains("# Permission Boundaries and Delivery Requirements"), "只读子代理多一段权限边界");
        assertTrue(readOnly.contains("delegated read-only sub-agent"));
        assertTrue(readOnly.contains("the delegator's subSessionId is 500"));
        assertTrue(readOnly.contains("Do not use `send_mail_to_agent` to send final delivery results or completion notices"));
        assertTrue(readOnly.contains("for the delegator to persist"));
        assertFalse(readOnly.contains("Artifacts and verification records must be written to the workspace directory"));

        assertTrue(writable.startsWith("人设") && readOnly.startsWith("人设"), "人设保留");
    }

    @Test
    @DisplayName("人设保留、名单为空时有占位文案、null 团队不炸")
    void handlesEdgeCases() {
        assertTrue(TeamPromptComposer.commanderPrompt("我是人设", COMMANDER)
                .startsWith("我是人设"));
        assertTrue(TeamPromptComposer.memberPrompt("我是人设", MEMBER, true)
                .startsWith("我是人设"));

        assertTrue(TeamPromptComposer.commanderPrompt(null,
                        TeamContext.commander(List.of(), 5L, COMMANDER_SESSION_ID, TEAM_RULES))
                .contains("(No delegatable teammates available; complete the task yourself)"));
        assertTrue(TeamPromptComposer.memberPrompt(null, new TeamContext(null, 6L, COMMANDER_SESSION_ID, TEAM_RULES), true)
                .contains("(No other team members)"));
    }

    @Test
    @DisplayName("团队规则为空时给占位文案，不把 null 字面量送到模型面前")
    void blankRulesFallBackToPlaceholder() {
        String commander = TeamPromptComposer.commanderPrompt("人设",
                TeamContext.commander(TEAM, 5L, COMMANDER_SESSION_ID, null));
        String member = TeamPromptComposer.memberPrompt("人设",
                new TeamContext(TEAM, 6L, COMMANDER_SESSION_ID, "   "), true);

        assertTrue(commander.contains("### TEAM RULES\n" + "(No team rules provided)"), "null 规则归一为占位文案");
        assertTrue(member.contains("### TEAM RULES\n" + "(No team rules provided)"), "空白规则归一为占位文案");
        assertFalse(commander.contains("null"), "不产生 null 字面量");
        assertFalse(member.contains("null"), "不产生 null 字面量");
    }

    @Test
    @DisplayName("名单成员缺名字/责任与描述时用占位文案，不产生 null 字面量")
    void describesAgentWithPlaceholders() {
        AgentVO blank = new AgentVO();
        blank.setId(9L);

        String roster = TeamPromptComposer.teamRoster(List.of(TeamAgentVO.of(blank)), 5L, "（空）");

        assertTrue(roster.contains("- id: 9"));
        assertTrue(roster.contains("Unknown member"), "缺名字用占位文案");
        assertTrue(roster.contains("- responsibility: No responsibility provided"), "缺责任与描述用占位文案");
        assertFalse(roster.contains("null"), "不产生 null 字面量");
    }

    private static TeamAgentVO teamMember(Long id, String name, String description, String responsibility) {
        return TeamAgentVO.builder()
                .agentId(id)
                .responsibility(responsibility)
                .agent(agent(id, name, description))
                .build();
    }

    private static AgentVO agent(Long id, String name, String description) {
        AgentVO agent = new AgentVO();
        agent.setId(id);
        agent.setName(name);
        agent.setDescription(description);
        return agent;
    }
}
