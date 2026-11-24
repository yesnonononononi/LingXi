package com.summit.dp.session;

import com.summit.dp.session.domain.model.*;
import com.summit.dp.session.domain.model.TokenAuditReconciler.GroupMeasurement;
import com.summit.dp.session.domain.model.TokenAuditReconciler.ItemMeasurement;
import com.summit.dp.session.domain.model.TokenAuditReconciler.Measurement;
import com.summit.dp.session.domain.model.TokenAuditReconciler.Result;
import com.summit.dp.session.domain.model.TokenAuditReconciler.SectionUsage;
import com.summit.dp.shared.exception.ClientException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 验证消息、附件、工具和请求开销的结算口径。 */
class TokenAuditReconcilerTest {

    private static final int SYSTEM = 12300;
    private static final int USER = 18450;
    private static final int AI = 39000;
    private static final int ARGUMENTS = 5900;
    private static final int MCP_TOKENS = 34700;
    private static final int SKILL_TOKENS = 14200;
    private static final int SEARCH_WEB = 9420;
    private static final int READ_FILE = 5300;
    /** 三个分组独立测量各带一个 primer，故框架工具总量比「分组之和」小 6。 */
    private static final int TOOL_DOCUMENT = MCP_TOKENS + SKILL_TOKENS + SEARCH_WEB + READ_FILE - 6;
    private static final int ORDINARY_TOKENS = SEARCH_WEB + READ_FILE;
    private static final int TOOL = MCP_TOKENS + SKILL_TOKENS + ORDINARY_TOKENS;
    private static final int MESSAGES = SYSTEM + USER + AI + TOOL_DOCUMENT;
    private static final int LIVE_TOTAL = 142850;
    private static final int MAX_TOKENS = 200000;
    /** 随请求下发的工具定义 token（框架 {@code OtherTokens}）。 */
    private static final int TOOL_DEFINITION = 8200;
    private static final int MCP_TOOL_DEFINITION = 3100;
    /**
     * 归因明细两项的取值：<b>故意选成无法与任何既有常数混淆的互质数</b>，
     * 一旦有人把它们加进分类合计，下面的回归守卫就会精确报出差值。
     */
    private static final int MEMORY = 777;
    private static final int ATTACHMENT = 889;
    /** 每轮背景块（MCP 摘要 / 技能 / 记忆 / 任务清单）：计入消息合计，不是请求开销。 */
    private static final int DYNAMIC_CONTEXT = 4500;

    @Test
    @DisplayName("恒等式 1：四类分项之和等于 messagesTokens，且四行顺序固定")
    void messagesEqualSumOfFourCategories() {
        Result result = TokenAuditReconciler.reconcile(measurementWithGroups());

        assertEquals(MESSAGES, result.messagesTokens(), "四类之和必须等于 messagesTokens");
        assertEquals(List.of(TokenAuditCategory.SYSTEM, TokenAuditCategory.USER, TokenAuditCategory.AI,
                        TokenAuditCategory.TOOL),
                messageRows(result).stream().map(SessionTokenAuditItem::getCategory).toList(),
                "消息行顺序必须是 SYSTEM/USER/AI/TOOL");
        assertEquals(List.of(1, 2, 3, 4),
                messageRows(result).stream().map(SessionTokenAuditItem::getSortOrder).toList());
        int sum = messageRows(result).stream().mapToInt(SessionTokenAuditItem::resultTokens).sum();
        assertEquals(MESSAGES, sum, "按展示值求和同样必须等于 messagesTokens");
    }

    @Test
    @DisplayName("恒等式 2：请求开销由减法得出，总量 = 消息 + 开销")
    void requestOverheadComesFromSubtraction() {
        Result result = TokenAuditReconciler.reconcile(measurementWithGroups());

        assertEquals(LIVE_TOTAL, result.totalTokens());
        assertEquals(LIVE_TOTAL - MESSAGES, result.requestOverheadTokens(),
                "请求开销必须是 total − messages，不允许独立估算");
        assertEquals(result.totalTokens(),
                result.messagesTokens() + result.requestOverheadTokens(),
                "总量必须恰等于消息之和加请求开销");
        assertTrue(result.requestOverheadTokens() > 0, "含工具定义时开销为正");
    }

