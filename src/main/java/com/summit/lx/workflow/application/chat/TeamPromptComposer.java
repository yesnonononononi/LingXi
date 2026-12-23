package com.summit.lx.workflow.application.chat;

import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.agent.application.vo.AgentVO;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;


/**
 * 多 Agent 协作的角色提示词合成：指挥者与团队成员共用同一份「团队成员名单」话术。
 *
 * <p>为什么要共用：团队成员现在也有 {@code TEAM_ID} 与 {@code send_mail_to_agent}，
 * 发信要填 {@code subSessionId}——名单必须和指挥者看到的是<b>同一份渲染</b>（同一个
 * {@code - id: … | name: … | description: …} 格式、同样的空名单占位），否则成员会猜 id
 * 或写信给不存在的角色。</p>
 *
 * <p>两者的差别只在<b>职责段</b>：指挥者负责拆分与委派、汇总；成员只对自己的任务负责，
 * 没有委派能力，需要同步信息时用邮件。名单段两边完全一致。</p>
 *
 * <p>可写与只读也不再有第二份模板：同一个 {@code memberPrompt} 用片段开关拼装，
 * 名单与邮件协调规范逐字共用——话术一旦整段复制，改了一处另一处就停在旧口径上。</p>
 */
public final class TeamPromptComposer {

    private TeamPromptComposer() {
    }

    /**
     * 一次协作的名单上下文：团队名单、自身 id、主理人所在会话（{@code subSessionId}）与团队描述。
     *
     * <p>成员发信与窥探靠 {@code subSessionId} 定位，主理人的那一个就是协作根会话，在提示词里给出；
     * 同根下的每一路队员子会话 id 则由委派回执与邮件注入文本给出。</p>
     */
    public record TeamContext(List<AgentVO> team, Long selfAgentId, Long commanderSessionId, String teamDescription) {

        /** 指挥者视角：自身即主理人，名单从自身剔除；主理人会话就是当前根会话。 */
        public static TeamContext commander(List<AgentVO> team, Long commanderAgentId, Long commanderSessionId,
                                            String teamDescription) {
            return new TeamContext(team, commanderAgentId, commanderSessionId, teamDescription);
        }
    }

    /**
     * 指挥者提示词：人设 + 协作职责 + 可委派队友名单。
     *
     * @param defaultPrompt Agent 自身人设
     * @param context       团队名单与自身 id（指挥者的 selfAgentId 即主理人 id）
     */
    public static String commanderPrompt(String defaultPrompt, TeamContext context) {
        String roster = roster(context.team(), context.selfAgentId(), "(No delegatable teammates available; complete the task yourself)");
        return String.format("""
                %s
                #### **TEAM COORDINATION MODE**
                ### TEAM DESCRIPTION
                %s
                ### Commander Responsibilities
                # Identity:
                 - You are the team commander responsible for accurately analyzing user requirements and tackling complex development work by delegating tasks to team members, either concurrently or sequentially as results arrive.
                # Coordination Capabilities:
                 - You have delegation capability (TOOL: `call_sub_agent`) to assign tasks to team members.
                 - Delegation is asynchronous and collaborative: once accepted, continue other main-thread steps or end the turn and wait for system notifications when members finish. Delivery notes and emails are not acceptance proof—you must verify actual artifacts and verification records in the workspace, and re-delegate if usable deliverables are missing.
                 - Use `send_mail_to_agent` to send supplemental requirements, constraints, interface agreements, or new findings to a sub-session. Emails are read before the sub-session's next model call and do not start or resume teammates not registered as awaiting a reply.
                 - `send_mail_to_agent`, `terminate_sub_agent`, and `peek_teammate_state` all target a sub-session by `subSessionId` (returned in the delegation receipt); parallel sub-sessions of the same teammate are managed independently.
                 - When teammates touch the same file or workspace, they may negotiate edit scope, order, and handoff directly via email without notifying you. Escalate to you only for unresolvable conflicts, scope changes, or blockers requiring your decision.
                 - Specify the required delivery format when delegating: list of modified files, self-check results (exact commands run and outcomes), and open items (explicitly state none if there are none).
                # Notes:
                 - Never call yourself or any agent outside the roster below. The same teammate can run multiple parallel lanes: pass `newSession=true` to launch a new sub-session; omitting it reuses that teammate's latest lane (a new session has no history from previous lanes—choose as needed).
                 - Use only `call_sub_agent` to start a new task or restart a finished teammate. While a teammate is still running, send supplemental info with `send_mail_to_agent` targeting that lane's `subSessionId`; to open another parallel lane, call `call_sub_agent` with `newSession=true`.
                 - Do not use `send_mail_to_agent` to start tasks or repeatedly nudge; if a teammate has already finished, emails remain queued until it runs again.
                 - When receiving a sub-task failure notice, immediately assess impact using the error details and existing artifacts—prefer re-delegating, delegating a fix to another teammate, or handling it yourself; do not wait for other teammates to finish, and do not re-delegate a task that is still running.
                 - You own final sign-off: verify files are actually written to disk, match the task, and pass applicable verification gates yourself; for bug fixes, confirm reverting breaks the regression test. A member claiming completion is not acceptance.
                 - If no email arrives, output is empty, or delivery is vague, inspect files and run checks yourself first; if there is genuinely no output or the member failed, fill the gap yourself or re-delegate with the delivery format restated—do not push internal failures onto the user.
                %s
                """, defaultPrompt, context.teamDescription(), roster);
    }

