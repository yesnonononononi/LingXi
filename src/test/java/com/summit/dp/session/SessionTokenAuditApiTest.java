package com.summit.dp.session;

import com.summit.core.audit.AuditStatus;
import com.summit.core.audit.DocumentElement;
import com.summit.core.audit.token.OtherTokens;
import com.summit.core.audit.token.TokenAuditDocument;
import com.summit.core.audit.token.tool.ToolAuditDocument;
import com.summit.core.audit.token.tool.ToolElement;
import com.summit.dp.session.api.controller.SessionTokenAuditController;
import com.summit.dp.session.application.convert.TokenAuditFrameworkViewConverter;
import com.summit.dp.session.application.service.SessionTokenAuditQueryService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionTokenAudit;
import com.summit.dp.session.domain.model.TokenAuditGroupKind;
import com.summit.dp.session.domain.model.TokenAuditReconciler;
import com.summit.dp.session.domain.model.TokenAuditReconciler.GroupMeasurement;
import com.summit.dp.session.domain.model.TokenAuditReconciler.ItemMeasurement;
import com.summit.dp.session.domain.model.TokenAuditReconciler.Measurement;
import com.summit.dp.session.domain.model.TokenAuditReconciler.Result;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.session.domain.repo.SessionTokenAuditRepository;
import com.summit.dp.shared.config.GlobalExceptionHandler;
import com.summit.dp.toolcall.domain.repo.ToolCallRepository;
import com.summit.dp.turn.domain.model.ChatTurnTimingStats;
import com.summit.dp.turn.domain.repo.ChatTurnRepository;
import com.summit.dp.workflow.infrastructure.config.JsonConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 守住框架原始计数、比例与采集状态的接口契约。 */
class SessionTokenAuditApiTest {

    private static final long SESSION_ID = 1827364512093847552L;
    private static final Instant CAPTURED_AT = Instant.parse("2026-11-07T02:15:33.412Z");

    private final SessionTokenAuditRepository auditRepository = mock(SessionTokenAuditRepository.class);
    private final SessionRepository sessionRepository = mock(SessionRepository.class);
    private final ChatTurnRepository chatTurnRepository = mock(ChatTurnRepository.class);
    private final ToolCallRepository toolCallRepository = mock(ToolCallRepository.class);

