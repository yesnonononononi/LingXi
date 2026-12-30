package com.summit.lx.shared.utils;

import com.summit.core.agent.AgentRequest;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.model.ModelProtocol;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.execution.RuntimeConfigurationTestSupport;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.personalization.domain.model.Personalization;
import com.summit.lx.personalization.domain.model.ReplyStylePreset;
import com.summit.lx.personalization.domain.repository.PersonalizationRepository;
import com.summit.lx.session.InMemorySessionDraftImageStore;
import com.summit.lx.session.application.convert.TranscriptRecordAssembler;
import com.summit.lx.session.application.service.ConversationTranscriptService;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.shared.local.LocalInstance;
import com.summit.lx.shared.model.WorkspaceType;
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.shared.vo.WorkspaceVO;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.tools.application.service.ToolListProcessor;
import com.summit.lx.turn.domain.model.TurnAcceptSnapshot;
import com.summit.lx.turn.domain.model.TurnModelSnapshot;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.application.chat.*;
import com.summit.lx.workflow.infrastructure.policy.SkillRootResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 执行身份在 prepare 阶段固化、并由 commitUserMessage 一次落库（2026-09-30 改造）。
 *
 * <p>钉住三条契约：</p>
 * <ol>
 *   <li>prepare 只解析，<b>不写任何消息副作用</b>（否则并发被拒时会留下无回复的孤行）；</li>
 *   <li>commitUserMessage 让「执行行」与「用户消息」共享同一个 executionId，模型快照取实际解析后的配置；</li>
 *   <li>buildRequest <b>复用</b>这个身份，缺身份时直接失败，而不是悄悄另造一个。</li>
 * </ol>
 */
class RequestPreparerExecutionIdentityTest {

    /** 产品能力段：渲染语法 + 产品文档，顺序由 LocalRootPromptComposer 定稿。 */
    private static final String PRODUCT_SECTIONS =
            RenderSyntaxPrompt.SECTION + "\n\n" + ProductDocsPrompt.SECTION + "\n\n" + DevEnvironmentPrompt.SECTION;


    private static final long SESSION_ID = 500L;
    private static final long MODEL_ID = 7L;

    private final com.summit.lx.session.application.service.SessionService sessionService =
            mock(com.summit.lx.session.application.service.SessionService.class);
    private final com.summit.lx.workspace.application.service.WorkspaceService workspaceService =
            mock(com.summit.lx.workspace.application.service.WorkspaceService.class);
    private final com.summit.lx.model.application.service.ModelService modelService =
            mock(com.summit.lx.model.application.service.ModelService.class);
    private final com.summit.lx.workspace.application.convert.WorkspaceConverter workspaceConverter =
            mock(com.summit.lx.workspace.application.convert.WorkspaceConverter.class);
    private final SettingsProvider settingsProvider = mock(SettingsProvider.class);
    private final ToolCatalog toolCatalog = mock(ToolCatalog.class);
    private final ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
    private final ModelContextService modelContextService = mock(ModelContextService.class);
    private final com.summit.lx.turn.application.service.ChatTurnService chatTurnService =
            mock(com.summit.lx.turn.application.service.ChatTurnService.class);
    private final com.summit.lx.agent.application.service.AgentService agentService =
            mock(com.summit.lx.agent.application.service.AgentService.class);
    private final com.summit.lx.team.application.service.TeamService teamService =
            mock(com.summit.lx.team.application.service.TeamService.class);
    private final com.summit.lx.mcp.application.service.McpService mcpService =
            mock(com.summit.lx.mcp.application.service.McpService.class);

    private final com.summit.lx.session.domain.repo.SessionRepository sessionRepository =
            mock(com.summit.lx.session.domain.repo.SessionRepository.class);