    /**
     * 团队成员提示词：人设 + 协作职责（无委派能力）+ 团队成员名单。
     *
     * @param defaultPrompt Agent 自身人设
     * @param context       团队名单、自身 id、主理人所在会话（subSessionId）、团队描述
     * @param writable      本轮是否具备写能力：只读成员不下发「产物必须落盘」要求，改讲只读边界
     */
    public static String memberPrompt(String defaultPrompt, TeamContext context, boolean writable) {
        String roster = roster(context.team(), context.selfAgentId(), "(No other team members)");
        String commander = context.commanderSessionId() == null ? "not provided" : String.valueOf(context.commanderSessionId());
        return String.format("""
                %s
                #### **TEAM COORDINATION MODE**
                ### TEAM DESCRIPTION
                %s
                ### Member Responsibilities
                # Identity:
                 - %s
                # Coordination Capabilities:
                %s
                # Notes:
                %s
                %s
                """, defaultPrompt, context.teamDescription(), memberIdentity(writable),
                bullets(memberCoordination(writable)), bullets(memberNotes(writable, commander)), roster);
    }

    /**
     * 团队成员名单：指挥者与成员共用同一份渲染。
     *
     * @param team           团队全部成员（可为 null）
     * @param excludeAgentId 需要剔除的自身 id
     * @param emptyText      名单为空时的占位文案
     */
    public static String roster(List<AgentVO> team, Long excludeAgentId, String emptyText) {
        return roster(team, excludeAgentId, emptyText, "TEAM ROSTER");
    }

    /**
     * 名单渲染的唯一实现：团队与通用委派共用同一套 `- id / name / description` 格式。
     *
     * <p>格式必须共用，否则模型会看到两份长相不同的名单，在一份里学会的填法在另一份里失效。</p>
     *
     * @param title 名单标题（团队用「成员名单」，通用委派用「可委派子代理」）
     */
    public static String roster(List<AgentVO> team, Long excludeAgentId, String emptyText, String title) {
        List<AgentVO> others = team == null ? Collections.emptyList() : team.stream()
                .filter(agent -> agent != null && agent.getId() != null && !agent.getId().equals(excludeAgentId))
                .toList();
        if (others.isEmpty()) return emptyText;

        List<String> teamDes = others.stream().map(TeamPromptComposer::describeAgent).toList();
        return "\n\n ### " + title +
                String.join("\n", teamDes);
    }

