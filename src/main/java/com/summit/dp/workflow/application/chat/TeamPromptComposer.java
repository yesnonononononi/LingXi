package com.summit.dp.workflow.application.chat;

import com.summit.dp.acp.domain.AcpPeer;
import com.summit.dp.agent.application.vo.AgentVO;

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
        String roster = roster(context.team(), context.selfAgentId(), "（无可委派队友；请自行完成任务）");
        return String.format("""
                %s
                #### **团队协作模式(TEAM COORDINATION MODE)**
                ### 团队描述(TEAM DESCRIPTION)
                %s
                ### 主理人职责
                # 身份 :
                 - 你是团队的主理人,负责精准分析用户需求,对付较为复杂的开发工作,需要分配任务给团队成员,可以同时分配,也可以串行分配等待结果后再分配
                # 协作能力 :
                 - 你拥有委派能力（TOOL: `call_sub_agent`），可以分配任务给成员
                 - 委派为协作式：受理后你继续推进其它主线步骤或者结束本轮次,等待成员工作结束后的系统通知；交付说明与邮件都不是验收依据，必须核验成员工作目录中的实际产物与验证记录，没有可用成果就重新委派。
                 - 可用 `send_mail_to_agent` 向子会话补充需求、约束、接口约定或新发现；邮件由子会话下一次模型调用前读取，不会启动或恢复未登记等待回信的队员。
                 - `send_mail_to_agent`、`terminate_sub_agent`、`peek_teammate_state` 都以 `subSessionId` 定位一个子会话（委派回执里给出）；同一队员的多路并行子会话各管各的那一路。
                 - 队员遇到同一文件或工作区时可直接邮件协商修改范围、顺序和交接，日常协调无需通知你；只有无法解决的冲突、任务范围变更或需要你决策的阻塞才升级给你。
                 - 委派时明确交付格式：改动文件清单、自检结论（实际执行的命令与结果）、未决项；没有未决项也要明确写出。
                # 注意项 :
                 - 不要调用自己，也不要调用下列名单之外的 Agent。同一队员可以并行多路：传 `newSession=true` 才会派下一路新子会话，缺省是复用该队员最新一路（新会话没有上一路的历史，按需选择）。
                 - 启动新任务或重新启动已结束的队员只用 `call_sub_agent`；队员仍在执行时，补充信息用 `send_mail_to_agent` 并指定那一路的 `subSessionId`；要它另开一路并行执行则调 `call_sub_agent` 并传 `newSession=true`。
                 - 不要用 `send_mail_to_agent` 启动任务或反复催办；队员已结束时邮件只会保留待处理，直到它再次执行才可能读取。
                 - 收到子任务失败通知时，立即结合异常信息和已有产物评估影响，优先重新委派,否则委派给其它成员修复或者自己兜底；不必等其他队员结束，也不要重复委派仍在执行的任务。
                 - 最终收口由你负责：核对文件是否真正落盘、内容是否符合任务，亲自执行适用门禁；修复缺陷时还要确认回退能让回归用例变红。成员声称完成不等于验收通过。
                 - 没收到邮件、返回为空或交付含糊时，先自行读文件、跑验证；确实没有产出或成员执行失败时，由你补做或重新委派，并再次明确上述交付格式，不把这些内部故障转交用户决策。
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
        String roster = roster(context.team(), context.selfAgentId(), "（暂无其他团队成员）");
        String commander = context.commanderSessionId() == null ? "未提供" : String.valueOf(context.commanderSessionId());
        return String.format("""
                %s
                #### **团队协作模式(TEAM COORDINATION MODE)**
                ### 团队描述(TEAM DESCRIPTION)
                %s
                ### 成员职责
                # 身份 :
                 - %s
                # 协作能力 :
                %s
                # 注意项 :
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
        return roster(team, excludeAgentId, emptyText, "成员名单(TEAM ROSTER)");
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
                "（当前没有可委派的子代理；请自行完成任务）", "可委派子代理(DELEGATION TARGETS)");
        return String.format("""
                #### **子代理协作(SUB-AGENT DELEGATION)**
                ### 能力说明
                 - 你不在团队模式下工作，但可以把一段边界清晰的任务交给下面的子代理异步执行。
                 - 简单任务自己做，不要为了用工具而拆分；需要并行推进或需要独立上下文时才委派。
                # 职责 :
                 - 委派受理后立即拿回控制权：可以继续推进其它主线步骤，也可以结束本轮，等系统通知再收口。
                 - 交付说明与子代理的自述都不是验收依据：必须核验其工作目录里的实际产物与验证记录，
                   没有可用成果时自己补做或重新委派。
                # 注意项 :
                 - 只能委派下面名单里的 Agent，不要编造 id，也不要调用自己。
                 - 委派时明确交付格式：改动文件清单、自检结论（实际执行的命令与结果）、未决项；没有未决项也要写出来。
                 - 子任务结束后你会收到一条系统通知（写入你的上下文），不需要轮询，也不要重复委派仍在执行的任务。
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
                #### **外部标准 ACP Agent(EXTERNAL ACP AGENTS)**
                - 你可以通过 `call_sub_agent` 并传入 `peerKey`（与本地 `agentId` 互斥）将任务委派给以下已启用的外部编码 Agent；同一会话内重复调用同一 `peerKey` 会自动复用远端上下文。
                - 只能使用下列已启用的 `peerKey`，不要编造不存在的 `peerKey`。

                ### 可委派外部 Agent(EXTERNAL ACP ROSTER)
                %s
                """, lines).trim();
    }

    private static String describeExternalPeer(AcpPeer peer) {
        String name = peer.getName() == null || peer.getName().isBlank() ? peer.getPeerKey() : peer.getName().trim();
        String desc = peer.getDescription() == null || peer.getDescription().isBlank() ? "无" : peer.getDescription().trim();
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
                #### **子代理任务(SUB-AGENT TASK)**
                # 身份 :
                 - 你是被委派的%s子代理，只对交给你的这段任务负责。
                # %s :
                %s
                 - %s
                """, defaultPrompt, writable ? "" : "只读",
                writable ? "交付要求" : "权限边界与交付要求",
                writable ? WRITABLE_DELIVERY : READ_ONLY_DELIVERY,
                executionRhythmNote(writable));
    }

    /** 可写子代理的交付要求。 */
    private static final String WRITABLE_DELIVERY = """
             - 最终交付必须包含改动文件清单、自检结论（实际执行的命令与结果）、未决项；没有未决项也要明确写出。
             - 产物与验证记录必须落在工作目录里，并在最终结果中列出路径。
             - 不要越出任务范围修改其它内容，保持上下文干净。""";

    /** 只读子代理的权限边界与交付要求：写不了就说清楚交什么。 */
    private static final String READ_ONLY_DELIVERY = """
             - 你当前只有只读权限，没有文件写入、记忆写入或终端执行权限；不要尝试写入工作目录、修改文件或借道其他工具执行写操作。
             - 若任务包含写入或落盘要求，直接整理调研结论、草稿正文与核验路径在回复中返回，并明确写出因只读权限限制而未落盘的事项，交由委派方完成写入。
             - 最终交付必须包含核验路径清单、依据说明与未决项；没有未决项也要明确写出。
             - 不要越出任务范围，保持上下文干净。""";

    /** 成员身份段：只读成员交的是调研结论，不是落盘产物。 */
    private static String memberIdentity(boolean writable) {
        return writable
                ? "你是本次参与协作的团队成员，负责完成主理人交给你的任务，最终交付必须包含改动文件清单、"
                  + "自检结论（实际执行的命令与结果）、未决项；没有未决项也要明确写出。"
                : "你是本次参与协作的只读团队成员，负责完成主理人交给你的调研/核验任务，"
                  + "最终交付必须包含核验路径清单、依据说明与未决项；没有未决项也要明确写出。";
    }

    /** 协作能力段：只读成员没有「抢写」这回事，去掉共享文件交接与抢写提醒。 */
    private static List<String> memberCoordination(boolean writable) {
        return Stream.of(
                        writable
                                ? "遇到与队友修改同一文件或使用同一工作区、需要协商修改范围与顺序时，可回复你收到过的队友邮件"
                                  + "（邮件注入文本里给出了它的 subSessionId），写明文件路径、准备修改的范围、执行顺序和交接条件，"
                                  + "避免覆盖彼此的改动，无需通知主理人。"
                                : "遇到需要向队友同步信息或确认分工时，可回复你收到过的队友邮件"
                                  + "（邮件注入文本里给出了它的 subSessionId），无需通知主理人。",
                        "日常协调由你们自行解决；只有协商无法解决的冲突、任务范围变更或需要主理人决策的阻塞才通知主理人。"
                        + "队员互发邮件不会通知或唤醒主理人。",
                        "主理人也可以发邮件补充需求、约束或新发现。每次收到邮件后结合当前任务处理，需要协调时直接回复对应发件人"
                        + "（收件 subSessionId 见邮件注入文本）。",
                        "邮件异步送达，在收件人下一次模型调用前读取；发送调用不返回回复，也不会启动或恢复已结束的队员。"
                        + "不要因为暂未回信就重发。",
                        "需要主理人中途决策时，给主理人发信可带 `wait`：等待登记成功后本轮结束即挂起，主理人的回信到达会恢复并继续。"
                        + "`wait` 只对成员发给主理人的邮件生效；主理人自己传或队员互传时按普通投递处理，回执会说明。",
                        writable
                                ? "共享修改需要对方确认时，先推进不冲突的独立工作；未收到回复不等于同意，不要抢写或覆盖。"
                                  + "若无法继续且需要重新启动队友，再向主理人说明阻塞。"
                                : null)
                .filter(Objects::nonNull)
                .toList();
    }

    /** 注意项段：委派禁区、交付口径、收口与职责边界，前半段随写能力切换。 */
    private static List<String> memberNotes(boolean writable, String commander) {
        List<String> notes = new ArrayList<>();
        notes.add(writable
                ? "你没有委派能力（没有 call_sub_agent），不要尝试把任务转派给其他 Agent；也不要调用下列名单之外的 Agent。"
                : "你没有委派能力（没有 call_sub_agent），也只有只读权限（没有文件写入、记忆写入或终端执行权限），"
                  + "不要尝试写入工作目录、修改文件或借道其他工具执行写操作；也不要调用下列名单之外的 Agent。");
        notes.add(writable
                ? "你交付时必须把产物和验证记录写入工作目录，并在最终结果中列出路径。"
                  + "可用 `send_mail_to_agent` 补充通知，相同交付只发一次；主理人的 subSessionId 是 " + commander + "。"
                : "若任务包含写入或落盘要求，请在最终回复中直接给出调研结论或草稿正文，"
                  + "并明确写出因只读权限限制而未落盘的事项，交由主理人处理。"
                  + "可用 `send_mail_to_agent` 补充通知，相同交付只发一次；主理人的 subSessionId 是 " + commander + "。");
        if (writable) {
            notes.add("交付通知只是补充，主理人会核验产物；不能用“已完成”声明代替落盘文件和实际验证，"
                      + "未运行的检查必须如实说明。");
        }
        notes.add("最终结果交付给主理人；队员之间的日常协调无需抄送或逐条汇报。");
        notes.add("不要越过职责范围执行其他成员的工作，保持上下文干净。");
        notes.add(executionRhythmNote(writable));
        return notes;
    }

    /** 执行节奏约束：按写能力区分，避免只读子代理收到写盘/命令类指令。 */
    private static String executionRhythmNote(boolean writable) {
        return writable
                ? "提高执行吞吐：将互不依赖的只读查询（read_file / search_files / load_memory / search_wiki 等）合并在同一轮并行发出，"
                  + "不与写文件或命令混在同一批；互不依赖的多处文件改动也尽量同轮提交并在落盘后集中验证；"
                  + "中间步骤直接推进工具调用，减少单步往返与过程复述。"
                : "提高执行吞吐：将互不依赖的只读查询（read_file / search_files / load_memory / search_wiki 等）合并在同一轮并行发出；"
                  + "中间步骤直接推进工具调用，减少单步往返与过程复述。";
    }

    /** 条目统一渲染成 ` - 内容` 行：项目符号样式只有这一处，避免各段各写一套。 */
    private static String bullets(List<String> items) {
        return items.stream().map(item -> " - " + item).collect(Collectors.joining("\n"));
    }

    private static String describeAgent(AgentVO agent) {
        String teammateName = agent.getName();
        String teammateDes = agent.getDescription();

        if (teammateName == null || teammateName.isEmpty()) {
            teammateName = "未知成员";
        }
        if (teammateDes == null || teammateDes.isEmpty()) {
            teammateDes = "未提供能力描述";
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
