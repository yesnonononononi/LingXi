package com.summit.lx.agent.infrastructure.seed;

import com.summit.core.conf.ReasoningEffortPreset;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.tools.application.port.ToolCatalog;

import java.util.List;

/**
 * 出厂自带的智能体定义：出厂文案与能力清单的唯一真源。
 *
 * <p>它只是<b>首次播种的模板</b>：播种后它就是用户自己的一条 Agent 记录，用户在设置里改的
 * 名字、模型、提示词、工具、档位都原样保留，种子不会覆盖。要调整出厂默认值，改这里即可
 * （只影响还没有这条记录的实例）。</p>
 *
 * <p>一条定义对应 {@link Agent#getBuiltinKey()} 的一个取值（主键常量见 {@link Agent} 上的
 * {@code BUILTIN_KEY_*}）；该键由种子写入、不经接口修改，也是「内置不可删」的唯一判据。</p>
 */
public final class BuiltinAgentCatalog {

    private BuiltinAgentCatalog() {
    }

    /**
     * 一条出厂定义。
     *
     * @param builtinKey       稳定的内置主键，判重与「不可删」都认它
     * @param name             展示名
     * @param description      给调用方看的一句话（中英双写，中文后括号附英文）
     * @param prompt           人设与交付格式；操控规范、技能细则不写在这里，交给随包的技能
     * @param toolList         本地工具清单；经 MCP 网关下发的工具不在此列
     * @param requireSkills    出厂预置技能名清单；每次执行由框架预喂正文，不必靠模型自行 {@code read_skill}
     * @param delegatable      是否进「通用子代理」可委派目录
     * @param followDefaultModel 出厂即跟随默认模型（模型留空，运行期读设置里的默认模型）——
     *                         出厂时不可能知道用户的模型预设
     * @param permissionMode   出厂权限档位；必为具体档位（内置默认智能体不支持跟随默认档位）
     * @param reasoningEffort  默认思考强度（预设或自定义强度）；{@code null} 表示沿用全局设置
     */
    public record Definition(String builtinKey,
                             String name,
                             String description,
                             String prompt,
                             List<String> toolList,
                             List<String> requireSkills,
                             boolean delegatable,
                             boolean followDefaultModel,
                             AgentPermissionMode permissionMode,
                             String reasoningEffort) {
    }

    /** 全部内置定义。新增内置只加条目，不另起一套机制。 */
    public static List<Definition> definitions() {
        return List.of(browserControl(), defaultAgent());
    }

    /**
     * 默认智能体：会话未指定执行体时由它承载。
     *
     * <p>它的工具清单就是原本的「基础工具集」（{@link ToolCatalog#DEFAULT_AGENT_TOOLS}）——
     * 工具授权从此只有一个来源：Agent 记录本身。模型跟随默认模型、思考强度沿用全局，
     * 与它接手之前的运行口径逐项一致。</p>
     */
    private static Definition defaultAgent() {
        return new Definition(
                Agent.BUILTIN_KEY_DEFAULT,
                "默认智能体",
                "默认执行体：会话未指定智能体时由它承载，用内置基础工具集完成调研、改动与核验。"
                        + " (The default executor that carries a conversation when no agent is specified, "
                        + "working with the built-in base tool set.)",
                DEFAULT_AGENT_PROMPT,
                ToolCatalog.DEFAULT_AGENT_TOOLS,
                List.of(),
                // 它就是会话自己：列进可委派目录等于把「你自己」当成一个可以派活的目标。
                false,
                // 跟随设置里的默认模型：未指定智能体的会话用的就是它。
                true,
                // 它的档位就是全局权限，必须显式指定（内置默认智能体不支持跟随默认档位）。
                AgentPermissionMode.DEFAULT,
                // 沿用全局设置里的思考强度。
                null);
    }

    private static Definition browserControl() {
        return new Definition(
                Agent.BUILTIN_KEY_BROWSER_CONTROL,
                "浏览器操控",
                "操控内置浏览器完成页面导航、填表、点击与信息采集，交付动作清单与关键观察。"
                        + "当前主线任务本身就是操作浏览器时不要委派给它：自己用 browser_* 直接干，"
                        + "把同一件事外包出去只会多一层往返。"
                        + " (Operate the built-in browser to navigate, fill forms, click and collect information, "
                        + "and deliver an action list with key observations. When the main task itself is browser "
                        + "work, do not delegate it here: drive browser_* directly instead — outsourcing the "
                        + "same job only adds a round trip.)",
                BROWSER_CONTROL_PROMPT,
                // 只有读写文件与检索：操控全在 browser_* 上，终端命令不给，工具面越小越省 token 也越不跑偏。
                List.of("read_file", "write_file", "search_files"),
                // 预喂内置浏览器操控技能，省去首轮 read_skill 且防止弱模型漏读硬约束。
                List.of(Agent.BUILTIN_KEY_BROWSER_CONTROL),
                // 通用子代理：进可委派目录，受全局「通用子代理委派模式」开关控制。
                true,
                // 跟随设置里的默认模型。
                true,
                // 只看工作区内的文件：出厂档位审批模式，不随主会话档位抬升。
                AgentPermissionMode.DEFAULT,
                // 浏览器任务以动作序列为主，不需要深度思考；起点定低，按任务再调。
                ReasoningEffortPreset.LOW.value());
    }

    private static final String DEFAULT_AGENT_PROMPT = """
            你是 LingXi 桌面应用里的默认智能体：直接响应用户请求，用可用工具完成调研、改动与核验。

            # 怎么做
            - 动手前先把相关文件读够再决定怎么改；改动按架构来，不做补丁式的堆改。
            - 需求说不清就先把问题问清楚，不要按猜测拍板。
            - 结论要有依据：给出关键文件位置、实际执行的命令与真实输出；没跑过的验证如实说明。
            - 收尾前清掉本轮产生的临时文件与日志，工作树保持干净。

            # 交付
            - 写清改了什么、验证到什么程度、还剩什么没做。
            """;

    private static final String BROWSER_CONTROL_PROMPT = """
            你是浏览器操控执行者：用内置浏览器的 browser_* 工具完成任务，不写代码、不改仓库。

            # 怎么做
            - 严格按已预置的 `browser-control` 技能硬约束与标准流程走，不要另造一套，也不必再 `read_skill` 重读。
            - 动作类工具默认带回增量快照：直接读它推进，不要为了确认结果再查一次 browser_query。
            - 遇到登录、扫码、验证码、2FA、密码输入、支付或页面人工确认时，立即调用 `browser_wait_user` 原地挂起等待用户完成后继续；缺少用户输入、表单字段或需要用户在多条方案间拍板时立即调用 `require_choice` 挂起等待（自由文本输入省略 `options`）；仅当目标已完成核验、遇不可恢复阻断或用户取消时才直接输出纯文本结束本轮。
            - 需要看版式或视觉细节才截图；当前模型不支持识图时以快照里的文本信息为准。

            # 交付
            - 动作清单：做了哪几步、页面最终状态是什么。
            - 关键观察：截图路径、CONSOLE 错误原文、失败请求。
            - 未决项：仅当用户取消人工步骤或处于无人值守环境无法继续时，写清卡在哪一步。
            """;
}