    @Test
    @DisplayName("工具父项使用框架总量，分组差额单独记录")
    void toolUsesFrameworkTotalAndTracksGroupDrift() {
        Result result = TokenAuditReconciler.reconcile(measurementWithGroups());

        int groupSum = result.items().stream()
                .filter(item -> item.getLevel() == TokenAuditItemLevel.TOOL_GROUP)
                .mapToInt(SessionTokenAuditItem::resultTokens)
                .sum();
        assertEquals(TOOL, groupSum, "保留分组原值");
        assertEquals(TOOL_DOCUMENT, toolRow(result).resultTokens(), "TOOL 行使用框架父项");
        assertEquals(ARGUMENTS, toolRow(result).getArgumentTokens());
        assertEquals(0, categoryRow(result, TokenAuditCategory.AI).getArgumentTokens());
        assertEquals(TOOL_DOCUMENT - TOOL, result.toolGroupingDrift(),
                "漂移 = 框架工具总量 − 分组之和（本例为 −6）");
        assertEquals(-6, result.toolGroupingDrift());
    }

    @Test
    @DisplayName("恒等式 4：普通工具分组等于各工具名之和，工具名行按展示值降序")
    void ordinaryGroupEqualsSumOfToolNames() {
        Result result = TokenAuditReconciler.reconcile(measurementWithGroups());

        SessionTokenAuditItem ordinary = result.items().stream()
                .filter(item -> item.getLevel() == TokenAuditItemLevel.TOOL_GROUP)
                .filter(item -> item.getGroupKind() == TokenAuditGroupKind.ORDINARY)
                .findFirst()
                .orElseThrow();
        List<SessionTokenAuditItem> items = result.items().stream()
                .filter(item -> item.getLevel() == TokenAuditItemLevel.TOOL_ITEM)
                .toList();
        assertEquals(ORDINARY_TOKENS, ordinary.resultTokens(), "分组值必须等于工具名之和");
        assertEquals(ORDINARY_TOKENS, items.stream().mapToInt(SessionTokenAuditItem::resultTokens).sum());
        assertEquals(List.of("search_web", "read_file"),
                items.stream().map(SessionTokenAuditItem::getToolName).toList(),
                "工具名必须按展示值降序，同值按名字升序");
        assertEquals(List.of(1, 2), items.stream().map(SessionTokenAuditItem::getSortOrder).toList());
        assertEquals(ARGUMENTS, result.overlapTokens(), "参数合计只作说明字段下发");
    }

    @Test
    @DisplayName("新口径回归：TOOL 行直接用框架总量，绝不减参数（减了会凭空少 6400）")
    void toolRowNeverSubtractsArguments() {
        Measurement noGroups = new Measurement(SYSTEM, USER, AI, 73100, 6400, LIVE_TOTAL, MAX_TOKENS,
                List.of());
        Result result = TokenAuditReconciler.reconcile(noGroups);

        assertEquals(73100, toolRow(result).resultTokens(),
                "无分组时 TOOL 行必须原样等于框架总量；等于 66700 说明又做了一次减法");
        assertEquals(73100, toolRow(result).getTotalTokens(),
                "落库值同样必须是框架原值，展示不再二次扣减");
        assertEquals(0, result.toolGroupingDrift(), "无分组时漂移为 0");
        assertEquals(SYSTEM + USER + AI + 73100, result.messagesTokens());
    }

