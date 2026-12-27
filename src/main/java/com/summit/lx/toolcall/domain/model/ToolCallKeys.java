package com.summit.lx.toolcall.domain.model;

/**
 * {@code tool_call} 各 JSON 载荷（{@code content} / {@code raw_input} / {@code raw_output} /
 * {@code meta_data}）的键名单一真源。
 *
 * <p><b>为什么集中：</b>这些键名同时被写侧（{@code ToolCallConverter}）与读侧
 * （卡片形态判别 {@code kind}、命令审批快照解析、计划附件渲染）使用，前端也靠
 * {@code content.kind} 判别卡片形态、后端靠 {@code raw_output.outcome} 判结论。
 * 散落裸字符串时改一处会静默漂移、编译期无感；集中后写读两侧引用同一常量。</p>
 *
 * <p><b>不覆盖的范围：</b>已执行的迁移脚本 {@code db/manual/20260927_tool_call_refactor.sql}
 * 里还有一份等价手写，属历史迁移契约，保持原样不引用本类（改它会让已建库与新脚本不一致）。</p>
 */
public final class ToolCallKeys {

    private ToolCallKeys() {
    }

    // ------------------------------------------------------------------
    // content：多态卡片载荷
    // ------------------------------------------------------------------

    /** 卡片形态判别键（PLAN / CHOICE / COMMAND / FILE_WRITE / BROWSER）。 */
    public static final String KIND = "kind";

    /** PLAN 卡片：标题。 */
    public static final String TITLE = "title";
    /** PLAN 卡片：可选摘要。 */
    public static final String SUMMARY = "summary";
    /** PLAN 卡片：正文。 */
    public static final String TEXT = "text";
    /** PLAN 卡片：内嵌待拍板项数组。 */
    public static final String DECISIONS = "decisions";
    /** PLAN 卡片：待拍板项唯一标识。 */
    public static final String ID = "id";

    /** CHOICE 卡片：问题。 */
    public static final String QUESTION = "question";
    /** CHOICE 卡片：候选选项数组。 */
    public static final String OPTIONS = "options";

    /** COMMAND 卡片：原始命令。 */
    public static final String COMMAND = "command";
    /** COMMAND 卡片：工作目录。 */
    public static final String WORK_DIR = "workDir";
    /** COMMAND 卡片：目标 shell 名。 */
    public static final String SHELL = "shell";
    /** COMMAND 卡片：工作空间 id。 */
    public static final String WORKSPACE_ID = "workspaceId";
    /** COMMAND 卡片：执行意图，从模型 args 提取后提到载荷顶层，供审批卡直接展示。 */
    public static final String INTENTION = "intention";

    /** FILE_WRITE 卡片：待改动的目标路径（模型原始 arg，未做解析）。 */
    public static final String PATH = "path";

    /** BROWSER 卡片：待批准的敏感动作名（填写网页内容 / 执行页面脚本），审批卡直接展示。 */
    public static final String BROWSER_ACTION = "action";
    /** BROWSER 卡片：动作目标摘要（目标元素描述或脚本正文），审批卡正文字段。 */
    public static final String BROWSER_TARGET = "target";

    /** BROWSER_WAIT_USER 卡片：提示用户在内置浏览器内完成的手工操作指令。 */
    public static final String INSTRUCTION = "instruction";
    /** BROWSER_WAIT_USER 卡片：可选目标标签页标识。 */
    public static final String TAB_ID = "tabId";

    // ------------------------------------------------------------------
    // raw_input：输入载荷
    // ------------------------------------------------------------------

    /** 模型下发的工具参数。 */
    public static final String ARGS = "args";

    // ------------------------------------------------------------------
    // raw_output：输出载荷
    // ------------------------------------------------------------------

    /** 结论（SUCCEEDED / FAILED / REJECTED / CANCELLED / ...）。 */
    public static final String OUTCOME = "outcome";
    /** 用户答复原文（PLAN / CHOICE 批准时）。 */
    public static final String ANSWER = "answer";
    /** PLAN 卡片：用户提交的待拍板项答案映射（decisionId -> answer）。 */
    public static final String DECISION_ANSWERS = "decisionAnswers";
    /** 决策落定时间。 */
    public static final String DECIDED_AT = "decidedAt";
    /** 命令标准输出（APPROVED / SUCCEEDED）。 */
    public static final String STDOUT = "stdout";
    /** 命令输出 / 错误输出（FAILED / TIMED_OUT / EXECUTE 直通）。 */
    public static final String OUTPUT = "output";
    /** 取消或拒绝原因。 */
    public static final String REASON = "reason";

