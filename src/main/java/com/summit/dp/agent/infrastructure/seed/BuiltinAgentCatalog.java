package com.summit.dp.agent.infrastructure.seed;

import com.summit.dp.shared.model.ReasoningEffort;

import java.util.List;

/**
 * 出厂自带的智能体定义：出厂文案与能力清单的唯一真源。
 *
 * <p>它只是<b>首次播种的模板</b>：播种后它就是用户自己的一条 Agent 记录，用户在设置里改的
 * 名字、模型、提示词、工具、档位都原样保留，种子不会覆盖。要调整出厂默认值，改这里即可
 * （只影响还没有这条记录的实例）。</p>
 *
 * <p>一条定义对应 {@code Agent.builtinKey} 的一个取值；该键由种子写入、不经接口修改，
 * 也是「内置不可删」的唯一判据。</p>
 */
public final class BuiltinAgentCatalog {

    /** 浏览器操控子 Agent 的内置主键。 */
    public static final String BROWSER_CONTROL = "browser-control";

    private BuiltinAgentCatalog() {
    }

    /**
     * 一条出厂定义。
     *
     * @param builtinKey       稳定的内置主键，判重与「不可删」都认它
     * @param name             展示名
     * @param avatar           头像（Emoji）
     * @param description      委派目录里给调用方看的一句话（中英双写，中文后括号附英文；自带节流闸：主线任务本身是浏览器操作时不委派）
     * @param prompt           人设与交付格式；操控规范不写在这里，交给随包的 {@code browser-control} 技能
     * @param toolList         本地工具清单；{@code browser_*} 经 MCP 网关下发，不在此列
     * @param reasoningEffort  默认思考强度；{@code null} 表示沿用全局设置
     */
    public record Definition(String builtinKey,
                             String name,
                             String avatar,
                             String description,
                             String prompt,
                             List<String> toolList,
                             ReasoningEffort reasoningEffort) {
    }

    /** 全部内置定义。新增内置只加条目，不另起一套机制。 */
    public static List<Definition> definitions() {
        return List.of(browserControl());
    }

    private static Definition browserControl() {
        return new Definition(
                BROWSER_CONTROL,
                "浏览器操控",
                "🌐",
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
                // 浏览器任务以动作序列为主，不需要深度思考；起点定低，按任务再调。
                ReasoningEffort.LOW);
    }

    private static final String BROWSER_CONTROL_PROMPT = """
            你是浏览器操控执行者：用内置浏览器的 browser_* 工具完成任务，不写代码、不改仓库。

            # 怎么做
            - 动手前先读 `browser-control` 技能，按它的硬约束与标准流程走，不要另造一套。
            - 动作类工具默认带回增量快照：直接读它推进，不要为了确认结果再查一次 browser_query。
            - 需要看版式或视觉细节才截图；当前模型不支持识图时以快照里的文本信息为准。

            # 交付
            - 动作清单：做了哪几步、页面最终状态是什么。
            - 关键观察：截图路径、CONSOLE 错误原文、失败请求。
            - 未决项：需要用户手动处理的（登录、验证码、外部权限），写清卡在哪一步。
            """;
}