    private final PersonalizationRepository personalizationRepository = mock(PersonalizationRepository.class);
    private final RequestPreparer preparer = RequestPreparerTestSupport.builder()
            .sessionService(sessionService)
            .sessionRepository(sessionRepository)
            .workspaceService(workspaceService)
            .modelService(modelService)
            .workspaceConverter(workspaceConverter)
            .settingsProvider(settingsProvider)
            .toolListProcessor(new ToolListProcessor(toolCatalog))
            .transcriptService(transcriptService)
            .modelContextService(modelContextService)
            .chatTurnService(chatTurnService)
            .agentService(agentService)
            .teamService(teamService)
            .mcpService(mcpService)
            .skillRootResolver(new SkillRootResolver(""))
            .chatImageResolver(new ChatImageResolver(new InMemorySessionDraftImageStore()))
            .rootPromptComposer(new LocalRootPromptComposer("全局规则"))
            .personalizationRepository(personalizationRepository)
            .runtimeConfigurations(RuntimeConfigurationTestSupport.create())
            .build();

    @Test
    void requestReadsLatestPreferencesAndKeepsThemBeforeTeamPrompt() {
        when(personalizationRepository.findById(LocalInstance.SETTINGS_ROW_ID)).thenReturn(
                Optional.of(Personalization.builder().id(LocalInstance.SETTINGS_ROW_ID).title("小林")
                        .commonAgentName("灵犀").replyStyle(ReplyStylePreset.DIRECT.getContent()).customInstruction("先给结论").build()),
                Optional.of(Personalization.builder().id(LocalInstance.SETTINGS_ROW_ID).title("")
                        .commonAgentName("").replyStyle("").customInstruction("").build()));
        RuntimeContext context = preparer.prepare(command());
        String first = preparer.buildRequest(new RequestPreparer.ExecutorProfile("test", "团队模式", List.of(), List.of(), false), context).getContextSpec().getSystemPrompt();
        assertTrue(first.startsWith("全局规则\n\n" + PRODUCT_SECTIONS + "\n\n# User Personalization Preferences"));
        assertTrue(first.contains("\n灵犀\n"));
        assertTrue(first.contains("\n小林\n"));
        assertTrue(first.contains(ReplyStylePreset.DIRECT.getContent()));
        assertTrue(first.endsWith("先给结论\n\n团队模式"));
        assertEquals("全局规则\n\n" + PRODUCT_SECTIONS + "\n\n团队模式",
                preparer.buildRequest(new RequestPreparer.ExecutorProfile("test", "团队模式", List.of(), List.of(), false), context).getContextSpec().getSystemPrompt());
        verify(personalizationRepository, never()).save(any());
    }