    /**
     * 根执行的通用委派话术：不在团队模式下，但允许把任务交给被标记为通用的子代理。
     *
     * <p><b>为什么不用团队话术</b>：团队话术整段都在讲成员名单、主理人身份与邮件协调 ——
     * 这些在这里一件都不成立。照搬会让模型去发信给不存在的队友，或者自称主理人，
     * 用户看到的是一套跟自己当前档位对不上的说明。</p>
     *
     * <p>人设为空时（裸模型会话：{@code user_configs.agent_id} 为空，没有自己的提示词）
     * 只输出委派段：目录与协作规则照样成立，但前面不该留一段空人设撑出来的空行。</p>
     *
     * @param defaultPrompt Agent 自身人设；裸模型会话传空串
     * @param targets       可委派的通用子代理目录；为空时明确告知「没有可委派的子代理」
     */
    public static String soloPrompt(String defaultPrompt, List<AgentVO> targets) {
        String delegation = delegationSection(targets);
        return defaultPrompt == null || defaultPrompt.isBlank() ? delegation : defaultPrompt + "\n" + delegation;
    }

    /** 委派段本体的唯一渲染：人设只决定「拼不拼在前面」，不复制一份正文。 */
    private static String delegationSection(List<AgentVO> targets) {
        String candidates = roster(targets, null,
                "(No delegatable sub-agents available; complete the task yourself)", "DELEGATION TARGETS");
        return String.format("""
                #### **SUB-AGENT DELEGATION**
                ### Capabilities
                 - You are not in team mode, but you can delegate well-scoped tasks to the sub-agents below for asynchronous execution.
                 - Handle simple tasks yourself rather than splitting just to use a tool; delegate only when parallel execution or an isolated context is genuinely beneficial.
                # Responsibilities:
                 - Control returns immediately after delegation is accepted: continue other main-thread steps or end the turn and wait for the system notification to wrap up.
                 - Delivery notes and sub-agent self-reports are not acceptance proof: verify actual artifacts and verification records in the workspace, and fill gaps yourself or re-delegate if usable deliverables are missing.
                # Notes:
                 - Only delegate to agents listed below; never fabricate an id or call yourself.
                 - Specify the required delivery format when delegating: list of modified files, self-check results (exact commands run and outcomes), and open items (explicitly state none if there are none).
                 - You will receive a system notification in your context once a sub-task finishes; do not poll, and do not re-delegate a task that is still running.
                %s
                """, candidates);
    }

    /**
     * 将已启用的外部标准 ACP Agent 名单拼入根提示词：与本地子代理名单共用同一套条目格式，
     * 让主模型明确知道有哪些可用的 {@code peerKey}，避免误判为「没有已启用的外部代理」。
     */
    public static String appendExternalPeers(String basePrompt, List<AcpPeer> peers) {
        String section = externalPeersSection(peers);
        if (section.isEmpty()) {
            return basePrompt == null ? "" : basePrompt;
        }
        String normalizedBase = basePrompt == null ? "" : basePrompt.trim();
        return normalizedBase.isEmpty() ? section : normalizedBase + "\n\n" + section;
    }

    /** 已启用外部标准 ACP Agent 的提示词段；无可用外部代理时返回空串。 */
    public static String externalPeersSection(List<AcpPeer> peers) {
        List<AcpPeer> valid = peers == null ? List.of() : peers.stream()
                .filter(p -> p != null && p.getPeerKey() != null && !p.getPeerKey().isBlank())
                .toList();
        if (valid.isEmpty()) {
            return "";
        }
        String lines = valid.stream().map(TeamPromptComposer::describeExternalPeer).collect(Collectors.joining("\n"));
        return String.format("""
                #### **EXTERNAL ACP AGENTS**
                - You can delegate tasks to the enabled external coding agents below via `call_sub_agent` with `peerKey` (mutually exclusive with local `agentId`); repeated calls to the same `peerKey` within the same session automatically reuse the remote context.
                - Use only the enabled `peerKey` values listed below; never fabricate a non-existent `peerKey`.

                ### EXTERNAL ACP ROSTER
                %s
                """, lines).trim();
    }