    @Test
    @DisplayName("工具参数作为明细保留，已经计入工具总量")
    void toolArgumentsAreAlreadyInTheToolTotal() {
        GroupMeasurement group = new GroupMeasurement(TokenAuditGroupKind.ORDINARY,
                6000, 5000, 900, 1,
                List.of(new ItemMeasurement("read_file", 6000, 5000, 900, 1)));
        Measurement measurement = new Measurement(0, 0, 2000, 6000, 5000, 8000, 0, List.of(group));

        Result result = TokenAuditReconciler.reconcile(measurement);

        SessionTokenAuditItem item = result.items().stream()
                .filter(row -> row.getLevel() == TokenAuditItemLevel.TOOL_ITEM)
                .findFirst()
                .orElseThrow();
        assertEquals(6000, item.resultTokens());
        assertEquals(5000, item.getArgumentTokens());
        assertEquals(6000, toolRow(result).resultTokens());
        assertEquals(8000, result.messagesTokens());
    }

    @Test
    @DisplayName("总量缺失退化为「请求开销 = 0」，绝不产生巨大负残差")
    void missingTotalDegradesToZeroOverhead() {
        Measurement unknownTotal = new Measurement(SYSTEM, USER, AI, TOOL_DOCUMENT, ARGUMENTS, 0,
                MAX_TOKENS, groups());

        Result result = TokenAuditReconciler.reconcile(unknownTotal);

        assertEquals(MESSAGES, result.totalTokens(), "没给总量时总量退化为消息之和");
        assertEquals(0, result.requestOverheadTokens(), "退化后请求开销必须是 0 而不是负残差");
        assertTrue(result.requestOverheadTokens() >= 0);
    }

    @Test
    @DisplayName("上限未知时 Result.maxTokens 为 0，比率交给上层置空")
    void unknownMaxTokensStaysZero() {
        Measurement noMax = new Measurement(SYSTEM, USER, AI, TOOL_DOCUMENT, ARGUMENTS, LIVE_TOTAL, 0,
                groups());

        assertEquals(0, TokenAuditReconciler.reconcile(noMax).maxTokens());
    }

    @Test
    @DisplayName("恒等式 5：请求开销 = 工具定义 + MCP 工具定义 + 请求框架残差（残差由减法派生）")
    void requestOverheadSplitsIntoDefinitionsPlusResidual() {
        Result result = TokenAuditReconciler.reconcile(measurementWithDefinitions());

        assertEquals(TOOL_DEFINITION, result.toolDefinitionTokens());
        assertEquals(MCP_TOOL_DEFINITION, result.mcpToolDefinitionTokens());
        assertEquals(LIVE_TOTAL - MESSAGES - TOOL_DEFINITION - MCP_TOOL_DEFINITION,
                result.framingResidualTokens(), "残差必须是「请求开销 − 两项工具定义」的减法结果");
        assertEquals(result.requestOverheadTokens(),
                result.toolDefinitionTokens() + result.mcpToolDefinitionTokens()
                        + result.framingResidualTokens(),
                "三项之和必须精确回到请求开销");
        // 恒等式 2 仍然独立成立：总量 = 消息 + 请求开销，工具定义不重复计入消息。
        assertEquals(result.totalTokens(),
                result.messagesTokens() + result.requestOverheadTokens());
        assertEquals(MESSAGES, result.messagesTokens(),
                "工具定义属于非消息开销，绝不能进 messagesTokens");
    }