    @BeforeEach
    void stubHappyPath() {
        when(settingsProvider.current()).thenReturn(Optional.empty());
        when(sessionService.findById(SESSION_ID))
                .thenReturn(Result.success(SessionVO.builder().id(SESSION_ID).build()));
        // 根会话行用于取历史代际；当前会话即根会话。
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(com.summit.lx.session.domain.model.Session
                .builder().id(SESSION_ID).rootSessionId(0L).historyRevision(3L).build()));
        when(modelService.resolveRuntimeConfig(eq(MODEL_ID), any())).thenReturn(new RuntimeModel(TextModelConfig.builder()
                .baseUrl("https://example.invalid").apiKey("secret-key")
                .modelName("deepseek-chat").protocol(ModelProtocol.OPENAI).reasoningEffort("high").build(), false));
        when(modelContextService.find(SESSION_ID)).thenReturn(Optional.empty());
        when(mcpService.currentConfig()).thenReturn(null);
        when(workspaceConverter.toSpec(any(com.summit.lx.shared.vo.WorkspaceVO.class),
                any(com.summit.lx.shared.model.WorkspaceType.class))).thenReturn(null);
        when(toolCatalog.names()).thenReturn(java.util.Set.of());
        when(toolCatalog.readOnlyNames()).thenReturn(java.util.Set.of());
        // 未指定执行体的会话落到内置默认智能体（它跟随默认模型，本轮显式带了 modelId 不参与此道）。
        RequestPreparerTestSupport.stubDefaultAgent(agentService);
    }

    private static ChatCommand command() {
        return new ChatCommand("你好", SESSION_ID, MODEL_ID, null, null, false, null, null);
    }

    @Test
    void readOnlyReviewModeStripsTerminalAndEditTools() {
        // 只读意图（/plan）才是 READ_ONLY_REVIEW 的来源：执行体自己配的档位不会被改写。
        when(settingsProvider.current()).thenReturn(Optional.of(SettingsView.builder()
                .workspaceType(WorkspaceType.LOCAL).teamSize(10).build()));
        RuntimeContext context = preparer.prepare(new ChatCommand("你好", SESSION_ID, MODEL_ID, null, null, true, null, null));
        assertEquals(AgentPermissionMode.READ_ONLY_REVIEW, context.permissionMode());
        var spec = preparer.buildRequest(new RequestPreparer.ExecutorProfile("test", "prompt", ToolCatalog.DEFAULT_AGENT_TOOLS, List.of(), false), context).getToolSpec();
        assertTrue(spec.getToolList().contains(ToolCatalog.EDIT_FILE));
        assertTrue(spec.getForbiddenTools().contains(ToolCatalog.EXECUTE_COMMAND));
        assertTrue(spec.getForbiddenTools().contains(ToolCatalog.MANAGE_COMMAND));
        assertTrue(spec.getForbiddenTools().contains(ToolCatalog.EDIT_FILE));
    }

    @Test
    void sandboxFullAccessSurvivesPreparationAndRequestAttributes() {
        WorkspaceVO workspace = WorkspaceVO.builder().id(9L).name("project").hostDir("/project").workDir("/project").build();
        // 未指定执行体时的档位来源是默认智能体的记录（“全局权限”就是它的档位）。
        AgentVO defaultAgent = RequestPreparerTestSupport.defaultAgent();
        defaultAgent.setPermissionMode(AgentPermissionMode.FULL_ACCESS.name());
        when(agentService.findById(RequestPreparerTestSupport.DEFAULT_AGENT_ID))
                .thenReturn(Result.success(defaultAgent));
        when(settingsProvider.current()).thenReturn(Optional.of(SettingsView.builder()
                .workspaceType(WorkspaceType.SAND_BOX)
                .teamSize(10).build()));
        when(sessionService.findById(SESSION_ID)).thenReturn(Result.success(SessionVO.builder().id(SESSION_ID)
                .cwd("/project").build()));
        when(workspaceService.findById(9L)).thenReturn(Result.success(workspace));
        when(workspaceConverter.resolveType()).thenReturn(WorkspaceType.SAND_BOX);
        RuntimeContext context = preparer.prepare(command());
        assertEquals(AgentPermissionMode.FULL_ACCESS, context.permissionMode());
        assertEquals(AgentPermissionMode.FULL_ACCESS, context.executionContext().permissionMode());
        verify(workspaceConverter).toSpec("/project", WorkspaceType.SAND_BOX);
        assertEquals(AgentPermissionMode.FULL_ACCESS,
                AgentPermissionMode.from(preparer.buildRequest(new RequestPreparer.ExecutorProfile("test", "prompt", List.of(), List.of(), false), context).runtimeParametersOrDefault().getAttributes()));
    }

    @Test
    @DisplayName("prepare 只解析：固化执行身份，但不写任何消息副作用")
    void prepareResolvesWithoutWritingMessages() {
        RuntimeContext context = preparer.prepare(command());

        assertNotNull(context.executionContext().executionId(), "执行身份必须在 prepare 阶段固化为雪花 ID");
        assertEquals(SESSION_ID, context.executionContext().sessionId());
        assertNotNull(context.pendingUserMessage(), "用户消息已解析，但此刻还没落库");
        assertEquals("你好", context.pendingUserMessage().text());

        // 关键：解析阶段不得产生「请求已被接受」的副作用 —— 用户消息与业务轮次都不许落库。
        verifyNoInteractions(transcriptService);
        verifyNoInteractions(chatTurnService);
    }

    @Test
    @DisplayName("commitUserMessage：轮次与用户消息同一事务落库；消息归属用 acceptTurn 返回的轮次 ID")
    void commitWritesTurnAndUserMessageUnderSameIdentity() {
        RuntimeContext context = preparer.prepare(command());
        long executionId = Long.parseLong(context.executionContext().executionId());
        long turnId = 9001L;
        // 受理入口内部统一走带命令身份的重载（无命令身份时传 null/null），
        // 桩与断言都要落在同一层，否则桩挂在一个没人调的方法上。
        when(chatTurnService.acceptTurn(anyLong(), any(), any(), any(), any(), any(), any()))
                .thenReturn(turnId);

        Long acceptedTurnId = preparer.commitUserMessage(context);
        assertEquals(turnId, acceptedTurnId);
        AgentRequest request = preparer.buildRequest(new RequestPreparer.ExecutorProfile("test", "prompt", List.of(), List.of(), false), context.withTurnId(acceptedTurnId));
        assertEquals("全局规则\n\n" + PRODUCT_SECTIONS + "\n\nprompt", request.getContextSpec().getSystemPrompt());
        // 完整身份：根会话、会话、轮次与历史代际；来源是 prepare 阶段的一次冷路径读，不含 parentTurnId。
        assertEquals(Map.of(
                        "rootSessionId", Long.toString(SESSION_ID),
                        "sessionId", Long.toString(SESSION_ID),
                        "turnId", Long.toString(turnId),
                        "historyRevision", "3"),
                request.runtimeParametersOrDefault().getEventMetaData());
        verify(chatTurnService, never()).findByExecutionId(any());

        // 模型快照不进执行行（execution 不再保存业务事实），而是落到轮次上：
        // 下面 acceptTurn 的断言才是「模型 + 思考档 + 发送意图」的落点，二者口径必须一致。
        // 协议接管了路由后，快照不再记录 provider 名（旧值 deepseek 已随框架去名化移除）。
        verify(chatTurnService).acceptTurn(SESSION_ID, SESSION_ID, null, executionId,
                TurnAcceptSnapshot.plain(TurnModelSnapshot.of("deepseek-chat", null, "high")), null, null);
        // 消息归属是**轮次 ID**，不是执行 ID —— 框架执行 ID 不进入消息归属。
        verify(transcriptService).appendUser(SESSION_ID, SESSION_ID, turnId,
                context.displayUserMessage(),
                new TranscriptRecordAssembler.UserMessagePayload(context.userAttachments(),
                        context.inputSchemas()));
    }

    @Test
    @DisplayName("同一身份贯穿到框架请求：buildRequest 复用 prepare 固化的 executionId")
    void buildRequestReusesPreparedExecutionId() {
        RuntimeContext context = preparer.prepare(command());

        AgentRequest request = preparer.buildRequest(new RequestPreparer.ExecutorProfile("test", "prompt", List.of(), List.of(), false), context);

        assertEquals(context.executionContext().executionId(), request.getExecutionId());
        assertTrue(request.getRetryConfig().isEnabled());
    }

    @Test
    @DisplayName("执行身份缺失时直接失败：不悄悄另造一个（否则消息与执行会对不上）")
    void buildRequestRejectsMissingExecutionId() {
        ExecutionContext identity = ExecutionContext.root(SESSION_ID, null, null, MODEL_ID,
                AgentPermissionMode.FULL_ACCESS);
        RuntimeContext context = RuntimeContextTestSupport.beforeAdmission(identity, null, null,
                SessionVO.builder().id(SESSION_ID).build(), List.of(), null, null,
                AgentPermissionMode.FULL_ACCESS, false, null);

        assertThrows(IllegalStateException.class, () -> preparer.buildRequest(new RequestPreparer.ExecutorProfile("test", "prompt", List.of(), List.of(), false), context));
    }

    @Test
    @DisplayName("没有待落库消息时 commitUserMessage 是空操作（不产生半条记录）")
    void commitIsNoopWithoutPendingMessage() {
        RuntimeContext context = preparer.prepare(command());
        RuntimeContext withoutPending = RuntimeContextTestSupport.beforeAdmission(context.executionContext(), context.agentId(),
                context.teamId(), context.session(), context.messageList(), context.workspace(),
                context.modelConfig(), context.permissionMode(),
                false, null);

        preparer.commitUserMessage(withoutPending);

        verifyNoInteractions(transcriptService);
        verifyNoInteractions(chatTurnService);
    }
}