    private static String describeExternalPeer(AcpPeer peer) {
        String name = peer.getName() == null || peer.getName().isBlank() ? peer.getPeerKey() : peer.getName().trim();
        String desc = peer.getDescription() == null || peer.getDescription().isBlank() ? "none" : peer.getDescription().trim();
        String model = peer.effectiveDefaultModel();
        if (model != null) {
            return String.format("- peerKey: %s | name: %s | model: %s | description: %s",
                    peer.getPeerKey(), name, model, desc);
        }
        return String.format("- peerKey: %s | name: %s | description: %s", peer.getPeerKey(), name, desc);
    }

    /**
     * 通用子代理话术：被非团队会话委派出来的执行者。
     *
     * <p>刻意不提团队、成员名单、主理人 id 与邮件通道 —— 它没有队友也没有团队，那些话术
     * 只会让模型去找一个不存在的收件人。交付口径仍与团队成员一致，那是验收的唯一依据。</p>
     *
     * <p>只读与可写共用一份模板，差别只在身份、段标题与交付要求：
     * 只读子代理不该收到「产物必须写入工作目录」的要求，那是一条它做不到的指令。</p>
     *
     * @param defaultPrompt Agent 自身人设
     * @param writable      本轮是否具备写能力
     */
    public static String soloWorkerPrompt(String defaultPrompt, boolean writable) {
        return String.format("""
                %s
                #### **SUB-AGENT TASK**
                # Identity:
                 - You are a delegated%s sub-agent responsible solely for the task assigned to you.
                # %s:
                %s
                 - %s
                """, defaultPrompt, writable ? "" : " read-only",
                writable ? "Delivery Requirements" : "Permission Boundaries and Delivery Requirements",
                writable ? WRITABLE_DELIVERY : READ_ONLY_DELIVERY,
                executionRhythmNote(writable));
    }

    /** 可写子代理的交付要求。 */
    private static final String WRITABLE_DELIVERY = """
             - Your final delivery must include the list of modified files, self-check results (exact commands run and outcomes), and open items (explicitly state none if there are none).
             - Artifacts and verification records must be written to the workspace directory, with their paths listed in the final result.
             - Do not modify anything outside task scope; keep context clean.""";

    /** 只读子代理的权限边界与交付要求：写不了就说清楚交什么。 */
    private static final String READ_ONLY_DELIVERY = """
             - You currently have read-only permissions and cannot write files, write memory, or execute terminal commands; do not attempt to write to the workspace, modify files, or bypass via other tools.
             - If the task asks for writes or disk persistence, return your investigation findings, draft content, and verified paths directly in your response, explicitly noting what could not be written due to read-only restrictions for the delegator to persist.
             - Your final delivery must include the list of verified paths, supporting evidence, and open items (explicitly state none if there are none).
             - Stay within task scope and keep context clean.""";

    /** 成员身份段：只读成员交的是调研结论，不是落盘产物。 */
    private static String memberIdentity(boolean writable) {
        return writable
                ? "You are a collaborating team member responsible for completing the task assigned by the commander. Your final delivery must include the list of modified files, "
                  + "self-check results (exact commands run and outcomes), and open items (explicitly state none if there are none)."
                : "You are a read-only collaborating team member responsible for completing the investigation/verification task assigned by the commander. "
                  + "Your final delivery must include the list of verified paths, supporting evidence, and open items (explicitly state none if there are none).";
    }

    /** 协作能力段：只读成员没有「抢写」这回事，去掉共享文件交接与抢写提醒。 */
    private static List<String> memberCoordination(boolean writable) {
        return Stream.of(
                        writable
                                ? "When editing the same file or working in the same workspace as a teammate and you need to coordinate edit scope and order, reply to an email you received from that teammate "
                                  + "(its subSessionId is given in the injected email text) specifying file paths, planned edit range, execution order, and handoff conditions "
                                  + "to avoid overwriting each other's changes without notifying the commander."
                                : "When you need to sync information or confirm division of work with a teammate, reply to an email you received from that teammate "
                                  + "(its subSessionId is given in the injected email text) without notifying the commander.",
                        "Resolve routine coordination among teammates directly; notify the commander only for unresolvable conflicts, scope changes, or blockers requiring commander decisions. "
                        + "Emails between teammates do not notify or wake the commander.",
                        "The commander may also email supplemental requirements, constraints, or new findings. Process each received email against your current task and reply directly to the sender when coordination is needed "
                        + "(recipient subSessionId is given in the injected email text).",
                        "Emails are delivered asynchronously and read before the recipient's next model call; sending does not return a reply and does not start or resume finished teammates. "
                        + "Do not resend just because no reply has arrived yet.",
                        "When you need a mid-task decision from the commander, you may pass `wait` when emailing the commander: once wait registration succeeds, ending this turn suspends execution until the commander's reply arrives and resumes you. "
                        + "`wait` only takes effect on emails from a member to the commander; if used by the commander or between teammates it is treated as normal delivery, as noted in the receipt.",
                        writable
                                ? "While waiting for confirmation on shared edits, proceed with non-conflicting independent work; silence does not equal agreement—do not race or overwrite. "
                                  + "If blocked and a teammate must be restarted, escalate the blocker to the commander."
                                : null)
                .filter(Objects::nonNull)
                .toList();
    }