    /** 默认：没有计时轮次，时序整块不下发（与历史快照一致）。 */
    @BeforeEach
    void defaultTiming() {
        when(chatTurnRepository.timingStats(org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(ChatTurnTimingStats.empty());
        when(toolCallRepository.countBySessionId(org.mockito.ArgumentMatchers.anyLong())).thenReturn(0);
    }

    @Test
    @DisplayName("分项与比例取框架原值，不要求分组之和等于工具总量")
    void collectedSnapshotShape() throws Exception {
        when(auditRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(collected()));
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(SESSION_ID).contextTokenCount(148200L).contextMaxTokens(200000)
                        .build()));

        createMvc().perform(get("/session/{id}/token-audit", SESSION_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sessionId").isString())
                .andExpect(jsonPath("$.data.liveTotalTokens").isNumber())
                .andExpect(jsonPath("$.data.messages.length()").value(6))
                .andExpect(jsonPath("$.data.messages[0].tokens").value(12300))
                .andExpect(jsonPath("$.data.messages[0].ratio").value(0.0612345))
                .andExpect(jsonPath("$.data.messages[0].ratioByTotal").value(0.0612345 / 4))
                .andExpect(jsonPath("$.data.messages[1].type").value("DYNAMIC_CONTEXT"))
                .andExpect(jsonPath("$.data.messages[1].tokens").value(4500))
                .andExpect(jsonPath("$.data.messages[1].ratio").value(0.0225))
                .andExpect(jsonPath("$.data.messages[2].ratio").value(0.0923456))
                .andExpect(jsonPath("$.data.messages[3].type").value("ATTACHMENT"))
                .andExpect(jsonPath("$.data.messages[3].tokens").value(889))
                .andExpect(jsonPath("$.data.messages[3].ratio").value(0.004))
                .andExpect(jsonPath("$.data.messages[4].ratio").value(0.1951234))
                .andExpect(jsonPath("$.data.messages[5].tokens").value(63614))
                .andExpect(jsonPath("$.data.messages[5].ratio").value(0.3181234))
                .andExpect(jsonPath("$.data.tools.tokens").value(63614))
                .andExpect(jsonPath("$.data.tools.ratio").value(0.3181234))
                .andExpect(jsonPath("$.data.tools.ratioByTotal").value(0.3181234 / 4))
                .andExpect(jsonPath("$.data.tools.mcp.tokens").value(34700))
                .andExpect(jsonPath("$.data.tools.mcp.ratio").value(0.1731234))
                .andExpect(jsonPath("$.data.tools.mcp.ratioByTotal").value(0.1731234 / 4))
                .andExpect(jsonPath("$.data.tools.skill.ratio").value(0.0712345))
                .andExpect(jsonPath("$.data.tools.ordinary.tokens").doesNotExist())
                .andExpect(jsonPath("$.data.tools.ordinary.ratio").doesNotExist())
                .andExpect(jsonPath("$.data.tools.ordinary.items[0].tokens").value(9420))
                .andExpect(jsonPath("$.data.tools.ordinary.items[0].ratio").doesNotExist())
                .andExpect(jsonPath("$.data.messagesTotalTokens").doesNotExist())
                .andExpect(jsonPath("$.data.reconciliation").doesNotExist())
                .andExpect(jsonPath("$.data.contextAttribution.memoryTokens").value(777))
                .andExpect(jsonPath("$.data.contextAttribution.sections.length()").value(4))
                .andExpect(jsonPath("$.data.contextAttribution.sections[0].kind").value("MCP"))
                .andExpect(jsonPath("$.data.contextAttribution.sections[0].tokens").value(1800))
                .andExpect(jsonPath("$.data.contextAttribution.sections[2].kind").value("MEMORY"))
                .andExpect(jsonPath("$.data.contextAttribution.sections[2].tokens").value(777))
                .andExpect(jsonPath("$.data.contextAttribution.sections[2].ratio").doesNotExist())
                .andExpect(jsonPath("$.data.contextAttribution.unattributedTokens").value(423))
                .andExpect(jsonPath("$.data.contextAttribution.attachmentTokens").doesNotExist())
                // 分母与快照总量是两个数，都必须下发：前者解释构成，后者解释本次输入。
                .andExpect(jsonPath("$.data.estimatedTotalTokens").value(150053));
    }

    @Test
    @DisplayName("构成分母 = 框架估算桶之和，与会话总量不同源，两者不可互换")
    void estimatedTotalIsTheCompositionDenominator() throws Exception {
        when(auditRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(collected()));
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(SESSION_ID).contextTokenCount(148200L).contextMaxTokens(200000)
                        .build()));

        // 39000(AI) + 18450(用户) + 12300(系统) + 63614(工具) + 8200 + 3100(工具定义) + 4500(背景块) + 889(附件)
        int bucketSum = frameworkDocument().totalTokens();
        createMvc().perform(get("/session/{id}/token-audit", SESSION_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.estimatedTotalTokens").value(bucketSum))
                .andExpect(jsonPath("$.data.totalTokens").value(148200));
        assertNotEquals(bucketSum, 148200, "两种总量若相等，说明其中一侧的取数口径已经被改坏");
    }

    @Test
    @DisplayName("动态上下文分段：同段类合并、失败段不渲染，且不下发比例")
    void dynamicContextSectionsMergedAndFiltered() throws Exception {
        TokenAuditDocument document = frameworkDocument();
        OtherTokens other = document.otherTokens();
        DocumentElement<Integer> failedTask = section("TASK", 999);
        failedTask.setStatus(AuditStatus.FAILED);
        List<DocumentElement<Integer>> sections = List.of(
                section("MCP", 1800), section("MCP", 100), section("SKILL", 900),
                failedTask, section("MEMORY", 777), section("MEMORY", 200));
        TokenAuditDocument merged = new TokenAuditDocument(document.assistantTokens(),
                document.userTokens(), document.toolTokens(), document.systemTokens(),
                new OtherTokens(other.toolDefinitionTokens(), other.mcpToolDefinitionTokens(),
                        other.dynamicContextTokens(), other.memoryTokens(), sections,
                        other.attachmentTokens()));
        SessionTokenAudit audit = collected();
        audit.changeFrameworkDocument(TokenAuditFrameworkViewConverter.write(merged));
        when(auditRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(audit));
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(SESSION_ID).build()));
        createMvc().perform(get("/session/{id}/token-audit", SESSION_ID))
                .andExpect(jsonPath("$.data.contextAttribution.sections.length()").value(3))
                .andExpect(jsonPath("$.data.contextAttribution.sections[0].kind").value("MCP"))
                .andExpect(jsonPath("$.data.contextAttribution.sections[0].tokens").value(1900))
                .andExpect(jsonPath("$.data.contextAttribution.sections[1].tokens").value(900))
                .andExpect(jsonPath("$.data.contextAttribution.sections[2].kind").value("MEMORY"))
                .andExpect(jsonPath("$.data.contextAttribution.sections[2].tokens").value(977))
                .andExpect(jsonPath("$.data.contextAttribution.sections[2].ratio").doesNotExist());
    }

