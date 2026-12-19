package com.summit.dp.workflow.application.chat;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.Execution;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.model.ModelProtocol;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.agent.application.service.AgentService;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.execution.RuntimeConfigurationTestSupport;
import com.summit.dp.mcp.application.service.McpService;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.model.application.vo.RuntimeModel;
import com.summit.dp.model.domain.model.ModelCapability;
import com.summit.dp.model.domain.ModelNoFoundException;
import com.summit.dp.session.InMemorySessionDraftImageStore;
import com.summit.dp.session.application.service.ConversationTranscriptService;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.team.application.service.TeamService;
import com.summit.dp.team.application.vo.TeamVO;
import com.summit.dp.tools.ToolListProcessorTestSupport;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.vo.SettingsView;
import com.summit.dp.workflow.infrastructure.policy.SkillRootResolver;
import com.summit.dp.workspace.application.convert.LingXiWorkspaceSpec;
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
 * 模型选择规则的回落口径（2026-10-15 四轮对齐后的最终契约）：
 * <ul>
 *   <li>协作模式（团队会话）：<b>强制指挥者预设</b>（agent 驱动），显式 modelId 不参与 ——
 *       否则指挥者的预设模型在协作链路上没有任何消费点（成员子执行各用各的预设、
 *       指挥者不能委派给自己），字段悬空误导用户；</li>
 *   <li>单 Agent 直聊：没声明模型就按 Agent 记录；Agent 驱动的预设是硬约束：Agent 不存在、
 *       预设已被删除都直接报错（ClientException）；
 *       agent.model_id 没有外键，删除模型不会级联清空引用，「预设指向已删除模型」必须显式拦截。
 *       只有显式勾选「跟随默认模型」的 Agent 才取 user_configs 绑定的默认模型，连它都没选才报错；
 *       既未绑定模型也没勾选的「未配置模型」故障态同样当场报错，不静默回落；</li>
 *   <li>没指定 Agent 的非协作会话：模型先看 {@code user_configs.agent_id} 记录的 Agent
 *       （输入栏选中后一直生效），连 Agent 都没有才用 user_configs 绑定值。</li>
 * </ul>
 *
 * <p><b>模型的真源是服务端记录</b>：{@code command.modelId()} 只可能来自定时任务那类服务端记录，
 * 聊天请求已不携带它（见 {@code ChatRequest}）。</p>
 */
class RequestPreparerModelFallbackTest {

    private static final long SESSION_ID = 500L;
    private static final long SETTINGS_MODEL_ID = 7L;
    private static final long AGENT_ID = 5L;
    private static final long AGENT_MODEL_ID = 9L;
    private static final long TEAM_ID = 3L;

    private final SessionService sessionService = mock(SessionService.class);
    private final SessionRepository sessionRepository = mock(SessionRepository.class);
    private final ModelService modelService = mock(ModelService.class);
    private final SettingsProvider settingsProvider = mock(SettingsProvider.class);
    private final ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
    private final ModelContextService modelContextService = mock(ModelContextService.class);
    private final ChatTurnService chatTurnService = mock(ChatTurnService.class);
    private final AgentService agentService = mock(AgentService.class);
    private final TeamService teamService = mock(TeamService.class);
    private final McpService mcpService = mock(McpService.class);

    private final RequestPreparer preparer = RequestPreparerTestSupport.builder()
            .sessionService(sessionService)
            .sessionRepository(sessionRepository)
            .modelService(modelService)
            .settingsProvider(settingsProvider)
            .toolListProcessor(ToolListProcessorTestSupport.create())
            .transcriptService(transcriptService)
            .modelContextService(modelContextService)
            .chatTurnService(chatTurnService)
            .agentService(agentService)
            .teamService(teamService)
            .mcpService(mcpService)
            .skillRootResolver(new SkillRootResolver(""))
            .chatImageResolver(new ChatImageResolver(new InMemorySessionDraftImageStore()))
            .systemPromptBuilder(new BusinessSystemPromptBuilder("",
                    (workspace, toolSpec) -> workspace == null ? "" : "wiki=" + workspace.workDir()))
            .runtimeConfigurations(RuntimeConfigurationTestSupport.create())
            .build();