    @Test
    @DisplayName("恒等式 5：任一项工具定义为未知（null）时残差必须为 null，不得拿半份数据凑数")
    void framingResidualIsUnknownWhenEitherDefinitionUnknown() {
        Result bothUnknown = TokenAuditReconciler.reconcile(measurementWithGroups());
        assertNull(bothUnknown.toolDefinitionTokens());
        assertNull(bothUnknown.mcpToolDefinitionTokens());
        assertNull(bothUnknown.framingResidualTokens(), "两项都未知时残差必须为 null，不能是 0");

        Result onlyTools = TokenAuditReconciler.reconcile(new Measurement(SYSTEM, USER, AI,
                TOOL_DOCUMENT, ARGUMENTS, LIVE_TOTAL, MAX_TOKENS, groups(), TOOL_DEFINITION, null));
        assertEquals(TOOL_DEFINITION, onlyTools.toolDefinitionTokens());
        assertNull(onlyTools.mcpToolDefinitionTokens());
        assertNull(onlyTools.framingResidualTokens(), "MCP 未知时同样整体未知");

        Result onlyMcp = TokenAuditReconciler.reconcile(new Measurement(SYSTEM, USER, AI,
                TOOL_DOCUMENT, ARGUMENTS, LIVE_TOTAL, MAX_TOKENS, groups(), null,
                MCP_TOOL_DEFINITION));
        assertNull(onlyMcp.toolDefinitionTokens());
        assertNull(onlyMcp.framingResidualTokens());
    }

    @Test
    @DisplayName("工具定义已知时不得为负；已知为 0 是合法值（真的没有工具定义）")
    void toolDefinitionRejectsNegativeButAcceptsZero() {
        assertThrows(ClientException.class, () -> new Measurement(0, 0, 0, 0, 0, 0, 0, List.of(),
                -1, null));
        assertThrows(ClientException.class, () -> new Measurement(0, 0, 0, 0, 0, 0, 0, List.of(),
                null, -1));
        assertThrows(ClientException.class, () -> new Result(0, 0, 0, 0, 0, 0, -1, 0, 0, List.of()));
        assertThrows(ClientException.class, () -> new Result(0, 0, 0, 0, 0, 0, 0, -1, 0, List.of()));

        Result zero = TokenAuditReconciler.reconcile(new Measurement(0, 0, 0, 0, 0, 0, 0, List.of(),
                0, 0));
        assertEquals(0, zero.toolDefinitionTokens(), "0 是「确实没有工具定义」，必须与未知区分开");
        assertEquals(0, zero.mcpToolDefinitionTokens());
        assertEquals(0, zero.framingResidualTokens(), "请求开销 0 − 0 − 0 = 0");
    }

    @Test
    @DisplayName("恒等式 5 的残差可为负（扣不干净时如实为负），且分解校验仍然通过")
    void framingResidualCanBeNegative() {
        // 只有系统提示词 500 token，总量 1500 → 请求开销 1000；
        // 而两项工具定义合计 11300，残差必然为负（−10300）。负残差是真实存在的事实，不许掰成 0。
        Measurement tight = new Measurement(500, 0, 0, 0, 0, 1500, 0, List.of(),
                TOOL_DEFINITION, MCP_TOOL_DEFINITION);
        Result result = TokenAuditReconciler.reconcile(tight);

        assertEquals(500, result.messagesTokens());
        assertEquals(1000, result.requestOverheadTokens());
        assertEquals(1000 - TOOL_DEFINITION - MCP_TOOL_DEFINITION, result.framingResidualTokens());
        assertTrue(result.framingResidualTokens() < 0, "残差是减法派生的，允许为负");
    }

    @Test
    @DisplayName("分解校验：三项之和对不上请求开销时抛 ClientException 并指出差额")
    void decompositionCheckReportsDifference() {
        assertEquals(18550, 8200 + 3100 + 7250, "先确认示例数字自洽");
        assertDoesNotThrow(() -> TokenAuditReconciler.verifyDecomposition(18550, 8200, 3100, 7250));

        ClientException bothUnknown = assertThrows(ClientException.class,
                () -> TokenAuditReconciler.verifyDecomposition(18550, 8200, 3100, 7000));
        assertTrue(bothUnknown.getMessage().contains("差额 250"),
                "异常必须指出差额，便于定位是哪个环节算歪了: " + bothUnknown.getMessage());

        // 任一未知时不校验（未知不是「对不上」）。
        assertDoesNotThrow(() -> TokenAuditReconciler.verifyDecomposition(18550, null, 3100, 7250));
        assertDoesNotThrow(() -> TokenAuditReconciler.verifyDecomposition(18550, 8200, null, 7250));
        assertDoesNotThrow(() -> TokenAuditReconciler.verifyDecomposition(18550, 8200, 3100, null));
    }