    @Test
    @DisplayName("框架没切段时 sections 为空集合：那是「没给」，不是「各段为 0」")
    void dynamicContextSectionsStayEmptyWhenFrameworkGaveNone() throws Exception {
        TokenAuditDocument document = frameworkDocument();
        OtherTokens other = document.otherTokens();
        TokenAuditDocument unsliced = new TokenAuditDocument(document.assistantTokens(),
                document.userTokens(), document.toolTokens(), document.systemTokens(),
                new OtherTokens(other.toolDefinitionTokens(), other.mcpToolDefinitionTokens(),
                        other.dynamicContextTokens(), other.memoryTokens(), List.of(),
                        other.attachmentTokens()));
        SessionTokenAudit audit = collected();
        audit.changeFrameworkDocument(TokenAuditFrameworkViewConverter.write(unsliced));
        when(auditRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(audit));
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(SESSION_ID).build()));
        createMvc().perform(get("/session/{id}/token-audit", SESSION_ID))
                .andExpect(jsonPath("$.data.contextAttribution.memoryTokens").value(777))
                .andExpect(jsonPath("$.data.contextAttribution.sections.length()").value(0))
                .andExpect(jsonPath("$.data.contextAttribution.unattributedTokens").doesNotExist());
    }

    @Test
    @DisplayName("不属于任何段的部分由减法派生：整块 − Σ各段，可为负数，没切段时不下发")
    void unattributedTokensDerivedFromWholeMinusSections() throws Exception {
        TokenAuditDocument document = frameworkDocument();
        OtherTokens other = document.otherTokens();
        // 各段之和 4,900 > 整块 4,500：分词跨段合并会让这种倒挂真实出现，残差因此可能为负。
        TokenAuditDocument overdrawn = new TokenAuditDocument(document.assistantTokens(),
                document.userTokens(), document.toolTokens(), document.systemTokens(),
                new OtherTokens(other.toolDefinitionTokens(), other.mcpToolDefinitionTokens(),
                        other.dynamicContextTokens(), other.memoryTokens(),
                        List.of(section("MCP", 4900)), other.attachmentTokens()));
        SessionTokenAudit audit = collected();
        audit.changeFrameworkDocument(TokenAuditFrameworkViewConverter.write(overdrawn));
        when(auditRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(audit));
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(SESSION_ID).build()));
        createMvc().perform(get("/session/{id}/token-audit", SESSION_ID))
                .andExpect(jsonPath("$.data.contextAttribution.unattributedTokens").value(-400));
    }

    @Test
    @DisplayName("工具定义子项比例原样透传，父项金额与框架残差由业务侧补齐")
    void requestOverheadPreservesFrameworkRatios() throws Exception {
        SessionTokenAudit audit = collected();
        when(auditRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(audit));
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(SESSION_ID).contextTokenCount(148200L).contextMaxTokens(200000)
                        .contextRatio(0.7412345).build()));
        Integer overhead = audit.getRequestOverheadTokens();
        Integer residual = audit.framingResidualTokens();
        createMvc().perform(get("/session/{id}/token-audit", SESSION_ID))
                .andExpect(jsonPath("$.data.requestOverhead.tokens").value(overhead))
                .andExpect(jsonPath("$.data.requestOverhead.ratio").value((double) overhead / 200000))
                .andExpect(jsonPath("$.data.requestOverhead.itemCount").value(2))
                .andExpect(jsonPath("$.data.requestOverhead.toolDefinition.tokens").value(8200))
                .andExpect(jsonPath("$.data.requestOverhead.toolDefinition.ratio").value(0.0412345))
                .andExpect(jsonPath("$.data.requestOverhead.mcpToolDefinition.ratio").value(0.0156789))
                .andExpect(jsonPath("$.data.requestOverhead.framingResidualTokens").value(residual))
                .andExpect(jsonPath("$.data.liveRatio").value(0.7412345))
                .andExpect(jsonPath("$.data.remainingTokens").value(51800))
                .andExpect(jsonPath("$.data.remainingRatio").value(1 - 0.7412345));
    }

    @Test
    @DisplayName("恒等式：其他消息父项 = 内核工具定义 + MCP 工具定义 + 框架残差")
    void requestOverheadParentEqualsItsThreeParts() {
        SessionTokenAudit audit = collected();
        Integer overhead = audit.getRequestOverheadTokens();
        Integer kernel = audit.getToolDefinitionTokens();
        Integer mcp = audit.getMcpToolDefinitionTokens();
        Integer residual = audit.framingResidualTokens();
        assertNotNull(overhead, "父项金额必须已知，否则前端只能显示一个 N 项徽标");
        assertNotNull(kernel, "内核工具定义必须已知");
        assertNotNull(mcp, "MCP 工具定义必须已知");
        assertNotNull(residual, "残差必须已知");
        assertEquals(overhead.intValue(), kernel + mcp + residual,
                "父项必须等于三项之和：缺任何一项都会出现「子项大过父项」");
    }

    @Test
    @DisplayName("工具定义全失败时仍下发其他消息父项，整块不得消失")
    void overheadParentSurvivesFailedDefinitions() throws Exception {
        TokenAuditDocument document = frameworkDocument();
        document.otherTokens().toolDefinitionTokens().setStatus(AuditStatus.FAILED);
        document.otherTokens().mcpToolDefinitionTokens().setStatus(AuditStatus.FAILED);
        SessionTokenAudit audit = collected();
        audit.changeFrameworkDocument(TokenAuditFrameworkViewConverter.write(document));
        when(auditRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(audit));
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(SESSION_ID).contextTokenCount(148200L).contextMaxTokens(200000).build()));
        createMvc().perform(get("/session/{id}/token-audit", SESSION_ID))
                .andExpect(jsonPath("$.data.requestOverhead.tokens").value(audit.getRequestOverheadTokens()))
                .andExpect(jsonPath("$.data.requestOverhead.toolDefinition").doesNotExist())
                .andExpect(jsonPath("$.data.requestOverhead.mcpToolDefinition").doesNotExist())
                .andExpect(jsonPath("$.data.messages.length()").value(6));
    }

    @Test
    void failedFrameworkElementsAreRemovedWithoutZeroRows() throws Exception {
        TokenAuditDocument document = frameworkDocument();
        document.systemTokens().setStatus(AuditStatus.FAILED);
        document.otherTokens().attachmentTokens().setStatus(AuditStatus.FAILED);
        document.otherTokens().toolDefinitionTokens().setStatus(AuditStatus.NO_DATA);
        document.userTokens().setTokenMeta(0);
        document.userTokens().setRatioByMaxRange(0);
        SessionTokenAudit audit = collected();
        audit.changeFrameworkDocument(TokenAuditFrameworkViewConverter.write(document));
        when(auditRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(audit));
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(Session.builder().id(SESSION_ID).build()));
        createMvc().perform(get("/session/{id}/token-audit", SESSION_ID))
                .andExpect(jsonPath("$.data.messages.length()").value(4))
                .andExpect(jsonPath("$.data.messages[0].type").value("DYNAMIC_CONTEXT"))
                .andExpect(jsonPath("$.data.messages[1].type").value("USER"))
                .andExpect(jsonPath("$.data.messages[1].tokens").value(0))
                .andExpect(jsonPath("$.data.messages[1].ratio").value(0))
                .andExpect(jsonPath("$.data.requestOverhead.itemCount").value(1))
                .andExpect(jsonPath("$.data.requestOverhead.toolDefinition").doesNotExist());
    }

    @Test
    @DisplayName("历史快照缺少框架原文时，不从旧计数重建比例或分项")
    void legacySnapshotDoesNotInventRatios() throws Exception {
        SessionTokenAudit audit = collected();
        audit.changeFrameworkDocument(null);
        when(auditRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(audit));
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(Session.builder().id(SESSION_ID).build()));
        createMvc().perform(get("/session/{id}/token-audit", SESSION_ID))
                .andExpect(jsonPath("$.data.messages.length()").value(0))
                .andExpect(jsonPath("$.data.tools").doesNotExist())
                .andExpect(jsonPath("$.data.requestOverhead").doesNotExist())
                .andExpect(jsonPath("$.data.estimatedTotalTokens").doesNotExist())
                .andExpect(jsonPath("$.data.liveRatio").doesNotExist());
    }

    @Test
    @DisplayName("正在采集：实时总量大于快照总量时 displayState=CAPTURING 且漂移为正")
    void capturingWhenLiveTotalMovesAhead() throws Exception {
        when(auditRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(collected()));
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(SESSION_ID).contextTokenCount(150000L).contextMaxTokens(200000)
                        .build()));

        createMvc().perform(get("/session/{id}/token-audit", SESSION_ID))
                .andExpect(jsonPath("$.data.displayState").value("CAPTURING"))
                .andExpect(jsonPath("$.data.driftTokens").value(1800))
                .andExpect(jsonPath("$.data.totalTokens").value(148200));
    }

    @Test
    @DisplayName("从未采集时不生成零值分项")
    void notCollectedShape() throws Exception {
        when(auditRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.empty());
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(SESSION_ID).build()));

        createMvc().perform(get("/session/{id}/token-audit", SESSION_ID))
                .andExpect(jsonPath("$.data.displayState").value("NOT_COLLECTED"))
                .andExpect(jsonPath("$.data.messages.length()").value(0))
                .andExpect(jsonPath("$.data.reconciliation").doesNotExist())
                .andExpect(jsonPath("$.data.tools").doesNotExist())
                .andExpect(jsonPath("$.data.totalTokens").doesNotExist())
                .andExpect(jsonPath("$.data.liveTotalTokens").doesNotExist())
                .andExpect(jsonPath("$.data.liveRatio").doesNotExist());
    }

    @Test
    @DisplayName("采集失败：displayState=FAILED，failReason 有值，数值字段一律缺省")
    void failedShape() throws Exception {
        when(auditRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(
                SessionTokenAudit.failure(SESSION_ID, 7L, "AUDIT_ERROR: 模型未返回用量", CAPTURED_AT)));
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(SESSION_ID).contextTokenCount(1000L).contextMaxTokens(200000)
                        .build()));

        createMvc().perform(get("/session/{id}/token-audit", SESSION_ID))
                .andExpect(jsonPath("$.data.displayState").value("FAILED"))
                .andExpect(jsonPath("$.data.failReason").value("AUDIT_ERROR: 模型未返回用量"))
                .andExpect(jsonPath("$.data.totalTokens").doesNotExist())
                .andExpect(jsonPath("$.data.reconciliation").doesNotExist())
                .andExpect(jsonPath("$.data.messages.length()").value(0));
    }

    @Test
    @DisplayName("U1：实时总量与上限缺失时比率必须为 null，不得除零或伪造 0")
    void missingLiveUsageKeepsRatioNull() throws Exception {
        when(auditRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(collected()));
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(SESSION_ID).build()));

        createMvc().perform(get("/session/{id}/token-audit", SESSION_ID))
                .andExpect(jsonPath("$.data.liveTotalTokens").doesNotExist())
                .andExpect(jsonPath("$.data.liveRatio").doesNotExist())
                .andExpect(jsonPath("$.data.driftTokens").doesNotExist())
                .andExpect(jsonPath("$.data.displayState").value("COLLECTED"))
                .andExpect(jsonPath("$.data.totalTokens").value(148200));
    }

    @Test
    @DisplayName("实时总量：负数按未知、0 是真实 0、超 Integer 饱和，绝不溢出成负数")
    void liveTokensBoundaries() throws Exception {
        when(auditRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(collected()));

        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(SESSION_ID).contextTokenCount(-1L).build()));
        createMvc().perform(get("/session/{id}/token-audit", SESSION_ID))
                .andExpect(jsonPath("$.data.liveTotalTokens").doesNotExist())
                .andExpect(jsonPath("$.data.capturedAt").exists());

        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(SESSION_ID).contextTokenCount(0L).build()));
        createMvc().perform(get("/session/{id}/token-audit", SESSION_ID))
                .andExpect(jsonPath("$.data.liveTotalTokens").value(0));

        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(SESSION_ID).contextTokenCount(Long.MAX_VALUE).build()));
        createMvc().perform(get("/session/{id}/token-audit", SESSION_ID))
                .andExpect(jsonPath("$.data.liveTotalTokens").value(Integer.MAX_VALUE));
    }

    @Test
    @DisplayName("会话时序：数值型 JSON、跳过无首 token 样本、比率由后端算好")
    void sessionTimingBlock() throws Exception {
        when(auditRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(collected()));
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(SESSION_ID).contextTokenCount(148200L).contextMaxTokens(200000)
                        .build()));
        // 两轮已计时，但只有一轮有首 token 采样（另一轮非流式）→ 平均只按 1 个样本算。
        when(chatTurnRepository.timingStats(SESSION_ID))
                .thenReturn(new ChatTurnTimingStats(2, 3000L, 1, 400L, 1400L, 500L, 1000L, 600L));
        when(toolCallRepository.countBySessionId(SESSION_ID)).thenReturn(3);

        createMvc().perform(get("/session/{id}/token-audit", SESSION_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.timing.timedTurnCount").value(2))
                // 毫秒合计必须是 JSON 数字：字符串会被前端当成「未知」整行不渲染。
                .andExpect(jsonPath("$.data.timing.modelMillis").isNumber())
                .andExpect(jsonPath("$.data.timing.modelMillis").value(3000))
                .andExpect(jsonPath("$.data.timing.avgFirstTokenMillis").value(400))
                .andExpect(jsonPath("$.data.timing.tokensPerSecond")
                        .value(org.hamcrest.Matchers.closeTo(357.14, 0.01)))
                .andExpect(jsonPath("$.data.timing.cacheHitRatio").value(0.6))
                .andExpect(jsonPath("$.data.timing.outputTokens").value(500))
                .andExpect(jsonPath("$.data.timing.toolCallCount").value(3));
    }

    private MockMvc createMvc() {
        SessionTokenAuditQueryService query = new SessionTokenAuditQueryService(
                auditRepository, sessionRepository, chatTurnRepository, toolCallRepository);
        return MockMvcBuilders.standaloneSetup(new SessionTokenAuditController(query))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(
                        new JsonConfig().objectMapper()))
                .build();
    }

    /** 与 {@code TokenAuditReconcilerTest} 使用同一套结算样例。 */
    private static SessionTokenAudit collected() {
        int ordinary = 9420 + 5300;
        Measurement measurement = new Measurement(12300, 18450, 39000, 63614, 5900, 148200, 200000,
                List.of(new GroupMeasurement(TokenAuditGroupKind.MCP, 34700, 2100, 33000, 12, List.of()),
                        new GroupMeasurement(TokenAuditGroupKind.SKILL, 14200, 800, 13000, 3,
                                List.of()),
                        new GroupMeasurement(TokenAuditGroupKind.ORDINARY, ordinary, 3000,
                                ordinary - 560, 5, List.of(
                                new ItemMeasurement("search_web", 9420, 2100, 8700, 3),
                                new ItemMeasurement("read_file", 5300, 900, 4600, 2)))),
                8200, 3100, 777, 889, 4500);
        Result result = TokenAuditReconciler.reconcile(measurement);
        SessionTokenAudit audit = SessionTokenAudit.capture(SESSION_ID, 1L, result, CAPTURED_AT);
        audit.changeFrameworkDocument(TokenAuditFrameworkViewConverter.write(frameworkDocument()));
        return audit;
    }

    static TokenAuditDocument frameworkDocument() {
        return new TokenAuditDocument(amount(39000, 0.1951234), amount(18450, 0.0923456),
                DocumentElement.<ToolAuditDocument>builder().status(AuditStatus.SUCCESS).ratioByMaxRange(0.3181234)
                        .ratioByTotal(0.3181234 / 4)
                        .tokenMeta(new ToolAuditDocument(63614,
                                toolElement(34700, 0.1731234), toolElement(14200, 0.0712345),
                                Map.of("search_web", new ToolElement(2100, 8700, 9420)))).build(),
                amount(12300, 0.0612345),
                new OtherTokens(amount(8200, 0.0412345), amount(3100, 0.0156789),
                        amount(4500, 0.0225), amount(777, 0.003),
                        List.of(section("MCP", 1800), section("SKILL", 900),
                                section("MEMORY", 777), section("TASK", 600)),
                        amount(889, 0.004)));
    }

    /**
     * 动态上下文的一段：框架给的那一条 {@code DocumentElement}（type 即段类名）。
     *
     * <p>两种占比都写成「上限口径 = tokens/200000，构成口径 = 前者/4」这种可辨认的派生值：
     * 服务端对这两个字段只做透传，测试只需要能认出来的标记，不需要真实的构成口径。</p>
     */
    static DocumentElement<Integer> section(String kind, int tokens) {
        return DocumentElement.<Integer>builder().type(kind).status(AuditStatus.SUCCESS)
                .tokenMeta(tokens).ratioByMaxRange(tokens / 200000.0).ratioByTotal(tokens / 200000.0 / 4).build();
    }

    private static DocumentElement<Integer> amount(int tokens, double ratio) {
        return DocumentElement.<Integer>builder().status(AuditStatus.SUCCESS)
                .tokenMeta(tokens).ratioByMaxRange(ratio).ratioByTotal(ratio / 4).build();
    }

    private static DocumentElement<ToolElement> toolElement(int tokens, double ratio) {
        return DocumentElement.<ToolElement>builder().status(AuditStatus.SUCCESS)
                .tokenMeta(new ToolElement(0, tokens, tokens)).ratioByMaxRange(ratio).ratioByTotal(ratio / 4).build();
    }
}