    @BeforeEach
    void stubCommonPath() {
        // 单例设置绑定模型 7：没选 Agent 时它必须生效，即便别处还绑着别的模型
        when(settingsProvider.current()).thenReturn(Optional.of(
                SettingsView.builder().modelId(SETTINGS_MODEL_ID).teamSize(10).build()));
        when(sessionService.findById(SESSION_ID))
                .thenReturn(Result.success(SessionVO.builder().id(SESSION_ID).build()));
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(
                com.summit.dp.session.domain.model.Session.builder()
                        .id(SESSION_ID).rootSessionId(0L).historyRevision(1L).build()));
        when(modelContextService.find(SESSION_ID)).thenReturn(Optional.empty());
        when(mcpService.currentConfig()).thenReturn(null);
        // 每个模型 ID 一个可区分的实例，断言「实际用的是哪个模型」才不依赖桩的调用次数
        when(modelService.resolveRuntimeConfig(anyLong(), any()))
                .thenAnswer(inv -> new RuntimeModel(modelConfig(inv.getArgument(0)), false));
    }

    private static TextModelConfig modelConfig(Long modelId) {
        return TextModelConfig.builder().modelName("model-" + modelId).build();
    }

    @Test
    void aCustomRootAgentWithAProjectReceivesBothWikiTools() {
        RuntimeContext context = RuntimeContextTestSupport.beforeAdmission(ExecutionContext.root(SESSION_ID, "1001", "/project", SETTINGS_MODEL_ID,
                AgentPermissionMode.FULL_ACCESS), AGENT_ID, null,
                SessionVO.builder().id(SESSION_ID).build(), List.of(),
                new LingXiWorkspaceSpec("local", System.getProperty("user.dir"), Map.of()), modelConfig(SETTINGS_MODEL_ID),
                AgentPermissionMode.FULL_ACCESS, SubmitMode.AUTO, UserMessageEntity.from("任务"));
        AgentRequest request = preparer.buildRequest("", context, List.of(ToolCatalog.READ_FILE));
        assertTrue(request.getToolSpec().getToolList().contains(ToolCatalog.LOAD_MEMORY));
        assertTrue(request.getToolSpec().getToolList().contains(ToolCatalog.SEARCH_WIKI));
        assertTrue(request.getContextSpec().getSystemPrompt().contains("wiki=" + context.workspace().workDir()));
    }

    private static ChatCommand command(Long modelId, Long agentId) {
        return new ChatCommand("你好", SESSION_ID, modelId, null, null, agentId, SubmitMode.AUTO, null, null);
    }

    /** 会话行的执行体：执行身份的唯一来源（请求不再携带 agentId）。 */
    private void stubSessionAgent(Long agentId) {
        when(sessionService.findById(SESSION_ID)).thenReturn(Result.success(
                SessionVO.builder().id(SESSION_ID).executorAgentId(agentId).build()));
    }

    @Test
    void rootVisionSurvivesAdmissionCopiesAndReachesTheToolGate() {
        TextModelConfig connection = TextModelConfig.builder().modelName("arbitrary-model").build();
        when(modelService.resolveRuntimeConfig(eq(SETTINGS_MODEL_ID), any())).thenReturn(new RuntimeModel(connection, true));
        RuntimeContext prepared = preparer.prepare(command(null, null));
        assertTrue(prepared.vision());
        RuntimeContext admitted = prepared.withTurnId(77L).withExecution(Execution.builder().id("execution")
                .agentId("test").agentRequest(AgentRequest.builder().build()).build());
        assertTrue(admitted.vision());
        AgentRequest request = preparer.buildRequest("", admitted, List.of(ToolCatalog.READ_FILE));
        assertTrue(request.getToolSpec().getToolList().contains(ToolCatalog.READ_IMAGE));
        assertEquals(true, request.runtimeParametersOrDefault().getAttributes().get(ExecutionAttributes.MODEL_VISION));
    }

    /** Data URL 只要是合法 base64 即可：这些用例验证的是准入判定，不验证像素本身。 */
    private static final String PNG_DATA_URL = "data:image/png;base64,"
            + "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8AAAwAB/AH+7EAAAAASUVORK5CYII=";

    private static ChatCommand commandWithImage() {
        return new ChatCommand("这张图里是什么", SESSION_ID, null, null, null, null, SubmitMode.AUTO,
                List.of(), List.of(PNG_DATA_URL));
    }

    @Test
    @DisplayName("模型未开启识图：带图请求在受理阶段直接失败，不留下模型看不见的附件")
    void imageRequestFailsWhenModelCannotSee() {
        ClientException error = assertThrows(ClientException.class, () -> preparer.prepare(commandWithImage()));
        assertEquals("当前模型未开启识图，无法接收图片；请在模型设置中为它开启识图，或改用支持图片输入的模型",
                error.getMessage());
    }

    @Test
    @DisplayName("模型开启识图：同一带图请求正常受理")
    void imageRequestPassesWhenModelSees() {
        when(modelService.resolveRuntimeConfig(eq(SETTINGS_MODEL_ID), any()))
                .thenReturn(new RuntimeModel(modelConfig(SETTINGS_MODEL_ID), true));
        assertTrue(preparer.prepare(commandWithImage()).vision());
    }

    @Test
    void mediaModelsCannotBecomeTheConversationModel() {
        for (ModelCapability capability : List.of(ModelCapability.IMAGE, ModelCapability.AUDIO_SPEECH)) {
            when(modelService.resolveRuntimeConfig(eq(SETTINGS_MODEL_ID), any()))
                    .thenReturn(new RuntimeModel(
                            TextModelConfig.builder().modelName("media").protocol(ModelProtocol.OPENAI).build(),
                            false, capability));
            ClientException error = assertThrows(ClientException.class, () -> preparer.prepare(command(null, null)));
            assertEquals("此处只能使用文本模型；生图与语音模型请在其它模型配置中选择", error.getMessage());
        }
    }

    private void stubAgent(AgentVO agent) {
        when(agentService.findById(agent.getId())).thenReturn(Result.success(agent));
        // 预设模型存在性校验走 modelService.findById，有绑定时必须桩成「存在」，
        // 否则该桩缺省会返回 null，测试就变成在测 NPE 而不是在测规则
        if (agent.getModelId() != null) {
            when(modelService.findById(agent.getModelId()))
                    .thenReturn(Result.success(com.summit.dp.model.application.vo.ModelConfigVO.builder().build()));
        }
    }

    private static AgentVO agent(Long agentId, Long presetModelId, boolean followDefaultModel) {
        AgentVO agent = new AgentVO();
        agent.setId(agentId);
        agent.setModelId(presetModelId);
        agent.setFollowDefaultModel(followDefaultModel);
        return agent;
    }

    /** 绑定具体模型的 Agent。 */
    private void stubBoundAgent(Long agentId, Long presetModelId) {
        stubAgent(agent(agentId, presetModelId, false));
    }

    /** 显式勾选「跟随默认模型」的 Agent。 */
    private void stubFollowingAgent(Long agentId) {
        stubAgent(agent(agentId, null, true));
    }

    /** 既未绑定模型也没勾选跟随的「未配置模型」 Agent。 */
    private void stubUnconfiguredAgent(Long agentId) {
        stubAgent(agent(agentId, null, false));
    }

    @Test
    @DisplayName("协作模式（团队会话）：强制指挥者预设驱动，显式 modelId 也不参与")
    void teamSessionUniformlyUsesCommanderPresetModel() {
        when(sessionService.findById(SESSION_ID)).thenReturn(Result.success(
                SessionVO.builder().id(SESSION_ID).teamId(TEAM_ID).build()));
        when(teamService.findById(TEAM_ID)).thenReturn(Result.success(
                TeamVO.builder().id(TEAM_ID).commanderAgentId(AGENT_ID).build()));
        stubBoundAgent(AGENT_ID, AGENT_MODEL_ID);

        // 未带 modelId 与显式带 modelId 两种请求，根轮次都必须是指挥者预设
        RuntimeContext withoutExplicit = preparer.prepare(command(null, null));
        assertEquals("model-" + AGENT_MODEL_ID, withoutExplicit.modelConfig().getModelName());
        assertEquals(AGENT_MODEL_ID, withoutExplicit.executionContext().modelConfigId());
        RuntimeContext withExplicit = preparer.prepare(command(SETTINGS_MODEL_ID, null));
        assertEquals("model-" + AGENT_MODEL_ID, withExplicit.modelConfig().getModelName());
        verify(modelService, never()).resolveRuntimeConfig(eq(SETTINGS_MODEL_ID), any());
    }

    @Test
    @DisplayName("协作模式指挥者的预设模型已被删除：直接报错提醒，不静默回落")
    void commanderPresetModelDeletedFails() {
        when(sessionService.findById(SESSION_ID)).thenReturn(Result.success(
                SessionVO.builder().id(SESSION_ID).teamId(TEAM_ID).build()));
        when(teamService.findById(TEAM_ID)).thenReturn(Result.success(
                TeamVO.builder().id(TEAM_ID).commanderAgentId(AGENT_ID).build()));
        stubBoundAgent(AGENT_ID, AGENT_MODEL_ID);
        // 模型表里已经没有 9 号：findById 返回空数据
        when(modelService.findById(AGENT_MODEL_ID)).thenReturn(Result.success(null));

        ClientException error = assertThrows(ClientException.class,
                () -> preparer.prepare(command(null, null)));
        assertTrue(error.getMessage().contains("已被删除"));
    }

    @Test
    @DisplayName("协作模式指挥者显式跟随默认模型：取 user_configs 绑定的那个")
    void commanderFollowingDefaultModelUsesTheDefault() {
        when(sessionService.findById(SESSION_ID)).thenReturn(Result.success(
                SessionVO.builder().id(SESSION_ID).teamId(TEAM_ID).build()));
        when(teamService.findById(TEAM_ID)).thenReturn(Result.success(
                TeamVO.builder().id(TEAM_ID).commanderAgentId(AGENT_ID).build()));
        stubFollowingAgent(AGENT_ID);

        RuntimeContext context = preparer.prepare(command(null, null));

        assertEquals("model-" + SETTINGS_MODEL_ID, context.modelConfig().getModelName());
    }

    @Test
    @DisplayName("协作模式指挥者既未绑定模型也没勾选跟随：当场报未配置，不拿默认模型冒充")
    void commanderUnconfiguredModelFails() {
        when(sessionService.findById(SESSION_ID)).thenReturn(Result.success(
                SessionVO.builder().id(SESSION_ID).teamId(TEAM_ID).build()));
        when(teamService.findById(TEAM_ID)).thenReturn(Result.success(
                TeamVO.builder().id(TEAM_ID).commanderAgentId(AGENT_ID).build()));
        stubUnconfiguredAgent(AGENT_ID);

        ClientException error = assertThrows(ClientException.class,
                () -> preparer.prepare(command(null, null)));
        assertTrue(error.getMessage().contains("未配置基座模型"), error.getMessage());
    }

    @Test
    @DisplayName("指挥者跟随默认模型但设置里没有默认模型：就地报出可执行的错误")
    void commanderFollowingDefaultModelWithoutDefaultFails() {
        when(sessionService.findById(SESSION_ID)).thenReturn(Result.success(
                SessionVO.builder().id(SESSION_ID).teamId(TEAM_ID).build()));
        when(teamService.findById(TEAM_ID)).thenReturn(Result.success(
                TeamVO.builder().id(TEAM_ID).commanderAgentId(AGENT_ID).build()));
        stubFollowingAgent(AGENT_ID);
        when(settingsProvider.current()).thenReturn(Optional.of(SettingsView.builder().teamSize(10).build()));

        ClientException error = assertThrows(ClientException.class,
                () -> preparer.prepare(command(null, null)));
        assertTrue(error.getMessage().contains("默认模型"), error.getMessage());
    }

    @Test
    @DisplayName("会话绑定了执行 Agent：模型跟着该 Agent 记录走")
    void recordedAgentDrivesItsPresetModel() {
        when(settingsProvider.current()).thenReturn(Optional.of(SettingsView.builder()
                .modelId(SETTINGS_MODEL_ID).teamSize(10).build()));
        stubSessionAgent(AGENT_ID);
        stubBoundAgent(AGENT_ID, AGENT_MODEL_ID);

        RuntimeContext context = preparer.prepare(command(null, null));

        assertEquals("model-" + AGENT_MODEL_ID, context.modelConfig().getModelName());
        assertEquals(AGENT_MODEL_ID, context.executionContext().modelConfigId());
        assertEquals(AGENT_ID, context.agentId());
        verify(modelService, never()).resolveRuntimeConfig(eq(SETTINGS_MODEL_ID), any());
    }

    @Test
    @DisplayName("会话绑定的 Agent 未配置模型：当场报未配置，不拿默认模型冒充")
    void recordedAgentWithoutModelFails() {
        when(settingsProvider.current()).thenReturn(Optional.of(SettingsView.builder()
                .modelId(SETTINGS_MODEL_ID).teamSize(10).build()));
        stubSessionAgent(AGENT_ID);
        stubUnconfiguredAgent(AGENT_ID);

        ClientException error = assertThrows(ClientException.class,
                () -> preparer.prepare(command(null, null)));
        assertTrue(error.getMessage().contains("未配置基座模型"), error.getMessage());
    }

    @Test
    @DisplayName("user_configs 既无 Agent 也无模型：模型查询自行报错")
    void neitherAgentNorModelFails() {
        when(settingsProvider.current()).thenReturn(Optional.of(SettingsView.builder().teamSize(10).build()));

        ClientException error = assertThrows(ClientException.class,
                () -> preparer.prepare(command(null, null)));
        assertTrue(error.getMessage().contains("未配置可用的模型连接"), error.getMessage());
    }

    @Test
    @DisplayName("单 Agent 直聊：模型用 Agent 表预设值，优先于 user_configs 绑定值")
    void explicitAgentUsesItsPresetModel() {
        stubSessionAgent(AGENT_ID);
        stubBoundAgent(AGENT_ID, AGENT_MODEL_ID);

        RuntimeContext context = preparer.prepare(command(null, null));

        assertEquals("model-" + AGENT_MODEL_ID, context.modelConfig().getModelName());
        assertEquals(AGENT_MODEL_ID, context.executionContext().modelConfigId());
        verify(modelService, never()).resolveRuntimeConfig(eq(SETTINGS_MODEL_ID), any());
    }

    @Test
    @DisplayName("显式选了 Agent 且它显式跟随默认模型：取 user_configs 绑定值")
    void explicitAgentFollowingDefaultModelUsesTheDefault() {
        stubSessionAgent(AGENT_ID);
        stubFollowingAgent(AGENT_ID);

        RuntimeContext context = preparer.prepare(command(null, null));

        assertEquals("model-" + SETTINGS_MODEL_ID, context.modelConfig().getModelName());
        assertEquals(SETTINGS_MODEL_ID, context.executionContext().modelConfigId());
    }

    @Test
    @DisplayName("显式选了 Agent 但既未绑定模型也没勾选跟随：当场报未配置")
    void explicitAgentUnconfiguredModelFails() {
        stubSessionAgent(AGENT_ID);
        stubUnconfiguredAgent(AGENT_ID);

        ClientException error = assertThrows(ClientException.class,
                () -> preparer.prepare(command(null, null)));
        assertTrue(error.getMessage().contains("未配置基座模型"), error.getMessage());
    }

    @Test
    @DisplayName("单 Agent 直聊的预设模型已被删除（模型服务抛未找到）：直接报错，不静默回落")
    void explicitAgentPresetModelDeletedFails() {
        stubSessionAgent(AGENT_ID);
        stubBoundAgent(AGENT_ID, AGENT_MODEL_ID);
        when(modelService.findById(AGENT_MODEL_ID)).thenThrow(new ModelNoFoundException());

        ClientException error = assertThrows(ClientException.class,
                () -> preparer.prepare(command(null, null)));
        assertTrue(error.getMessage().contains("已被删除"));
    }

    @Test
    @DisplayName("服务端记录声明了模型（定时任务）：它最高优先，Agent 预设也不得覆盖")
    void declaredModelWinsOverAgentPreset() {
        stubSessionAgent(AGENT_ID);
        stubBoundAgent(AGENT_ID, AGENT_MODEL_ID);

        RuntimeContext context = preparer.prepare(command(SETTINGS_MODEL_ID, null));

        assertEquals("model-" + SETTINGS_MODEL_ID, context.modelConfig().getModelName());
        verify(modelService).resolveRuntimeConfig(eq(SETTINGS_MODEL_ID), any());
    }
}