    // ------------------------------------------------------------------
    // meta_data：扩展元数据
    // ------------------------------------------------------------------

    /** 元数据根节点。 */
    public static final String META = "_meta";
    /** 载荷 schema 版本。 */
    public static final String SCHEMA_VERSION = "schemaVersion";
    /** 派生此次调用的执行 id（写字符串）。 */
    public static final String EXECUTION_ID = "executionId";
    /** 原始工具名。 */
    public static final String TOOL_NAME = "toolName";

    /**
     * 文件编辑区间：{@code {oldStartLine, oldEndLine, newStartLine, newEndLine, recordId}}。
     *
     * <p>行号 {@code 0} 表示该侧不存在（纯插入无旧行、纯删除无新行）。落库是为了让历史消息
     * 也能按行渲染 diff —— 事件里带一次就没了。</p>
     */
    public static final String FILE_EDIT = "fileEdit";

    /** {@link #FILE_EDIT} 允许的字段，写读两侧共用；多出来的键不写。{@code ranges} 只在多处编辑时出现。 */
    public static final java.util.List<String> FILE_EDIT_KEYS = java.util.List.of(
            "oldStartLine", "oldEndLine", "newStartLine", "newEndLine", "recordId", "ranges");

    /** {@code fileEdit.ranges} 每一项允许的行号字段。 */
    public static final java.util.List<String> EDIT_RANGE_KEYS = java.util.List.of(
            "oldStartLine", "oldEndLine", "newStartLine", "newEndLine");

    /**
     * 命令执行摘要：{@code {exitCode, truncated}}。
     *
     * <p>退出码只到框架层（{@code ToolExecuteResult.exitCode}），前端拿不到；工具本身也没把退出码
     * 写进 {@code toolOutput} 的机器可读位置（那段文本是给模型读的，不能改成 JSON）。所以要落库。</p>
     *
     * <p>超时分支刻意<b>不</b>写本键：超时不是「跑完了」，给前端一个缺失的退出码会被误读成 0。</p>
     */
    public static final String COMMAND_OUTPUT = "commandOutput";

    /** {@link #COMMAND_OUTPUT} 允许的字段，写读两侧共用。 */
    public static final java.util.List<String> COMMAND_OUTPUT_KEYS = java.util.List.of("exitCode", "truncated");

    /** 外部工具来源摘要：{@code {source: "ACP"}}，用于显式标识外部 ACP 工具调用，供展示策略判定。 */
    public static final String EXTERNAL_SOURCE = "externalSource";
    /** {@link #EXTERNAL_SOURCE} 的来源键名。 */
    public static final String SOURCE = "source";
    /** 外部 ACP 协议来源标识值。 */
    public static final String SOURCE_ACP = "ACP";
    /** {@link #EXTERNAL_SOURCE} 允许写入的字段。 */
    public static final java.util.List<String> EXTERNAL_SOURCE_KEYS = java.util.List.of(SOURCE);

    /**
     * 工具自报结构化摘要的落库白名单：{@code _meta} 下允许出现的工具键。
     *
     * <p><b>为什么要有这份名单：</b>事件元数据里混着 {@code sessionId} / {@code turnId} 等归属键，
     * 整体落库会把执行归属写进展示载荷；只有这里列出的键才是「工具自报、可展示」的。</p>
     *
     * <p><b>加第三个键的成本：</b>本常量加一项 + {@link #TOOL_META_FIELDS} 加一项 + 工具侧往
     * {@code toolMetaData} 里塞一个 Map，读写两侧都不必再改。</p>
     */
    public static final java.util.List<String> TOOL_META_KEYS =
            java.util.List.of(FILE_EDIT, COMMAND_OUTPUT, EXTERNAL_SOURCE);

    /** 每个工具自报键允许写入的字段；白名单外的字段不落库（正文类字段一律挡住）。 */
    public static final java.util.Map<String, java.util.List<String>> TOOL_META_FIELDS =
            java.util.Map.of(
                    FILE_EDIT, FILE_EDIT_KEYS,
                    COMMAND_OUTPUT, COMMAND_OUTPUT_KEYS,
                    EXTERNAL_SOURCE, EXTERNAL_SOURCE_KEYS);
}