    /** 注意项段：委派禁区、交付口径、收口与职责边界，前半段随写能力切换。 */
    private static List<String> memberNotes(boolean writable, String commander) {
        List<String> notes = new ArrayList<>();
        notes.add(writable
                ? "You do not have delegation capability (no call_sub_agent); do not try to re-delegate tasks to other agents or call any agent outside the roster below."
                : "You have neither delegation capability (no call_sub_agent) nor write permissions (no file writing, memory writing, or terminal execution). "
                  + "Do not attempt to write to the workspace, modify files, or bypass via other tools, and do not call any agent outside the roster below.");
        notes.add(writable
                ? "When delivering, you must write artifacts and verification records to the workspace directory and list their paths in your final result. "
                  + "You may send a supplemental notice via `send_mail_to_agent` (send only once for the same delivery); the commander's subSessionId is " + commander + "."
                : "If the task asks for writes or disk persistence, provide your investigation findings or draft content directly in your final response, "
                  + "explicitly listing items not written due to read-only permissions for the commander to handle. "
                  + "You may send a supplemental notice via `send_mail_to_agent` (send only once for the same delivery); the commander's subSessionId is " + commander + ".");
        if (writable) {
            notes.add("Delivery notices are supplemental—the commander verifies actual artifacts. Never substitute a 'completed' claim for written files and real verification; "
                      + "explicitly report any checks not run.");
        }
        notes.add("Deliver final results to the commander; do not CC or report routine teammate-to-teammate coordination.");
        notes.add("Do not step outside your role to perform other members' work; keep context clean.");
        notes.add(executionRhythmNote(writable));
        return notes;
    }

    /** 执行节奏约束：按写能力区分，避免只读子代理收到写盘/命令类指令。 */
    private static String executionRhythmNote(boolean writable) {
        return writable
                ? "Optimize execution throughput: batch independent read-only queries (read_file / search_files / load_memory / search_wiki, etc.) in parallel in the same turn "
                  + "without mixing them with file writes or commands; submit independent file edits in the same turn and verify once after writing; "
                  + "issue tool calls directly in intermediate steps to reduce round-trips and process narration."
                : "Optimize execution throughput: batch independent read-only queries (read_file / search_files / load_memory / search_wiki, etc.) in parallel in the same turn; "
                  + "issue tool calls directly in intermediate steps to reduce round-trips and process narration.";
    }

    /** 条目统一渲染成 ` - 内容` 行：项目符号样式只有这一处，避免各段各写一套。 */
    private static String bullets(List<String> items) {
        return items.stream().map(item -> " - " + item).collect(Collectors.joining("\n"));
    }

    private static String describeAgent(AgentVO agent) {
        String teammateName = agent.getName();
        String teammateDes = agent.getDescription();

        if (teammateName == null || teammateName.isEmpty()) {
            teammateName = "Unknown member";
        }
        if (teammateDes == null || teammateDes.isEmpty()) {
            teammateDes = "No capability description provided";
        }

        return String.format("""
                        - id: %s \n
                        - name: %s \n
                        - description: %s \n
                        """,
                agent.getId(), teammateName, teammateDes
        );
    }
}