    @Test
    @DisplayName("空输入与非法输入：null 抛错、负数抛错、空分组正常换算")
    void invalidInputRejected() {
        assertThrows(ClientException.class, () -> TokenAuditReconciler.reconcile(null));
        assertThrows(ClientException.class, () -> new Measurement(-1, 0, 0, 0, 0, 0, 0, List.of()));
        assertThrows(ClientException.class, () -> new Measurement(0, -1, 0, 0, 0, 0, 0, List.of()));
        assertThrows(ClientException.class, () -> new Measurement(0, 0, -1, 0, 0, 0, 0, List.of()));
        assertThrows(ClientException.class, () -> new Measurement(0, 0, 0, -1, 0, 0, 0, List.of()));
        assertThrows(ClientException.class, () -> new Measurement(0, 0, 0, 0, -1, 0, 0, List.of()));
        assertThrows(ClientException.class, () -> new Measurement(0, 0, 0, 0, 0, -1, 0, List.of()));
        assertThrows(ClientException.class, () -> new Measurement(0, 0, 0, 0, 0, 0, -1, List.of()));
        assertThrows(ClientException.class, () -> new ItemMeasurement("t", -1, 0, 0, 0));
        assertThrows(ClientException.class, () -> new ItemMeasurement("t", 0, 0, 0, -1));
        assertThrows(ClientException.class,
                () -> new GroupMeasurement(null, 0, 0, 0, 0, List.of()));

        Result empty = TokenAuditReconciler.reconcile(
                new Measurement(0, 0, 0, 0, 0, 0, 0, null));
        assertEquals(0, empty.messagesTokens());
        assertEquals(4, empty.items().size(), "没有工具时仍然只有 4 条消息行");
        assertEquals(0, empty.toolGroupingDrift());
    }

    @Test
    @DisplayName("工具名归一：空白归到 unknown_tool，超长截断到列宽 128")
    void toolNameNormalized() {
        String tooLong = "x".repeat(200);
        GroupMeasurement group = new GroupMeasurement(TokenAuditGroupKind.ORDINARY, 100, 0, 90, 2,
                List.of(new ItemMeasurement("  ", 40, 0, 30, 1),
                        new ItemMeasurement(tooLong, 60, 0, 60, 1)));

        Result result = TokenAuditReconciler.reconcile(
                new Measurement(0, 0, 0, 100, 0, 100, 0, List.of(group)));

        List<SessionTokenAuditItem> items = result.items().stream()
                .filter(row -> row.getLevel() == TokenAuditItemLevel.TOOL_ITEM)
                .toList();
        assertEquals(2, items.size());
        assertTrue(items.stream().anyMatch(row -> TokenAuditReconciler.UNKNOWN_TOOL_NAME
                .equals(row.getToolName())), "空白工具名必须归一到 unknown_tool");
        assertTrue(items.stream().allMatch(row ->
                        row.getToolName().length() <= TokenAuditReconciler.MAX_TOOL_NAME_LENGTH),
                "工具名必须截断到 128 字符（否则落库即超列宽）");
    }

    @Test
    @DisplayName("同名分组出现多次先合并再出值，不会产生两条同名分组行")
    void duplicateGroupsAreMerged() {
        Measurement duplicated = new Measurement(0, 0, 0, 200, 0, 200, 0, List.of(
                new GroupMeasurement(TokenAuditGroupKind.MCP, 120, 20, 100, 1, List.of()),
                new GroupMeasurement(TokenAuditGroupKind.MCP, 80, 10, 70, 2, List.of())));

        Result result = TokenAuditReconciler.reconcile(duplicated);

        List<SessionTokenAuditItem> groups = result.items().stream()
                .filter(row -> row.getLevel() == TokenAuditItemLevel.TOOL_GROUP)
                .toList();
        assertEquals(1, groups.size(), "同名分组必须合并成一行");
        assertEquals(200, groups.getFirst().resultTokens());
        assertEquals(3, groups.getFirst().getCallCount(), "条数按合并后的合计");
        assertEquals(200, toolRow(result).resultTokens());
    }

