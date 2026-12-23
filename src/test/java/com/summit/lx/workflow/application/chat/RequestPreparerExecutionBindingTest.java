package com.summit.lx.workflow.application.chat;

import com.summit.core.agent.AgentRequest;
import com.summit.core.conf.TextModelConfig;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.RuntimeConfigurationTestSupport;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.ModelConfigVO;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.session.application.service.ConversationTranscriptService;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.session.application.service.SessionService;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.tools.ToolListProcessorTestSupport;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workspace.application.convert.WorkspaceConverter;
import com.summit.lx.workspace.application.service.WorkspaceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 读侧单点 {@code RequestPreparer#resolveBinding}：身份（团队指挥者 > 会话执行体 > 内置默认智能体）
 * 与档位（任务覆写 > 执行体的权限档位，/plan 轮次以只读访问档位执行）。
 *
 * <p>身份来自会话行、模型仍按全局设置 / Agent 预设解析、权限档位是 Agent 粒度的属性（全局权限
 * 就是默认智能体的那一档）：这里同时钉住三者没有互相污染。</p>
 */
class RequestPreparerExecutionBindingTest {

    private static final long SESSION_ID = 500L;
    private static final long TEAM_ID = 3L;
    private static final long COMMANDER_AGENT_ID = 7L;
    private static final long EXECUTOR_AGENT_ID = 5L;
    private static final long AGENT_MODEL_ID = 66L;
    private static final long SETTINGS_MODEL_ID = 99L;

    private final SessionService sessionService = mock(SessionService.class);
    private final SessionRepository sessionRepository = mock(SessionRepository.class);
    private final WorkspaceService workspaceService = mock(WorkspaceService.class);
    private final ModelService modelService = mock(ModelService.class);
    private final WorkspaceConverter workspaceConverter = mock(WorkspaceConverter.class);
    private final SettingsProvider settingsProvider = mock(SettingsProvider.class);
    private final ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
    private final ModelContextService modelContextService = mock(ModelContextService.class);
    private final ChatTurnService chatTurnService = mock(ChatTurnService.class);
    private final AgentService agentService = mock(AgentService.class);
    private final TeamService teamService = mock(TeamService.class);

    private final RequestPreparer preparer = RequestPreparerTestSupport.builder()
            .sessionService(sessionService)
            .sessionRepository(sessionRepository)
            .workspaceService(workspaceService)
            .modelService(modelService)
            .workspaceConverter(workspaceConverter)
            .settingsProvider(settingsProvider)
            .toolListProcessor(ToolListProcessorTestSupport.create())
            .transcriptService(transcriptService)
            .modelContextService(modelContextService)
            .chatTurnService(chatTurnService)
            .agentService(agentService)
            .teamService(teamService)
            .runtimeConfigurations(RuntimeConfigurationTestSupport.create())
            .build();

    @BeforeEach
    void stubHappyPath() {
        when(settingsProvider.current()).thenReturn(Optional.of(
                SettingsView.builder().modelId(SETTINGS_MODEL_ID).teamSize(10).build()));
        when(modelContextService.find(SESSION_ID)).thenReturn(Optional.empty());
        when(modelService.resolveRuntimeConfig(anyLong(), any())).thenAnswer(invocation -> new RuntimeModel(
                TextModelConfig.builder().modelName("model-" + invocation.getArgument(0, Long.class))
                        // 与 ModelServiceImpl 同形：全局设置里的思考强度落在模型配置上作兑底。
                        .reasoningEffort(invocation.getArgument(1) == null ? null
                                : ((SettingsView) invocation.getArgument(1)).reasoningEffort())
                        .build(), false));
        when(modelService.findById(anyLong())).thenAnswer(invocation -> Result.success(
                ModelConfigVO.builder().id(invocation.getArgument(0, Long.class)).build()));
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(Session.builder()
                .id(SESSION_ID).rootSessionId(0L).historyRevision(1L).draftKey(null).build()));
        when(teamService.findById(TEAM_ID)).thenReturn(Result.success(
                TeamVO.builder().id(TEAM_ID).name("主理人团队").commanderAgentId(COMMANDER_AGENT_ID).build()));
        stubAgent(COMMANDER_AGENT_ID);
        stubAgent(EXECUTOR_AGENT_ID);
        RequestPreparerTestSupport.stubDefaultAgent(agentService);
    }

    /** 绑具体模型的 Agent 桩：档位缺省为审批模式，个别用例显式改档。 */
    private void stubAgent(long agentId) {
        stubAgent(agentId, AgentPermissionMode.APPROVAL_REQUIRED);
    }

    private void stubAgent(long agentId, AgentPermissionMode permissionMode) {
        AgentVO agent = new AgentVO();
        agent.setId(agentId);
        agent.setModelId(AGENT_MODEL_ID);
        agent.setPermissionMode(permissionMode.name());
        when(agentService.findById(agentId)).thenReturn(Result.success(agent));
    }

    /** 默认智能体的档位覆写（「全局权限」就是它的档位）。 */
    private void stubDefaultAgentMode(AgentPermissionMode permissionMode) {
        AgentVO agent = RequestPreparerTestSupport.defaultAgent();
        agent.setPermissionMode(permissionMode.name());
        when(agentService.defaultAgent()).thenReturn(agent);
        when(agentService.findById(RequestPreparerTestSupport.DEFAULT_AGENT_ID)).thenReturn(Result.success(agent));
    }

    private void stubSession(SessionVO session) {
        when(sessionService.findById(SESSION_ID)).thenReturn(Result.success(session));
    }

    private static ChatCommand command(boolean plan) {
        return new ChatCommand("你好", SESSION_ID, null, null, null, plan, null, null);
    }

    @Test
    @DisplayName("会话绑了团队：身份取指挥者，会话执行体被团队接管（不参与本轮）")
    void teamSessionResolvesCommanderIdentity() {
        stubSession(SessionVO.builder().id(SESSION_ID).teamId(TEAM_ID)
                .executorAgentId(EXECUTOR_AGENT_ID).build());

        RuntimeContext context = preparer.prepare(command(false));

        assertEquals(TEAM_ID, context.teamId());
        assertEquals(COMMANDER_AGENT_ID, context.agentId());
        assertEquals("model-" + AGENT_MODEL_ID, context.modelConfig().getModelName());
        verify(agentService, never()).findById(EXECUTOR_AGENT_ID);
    }

    @Test
    @DisplayName("会话只有 executor_agent_id：身份取该 Agent，模型跟它的预设走")
    void executorAgentSessionResolvesThatAgent() {
        stubSession(SessionVO.builder().id(SESSION_ID).executorAgentId(EXECUTOR_AGENT_ID).build());

        RuntimeContext context = preparer.prepare(command(false));

        assertNull(context.teamId());
        assertEquals(EXECUTOR_AGENT_ID, context.agentId());
        assertEquals(AGENT_MODEL_ID, context.executionContext().modelConfigId());
        assertEquals(String.valueOf(EXECUTOR_AGENT_ID), preparer.buildRequest(new RequestPreparer.ExecutorProfile("test", "prompt", List.of(), List.of(), false), context)
                .runtimeParametersOrDefault().getAttributes().get(ExecutionAttributes.AGENT_ID));
    }

    @Test
    @DisplayName("思考强度随请求透传：Agent 声明的自定义强度原样带到请求，冻结的模型配置只留全局设置")
    void agentDeclaredEffortTravelsOnTheRequest() {
        stubSession(SessionVO.builder().id(SESSION_ID).executorAgentId(EXECUTOR_AGENT_ID).build());
        when(settingsProvider.current()).thenReturn(Optional.of(SettingsView.builder()
                .modelId(SETTINGS_MODEL_ID).reasoningEffort("high").teamSize(10).build()));
        AgentVO agent = new AgentVO();
        agent.setId(EXECUTOR_AGENT_ID);
        agent.setModelId(AGENT_MODEL_ID);
        agent.setPermissionMode(AgentPermissionMode.APPROVAL_REQUIRED.name());
        agent.setReasoningEffort("ultra");
        when(agentService.findById(EXECUTOR_AGENT_ID)).thenReturn(Result.success(agent));

        RuntimeContext context = preparer.prepare(command(false));
        AgentRequest request = preparer.buildRequest(
                new RequestPreparer.ExecutorProfile("test", "prompt", List.of(), List.of(), false), context);

        assertEquals("ultra", request.getReasoningEffort(), "无法命中预设的强度是自定义强度，原样透传");
        assertEquals("high", context.modelConfig().getReasoningEffort(), "全局设置仍留在模型配置里做兑底");
    }

    @Test
    @DisplayName("Agent 未声明思考强度：请求不写强度，框架按模型配置上的全局设置生效")
    void undeclaredEffortInheritsTheGlobalSetting() {
        stubSession(SessionVO.builder().id(SESSION_ID).executorAgentId(EXECUTOR_AGENT_ID).build());
        when(settingsProvider.current()).thenReturn(Optional.of(SettingsView.builder()
                .modelId(SETTINGS_MODEL_ID).reasoningEffort("high").teamSize(10).build()));

        RuntimeContext context = preparer.prepare(command(false));
        AgentRequest request = preparer.buildRequest(
                new RequestPreparer.ExecutorProfile("test", "prompt", List.of(), List.of(), false), context);

        assertNull(request.getReasoningEffort(), "请求不写强度才让模型配置上的全局设置生效");
        assertEquals("high", context.modelConfig().getReasoningEffort(), "全局设置仍留在模型配置里做兑底");
    }

    @Test
    @DisplayName("两列皆空：未指定执行体即内置默认智能体，模型仍取全局设置里的默认模型")
    void bareSessionFallsBackToDefaultAgentAndUsesGlobalModel() {
        stubSession(SessionVO.builder().id(SESSION_ID).build());

        RuntimeContext context = preparer.prepare(command(false));

        assertEquals(RequestPreparerTestSupport.DEFAULT_AGENT_ID, context.agentId(), "未指定执行体即默认智能体");
        assertEquals("model-" + SETTINGS_MODEL_ID, context.modelConfig().getModelName());
        assertEquals(SETTINGS_MODEL_ID, context.executionContext().modelConfigId());
        verify(agentService, never()).findById(EXECUTOR_AGENT_ID);
    }

    @Test
    @DisplayName("默认智能体配了完全访问但本轮是计划模式：生效档位仍被收口为只读审阅")
    void fullAccessGlobalModeWithPlanIntentCollapsesToReadOnly() {
        stubSession(SessionVO.builder().id(SESSION_ID).build());
        stubDefaultAgentMode(AgentPermissionMode.FULL_ACCESS);

        RuntimeContext context = preparer.prepare(command(true));

        assertEquals(AgentPermissionMode.READ_ONLY_REVIEW, context.permissionMode());
        assertEquals(AgentPermissionMode.READ_ONLY_REVIEW, context.executionContext().permissionMode());
    }

    @Test
    @DisplayName("默认智能体的档位就是全局权限：它选了代我审批，未指定执行体的会话就是代我审批")
    void defaultAgentPermissionIsTheGlobalTier() {
        stubSession(SessionVO.builder().id(SESSION_ID).build());
        stubDefaultAgentMode(AgentPermissionMode.DELEGATED_APPROVAL);

        RuntimeContext context = preparer.prepare(command(false));

        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, context.permissionMode());
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, context.executionContext().permissionMode());
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL,
                AgentPermissionMode.from(preparer.buildRequest(new RequestPreparer.ExecutorProfile("test", "prompt", List.of(), List.of(), false), context)
                        .runtimeParametersOrDefault().getAttributes()));
    }

    @Test
    @DisplayName("会话绑定了执行体：本轮档位读该 Agent 自己的，不读默认智能体的")
    void executorAgentOwnPermissionModeDrivesTheRun() {
        stubSession(SessionVO.builder().id(SESSION_ID).executorAgentId(EXECUTOR_AGENT_ID).build());
        stubAgent(EXECUTOR_AGENT_ID, AgentPermissionMode.FULL_ACCESS);
        stubDefaultAgentMode(AgentPermissionMode.APPROVAL_REQUIRED);

        RuntimeContext context = preparer.prepare(command(false));

        assertEquals(AgentPermissionMode.FULL_ACCESS, context.permissionMode());
        assertEquals(AgentPermissionMode.FULL_ACCESS, context.executionContext().permissionMode());
    }

    @Test
    @DisplayName("执行体跟随默认档位：根执行继承默认智能体的档位")
    void agentFollowingDefaultInheritsGlobalTier() {
        stubSession(SessionVO.builder().id(SESSION_ID).executorAgentId(EXECUTOR_AGENT_ID).build());
        AgentVO agent = new AgentVO();
        agent.setId(EXECUTOR_AGENT_ID);
        agent.setModelId(AGENT_MODEL_ID);
        agent.setFollowDefaultPermission(true);
        when(agentService.findById(EXECUTOR_AGENT_ID)).thenReturn(Result.success(agent));
        stubDefaultAgentMode(AgentPermissionMode.DELEGATED_APPROVAL);

        RuntimeContext context = preparer.prepare(command(false));

        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, context.permissionMode());
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, context.executionContext().permissionMode());
    }

    @Test
    @DisplayName("团队会话：档位读指挥者自己的")
    void teamSessionUsesCommanderPermissionMode() {
        stubSession(SessionVO.builder().id(SESSION_ID).teamId(TEAM_ID).build());
        stubAgent(COMMANDER_AGENT_ID, AgentPermissionMode.DELEGATED_APPROVAL);

        RuntimeContext context = preparer.prepare(command(false));

        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, context.permissionMode());
    }

    @Test
    @DisplayName("/plan 落在只读访问档位上：允许受理，仍以只读执行并标记 PLAN_MODE 与模型侧规划指引")
    void planCommandIsAcceptedUnderReadOnlyAccessTier() {
        stubSession(SessionVO.builder().id(SESSION_ID).build());
        stubDefaultAgentMode(AgentPermissionMode.READ_ONLY_REVIEW);

        RuntimeContext context = preparer.prepare(command(true));

        assertEquals(AgentPermissionMode.READ_ONLY_REVIEW, context.permissionMode());
        assertTrue(context.plan());
        assertTrue(context.pendingUserMessage().text().contains("create_plan"),
                "发给模型的消息应追加规划模式指引");
        assertTrue(context.pendingUserMessage().text().contains("decisions"));
        assertTrue(context.pendingUserMessage().text().contains("require_choice"));
        assertEquals("你好", context.displayUserMessage().text(), "用户展示原文不得混入规划指引");
        var request = preparer.buildRequest(
                new RequestPreparer.ExecutorProfile("test", "prompt", List.of(), List.of(), false), context);
        assertEquals(Boolean.TRUE,
                request.runtimeParametersOrDefault().getAttributes().get(ExecutionAttributes.PLAN_MODE));
        assertFalse(request.getContextSpec().getSystemPrompt().contains("规划模式指引"),
                "严禁改写 systemPrompt 以保前缀缓存");
    }

    @Test
    @DisplayName("普通轮次不设置 PLAN_MODE 且不追加规划指引")
    void normalRoundOmitsPlanModeAndGuidance() {
        stubSession(SessionVO.builder().id(SESSION_ID).build());
        stubDefaultAgentMode(AgentPermissionMode.FULL_ACCESS);

        RuntimeContext context = preparer.prepare(command(false));
        var request = preparer.buildRequest(
                new RequestPreparer.ExecutorProfile("test", "prompt", List.of(), List.of(), false), context);

        assertFalse(request.runtimeParametersOrDefault().getAttributes().containsKey(ExecutionAttributes.PLAN_MODE));
        assertEquals("你好", context.pendingUserMessage().text());
    }

    @Test
    @DisplayName("/plan 轮次把生效档位收口为只读访问，写工具与终端一并拦掉")
    void planCommandForcesReadOnlyAccessForTheRound() {
        stubSession(SessionVO.builder().id(SESSION_ID).build());
        stubDefaultAgentMode(AgentPermissionMode.FULL_ACCESS);

        RuntimeContext context = preparer.prepare(command(true));

        assertEquals(AgentPermissionMode.READ_ONLY_REVIEW, context.permissionMode(),
                "/plan 是不落库的单轮开关，本轮以只读访问档位执行");
        assertTrue(context.plan());
    }
}