    @Test
    @DisplayName("附件单列计入消息合计，记忆正文只作归因明细")
    void attachmentsJoinTheTotalAndMemoryRemainsAttribution() {
        Result without = TokenAuditReconciler.reconcile(measurementWithDefinitions());
        Result with = TokenAuditReconciler.reconcile(measurementWithAttribution());

        assertEquals(MEMORY, with.memoryTokens());
        assertEquals(ATTACHMENT, with.attachmentTokens());
        assertNull(without.memoryTokens());
        assertNull(without.attachmentTokens());
        assertTrue(messageRows(without).stream().noneMatch(row -> row.getCategory() == TokenAuditCategory.ATTACHMENT));
        assertEquals(MESSAGES + ATTACHMENT, with.messagesTokens());
        assertEquals(LIVE_TOTAL, with.totalTokens());
        assertEquals(without.requestOverheadTokens() - ATTACHMENT, with.requestOverheadTokens());
        assertEquals(without.framingResidualTokens() - ATTACHMENT, with.framingResidualTokens());
        assertEquals(SYSTEM, categoryRow(with, TokenAuditCategory.SYSTEM).resultTokens());
        assertEquals(USER, categoryRow(with, TokenAuditCategory.USER).resultTokens());
        assertEquals(ATTACHMENT, categoryRow(with, TokenAuditCategory.ATTACHMENT).resultTokens());
        assertEquals(with.messagesTokens(),
                messageRows(with).stream().mapToInt(SessionTokenAuditItem::resultTokens).sum());
    }

    @Test
    @DisplayName("动态上下文：计入消息合计并自成 DYNAMIC_CONTEXT 行，不落进请求开销")
    void dynamicContextJoinsMessagesInsteadOfOverhead() {
        Result without = TokenAuditReconciler.reconcile(measurementWithAttribution());
        Result with = TokenAuditReconciler.reconcile(measurementWithDynamicContext());

        assertEquals(DYNAMIC_CONTEXT,
                categoryRow(with, TokenAuditCategory.DYNAMIC_CONTEXT).resultTokens(),
                "背景块必须自成一行，混进系统或用户都会让构成图说错话");
        assertEquals(without.messagesTokens() + DYNAMIC_CONTEXT, with.messagesTokens(),
                "背景块是发出去的正文，必须计入消息合计");
        assertEquals(without.requestOverheadTokens() - DYNAMIC_CONTEXT, with.requestOverheadTokens(),
                "不并入消息就会掉进请求开销，把工具定义开销挤成负数");
        assertEquals(with.messagesTokens(),
                messageRows(with).stream().mapToInt(SessionTokenAuditItem::resultTokens).sum(),
                "消息行之和必须仍等于 messagesTokens");
    }

    @Test
    @DisplayName("归因明细：负数按入参非法拒绝（未知只能用 null 表达）")
    void attributionRejectsNegative() {
        assertThrows(ClientException.class, () -> new Measurement(SYSTEM, USER, AI, TOOL_DOCUMENT,
                ARGUMENTS, LIVE_TOTAL, MAX_TOKENS, groups(), TOOL_DEFINITION, MCP_TOOL_DEFINITION,
                -1, ATTACHMENT, null));
        assertThrows(ClientException.class, () -> new Measurement(SYSTEM, USER, AI, TOOL_DOCUMENT,
                ARGUMENTS, LIVE_TOTAL, MAX_TOKENS, groups(), TOOL_DEFINITION, MCP_TOOL_DEFINITION,
                MEMORY, -1, null));
        assertThrows(ClientException.class, () -> new Measurement(SYSTEM, USER, AI, TOOL_DOCUMENT,
                ARGUMENTS, LIVE_TOTAL, MAX_TOKENS, groups(), TOOL_DEFINITION, MCP_TOOL_DEFINITION,
                MEMORY, ATTACHMENT, -1));
        // 0 是合法测量值（确实没有记忆正文 / 附件），必须与「未知」区分开。
        Measurement zero = new Measurement(SYSTEM, USER, AI, TOOL_DOCUMENT, ARGUMENTS, LIVE_TOTAL,
                MAX_TOKENS, groups(), TOOL_DEFINITION, MCP_TOOL_DEFINITION, 0, 0, null);
        Result result = TokenAuditReconciler.reconcile(zero);
        assertEquals(0, result.memoryTokens());
        assertEquals(0, result.attachmentTokens());
        assertEquals(MESSAGES, result.messagesTokens(), "0 也不得改变合计");
    }

    @Test
    @DisplayName("归因倒挂判定：只有两侧都已知且记忆更大时才算倒挂")
    void attributionExceedsDynamicContextOnlyWhenBothKnownAndLarger() {
        assertFalse(TokenAuditReconciler.exceedsDynamicContext(null, DYNAMIC_CONTEXT),
                "记忆未知时不能判倒挂：未知不是「比父项大」");
        assertFalse(TokenAuditReconciler.exceedsDynamicContext(MEMORY, null),
                "父项未知时同样不判倒挂");
        assertFalse(TokenAuditReconciler.exceedsDynamicContext(null, null));
        assertFalse(TokenAuditReconciler.exceedsDynamicContext(DYNAMIC_CONTEXT, DYNAMIC_CONTEXT),
                "相等不算倒挂：边界必须是严格大于");
        assertFalse(TokenAuditReconciler.exceedsDynamicContext(DYNAMIC_CONTEXT - 1, DYNAMIC_CONTEXT),
                "记忆小于父项是常态");
        assertTrue(TokenAuditReconciler.exceedsDynamicContext(DYNAMIC_CONTEXT + 1, DYNAMIC_CONTEXT),
                "记忆大于父项说明分词口径漂移，必须报出来");
    }

    private static Measurement measurementWithGroups() {
        return new Measurement(SYSTEM, USER, AI, TOOL_DOCUMENT, ARGUMENTS, LIVE_TOTAL, MAX_TOKENS,
                groups());
    }

    /** 带「工具定义」两项的测量值（框架 {@code e9c6ec6} 起可用）。 */
    private static Measurement measurementWithDefinitions() {
        return new Measurement(SYSTEM, USER, AI, TOOL_DOCUMENT, ARGUMENTS, LIVE_TOTAL, MAX_TOKENS,
                groups(), TOOL_DEFINITION, MCP_TOOL_DEFINITION);
    }

    /** 带「归因明细」两项的测量值（其余与 {@link #measurementWithDefinitions()} 完全一致）。 */
    private static Measurement measurementWithAttribution() {
        return new Measurement(SYSTEM, USER, AI, TOOL_DOCUMENT, ARGUMENTS, LIVE_TOTAL, MAX_TOKENS,
                groups(), TOOL_DEFINITION, MCP_TOOL_DEFINITION, MEMORY, ATTACHMENT, null);
    }

    /** 带每轮背景块的测量值（其余与 {@link #measurementWithAttribution()} 完全一致）。 */
    private static Measurement measurementWithDynamicContext() {
        return new Measurement(SYSTEM, USER, AI, TOOL_DOCUMENT, ARGUMENTS, LIVE_TOTAL, MAX_TOKENS,
                groups(), TOOL_DEFINITION, MCP_TOOL_DEFINITION, MEMORY, ATTACHMENT, DYNAMIC_CONTEXT);
    }

    private static List<GroupMeasurement> groups() {
        return List.of(
                new GroupMeasurement(TokenAuditGroupKind.MCP, MCP_TOKENS, 2100, MCP_TOKENS - 1700, 12,
                        List.of()),
                new GroupMeasurement(TokenAuditGroupKind.SKILL, SKILL_TOKENS, 800, SKILL_TOKENS - 1200,
                        3, List.of()),
                new GroupMeasurement(TokenAuditGroupKind.ORDINARY, ORDINARY_TOKENS, 3000,
                        ORDINARY_TOKENS - 560, 5, List.of(
                        new ItemMeasurement("search_web", SEARCH_WEB, 2100, 8700, 3),
                        new ItemMeasurement("read_file", READ_FILE, 900, 4600, 2))));
    }

    @Test
    @DisplayName("分段合并：同名段类先合并求和，顺序取首次出现（面板不出现两行记忆正文）")
    void mergeSectionsSumsSameKindInFirstSeenOrder() {
        List<SectionUsage> merged = TokenAuditReconciler.mergeSections(List.of(
                new SectionUsage("SKILL", 20), new SectionUsage("MEMORY", 40),
                new SectionUsage("SKILL", 5), new SectionUsage("TASK", 0)));

        assertEquals(List.of(new SectionUsage("SKILL", 25), new SectionUsage("MEMORY", 40),
                new SectionUsage("TASK", 0)), merged,
                "0 是真实测量结果，必须保留；重复段类必须求和而不是取第一条");
    }

    @Test
    @DisplayName("分段合并：缺段类 / 缺金额 / 负数一律丢弃，绝不当 0 累加")
    void mergeSectionsDropsUnknownSlices() {
        List<SectionUsage> merged = TokenAuditReconciler.mergeSections(java.util.Arrays.asList(
                null, new SectionUsage(null, 30), new SectionUsage("MEMORY", null),
                new SectionUsage("MEMORY", -1), new SectionUsage("MEMORY", 40)));

        assertEquals(List.of(new SectionUsage("MEMORY", 40)), merged);
    }

    @Test
    @DisplayName("分段合并：没有分段时返回空集合（不是 null，也不是「0 段」）")
    void mergeSectionsWithoutSlicesIsEmpty() {
        assertTrue(TokenAuditReconciler.mergeSections(null).isEmpty());
        assertTrue(TokenAuditReconciler.mergeSections(List.of()).isEmpty());
    }

    @Test
    @DisplayName("归因剩余 = 整块 − Σ各段，可为负；整块未知或没切段时为 null")
    void unattributedIsBlockMinusSections() {
        assertEquals(30, TokenAuditReconciler.unattributedTokens(100, List.of(
                new SectionUsage("SKILL", 50), new SectionUsage("MEMORY", 20))),
                "段标题与分帧都落在剩余里，所以剩余不是 0");
        assertEquals(-5, TokenAuditReconciler.unattributedTokens(10, List.of(
                new SectionUsage("SKILL", 15))),
                "扣不干净时如实为负，不许夹成 0");
        assertNull(TokenAuditReconciler.unattributedTokens(10, List.of()),
                "没切段时整块都算「其它」等于把父项抄一遍，必须返回未知");
        assertNull(TokenAuditReconciler.unattributedTokens(null, List.of(
                new SectionUsage("SKILL", 15))));
    }

    private static List<SessionTokenAuditItem> messageRows(Result result) {
        return result.items().stream()
                .filter(item -> item.getLevel() == TokenAuditItemLevel.MESSAGE)
                .toList();
    }

    private static SessionTokenAuditItem toolRow(Result result) {
        return categoryRow(result, TokenAuditCategory.TOOL);
    }

    /** 取某一类消息行；找不到直接失败（夹具 bug 不该被静默吞掉）。 */
    private static SessionTokenAuditItem categoryRow(Result result, TokenAuditCategory category) {
        SessionTokenAuditItem row = messageRows(result).stream()
                .filter(item -> item.getCategory() == category)
                .findFirst()
                .orElse(null);
        assertNotNull(row, "必须有 " + category + " 消息行");
        return row;
    }
}
