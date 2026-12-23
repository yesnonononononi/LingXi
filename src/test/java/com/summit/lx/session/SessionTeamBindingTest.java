package com.summit.lx.session;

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
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.tools.ToolListProcessorTestSupport;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.application.chat.ChatCommand;
import com.summit.lx.workflow.application.chat.RequestPreparer;
import com.summit.lx.workflow.application.chat.RequestPreparerTestSupport;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import com.summit.lx.workspace.application.convert.WorkspaceConverter;
import com.summit.lx.workspace.application.service.WorkspaceService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 执行绑定的会话级回落回归：执行身份（团队指挥者 > 会话 {@code executor_agent_id} > 内置默认智能体）
 * 一律以库中会话行为准，聊天请求既不带也不覆盖它，且指挥者 / 模型回落链路与首轮完全一致。
 */
class SessionTeamBindingTest {

    private final SessionService sessionService = mock(SessionService.class);
    private final WorkspaceService workspaceService = mock(WorkspaceService.class);
    private final ModelService modelService = mock(ModelService.class);
    private final WorkspaceConverter workspaceConverter = mock(WorkspaceConverter.class);
    private final ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
    private final ModelContextService modelContextService = mock(ModelContextService.class);
    private final AgentService agentService = mock(AgentService.class);
    private final TeamService teamService = mock(TeamService.class);
    private final SettingsProvider settingsProvider = mock(SettingsProvider.class);
    private final com.summit.lx.session.domain.repo.SessionRepository sessionRepository =
            mock(com.summit.lx.session.domain.repo.SessionRepository.class);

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
            .agentService(agentService)
            .teamService(teamService)
            .runtimeConfigurations(RuntimeConfigurationTestSupport.create())
            .build();

    private static final long SESSION_ID = 500L;
    private static final long TEAM_ID = 3L;
    private static final long COMMANDER_AGENT_ID = 7L;
    private static final long EXECUTOR_AGENT_ID = 5L;

    private SessionTeamBindingTest stubTeam(long teamId, long commanderAgentId) {
        TeamVO team = TeamVO.builder().id(teamId).name("主理人团队").commanderAgentId(commanderAgentId).build();
        when(teamService.findById(teamId)).thenReturn(Result.success(team));
        return this;
    }

    private static SessionVO boundSession(Long teamId, Long executorAgentId) {
        return SessionVO.builder().id(SESSION_ID).name("团队会话")
                .rootSessionId(0L).cwd(null).teamId(teamId).executorAgentId(executorAgentId).build();
    }

    private void stubPrepareHappyPath() {
        when(modelService.findById(anyLong())).thenAnswer(invocation -> Result.success(
                ModelConfigVO.builder().id(invocation.getArgument(0, Long.class)).build()));
        when(modelContextService.find(SESSION_ID)).thenReturn(Optional.empty());
        when(modelService.resolveRuntimeConfig(anyLong(), any())).thenReturn(new RuntimeModel(
                TextModelConfig.builder().baseUrl("https://example.invalid").apiKey("test-key")
                        .modelName("test-model").build(), false));
        // 未指定执行体的会话落到内置默认智能体上，模型仍取全局设置里的默认模型。
        RequestPreparerTestSupport.stubDefaultAgent(agentService);
    }

    private void stubAgent(long agentId, long presetModelId) {
        AgentVO agent = new AgentVO();
        agent.setId(agentId);
        agent.setModelId(presetModelId);
        when(agentService.findById(agentId)).thenReturn(Result.success(agent));
    }

    @Test
    @DisplayName("已有团队会话：团队绑定来自库中记录，指挥者/模型照常回落")
    void existingSessionFallsBackToPersistedTeam() {
        stubTeam(TEAM_ID, COMMANDER_AGENT_ID).stubPrepareHappyPath();
        when(sessionService.findById(SESSION_ID)).thenReturn(Result.success(boundSession(TEAM_ID, null)));
        stubAgent(COMMANDER_AGENT_ID, 99L);

        RuntimeContext context = preparer.prepare(
                new ChatCommand("继续委派", SESSION_ID, null, null, null, false, null, null));

        assertEquals(TEAM_ID, context.teamId(), "团队绑定来自库中记录");
        assertEquals(COMMANDER_AGENT_ID, context.agentId(), "指挥者回落链路与首轮一致");
        verify(teamService).findById(TEAM_ID);
        verify(sessionService, never()).ensureDraft(anyString(), any(), any());
    }

    @Test
    @DisplayName("换绑后的会话：下一轮直接按新团队编排（请求不携带 teamId，无从覆盖）")
    void reboundTeamTakesEffectNextTurn() {
        long reboundTeamId = 9L;
        stubTeam(reboundTeamId, COMMANDER_AGENT_ID).stubPrepareHappyPath();
        when(sessionService.findById(SESSION_ID)).thenReturn(Result.success(boundSession(reboundTeamId, null)));
        stubAgent(COMMANDER_AGENT_ID, 99L);

        RuntimeContext context = preparer.prepare(
                new ChatCommand("继续委派", SESSION_ID, null, null, null, false, null, null));

        assertEquals(reboundTeamId, context.teamId(),
                "换绑经 /execution-binding 落库后，编排按新团队取值");
        verify(teamService, never()).findById(TEAM_ID);
        verify(teamService).findById(reboundTeamId);
    }

    @Test
    @DisplayName("新会话（无会话行）：未指定执行体，本轮由内置默认智能体承载")
    void newSessionHasNoTeamUntilCreated() {
        stubPrepareHappyPath();
        // sessionId 为空 ⇒ 走创建分支；预建会话不携带执行绑定（前端尚未选中时的情形）。
        // 预建是幂等的：返回的会话视图直接就是本轮要用的会话，不需要再回读一次。
        when(sessionService.ensureDraft(anyString(), isNull(), any()))
                .thenReturn(Result.success(boundSession(null, null)));

        RuntimeContext context = preparer.prepare(
                new ChatCommand("开始委派", null, 99L, null, null, false, null, null));

        assertNull(context.teamId(), "新会话尚未绑定团队，本轮不是团队会话");
        assertEquals(RequestPreparerTestSupport.DEFAULT_AGENT_ID, context.agentId(),
                "新会话尚未绑定执行体，本轮按内置默认智能体编排");
        verify(sessionService).ensureDraft(anyString(), isNull(), any());
    }

    @Test
    @DisplayName("非团队会话（库中 teamId 为 null）：不触发指挥者回落，身份取会话执行体")
    void unboundSessionSkipsTeamFallback() {
        stubPrepareHappyPath();
        when(sessionService.findById(SESSION_ID))
                .thenReturn(Result.success(boundSession(null, EXECUTOR_AGENT_ID)));
        stubAgent(EXECUTOR_AGENT_ID, 88L);

        RuntimeContext context = preparer.prepare(
                new ChatCommand("普通直聊", SESSION_ID, null, null, null, false, null, null));

        assertNull(context.teamId());
        assertEquals(EXECUTOR_AGENT_ID, context.agentId(), "执行身份来自会话行的 executor_agent_id");
        verify(teamService, never()).findById(any());
    }

    @Test
    @DisplayName("会话绑定的执行体：身份随本轮下发到执行属性")
    void selectedAgentFlowsToExecutionAttributes() {
        stubPrepareHappyPath();
        when(sessionService.findById(SESSION_ID))
                .thenReturn(Result.success(boundSession(null, EXECUTOR_AGENT_ID)));
        when(settingsProvider.current()).thenReturn(Optional.of(
                SettingsView.builder().modelId(99L).teamSize(10).build()));
        stubAgent(EXECUTOR_AGENT_ID, 88L);

        RuntimeContext context = preparer.prepare(
                new ChatCommand("普通直聊", SESSION_ID, null, null, null, false, null, null));
        AgentRequest request = preparer.buildRequest(new RequestPreparer.ExecutorProfile("test", "Agent prompt", null, List.of(), false), context);

        assertEquals(EXECUTOR_AGENT_ID, context.agentId());
        assertEquals(String.valueOf(EXECUTOR_AGENT_ID),
                request.runtimeParametersOrDefault().getAttributes().get(ExecutionAttributes.AGENT_ID));
    }

    @Test
    @DisplayName("团队优先于会话执行体：指挥者接管本轮身份")
    void teamCommanderWinsOverExecutor() {
        stubTeam(TEAM_ID, COMMANDER_AGENT_ID).stubPrepareHappyPath();
        when(sessionService.findById(SESSION_ID))
                .thenReturn(Result.success(boundSession(TEAM_ID, EXECUTOR_AGENT_ID)));
        stubAgent(COMMANDER_AGENT_ID, 99L);

        RuntimeContext context = preparer.prepare(
                new ChatCommand("指定角色", SESSION_ID, null, null, null, false, null, null));

        assertEquals(COMMANDER_AGENT_ID, context.agentId());
        verify(agentService, never()).findById(EXECUTOR_AGENT_ID);
    }

    @Test
    @DisplayName("会话既无团队也无执行体：本轮由内置默认智能体承载，身份随执行属性下发")
    void noSelectedAgentFallsBackToDefaultAgent() {
        stubPrepareHappyPath();
        when(sessionService.findById(SESSION_ID)).thenReturn(Result.success(boundSession(null, null)));
        when(settingsProvider.current()).thenReturn(Optional.of(
                SettingsView.builder().modelId(99L).teamSize(10).build()));

        RuntimeContext context = preparer.prepare(
                new ChatCommand("默认智能体", SESSION_ID, 99L, null, null, false, null, null));
        AgentRequest request = preparer.buildRequest(new RequestPreparer.ExecutorProfile("test", "", null, List.of(), false), context);

        assertEquals(RequestPreparerTestSupport.DEFAULT_AGENT_ID, context.agentId(),
                "未指定执行体即内置默认智能体，对话只有 Agent 单一语义");
        assertEquals(String.valueOf(RequestPreparerTestSupport.DEFAULT_AGENT_ID),
                request.runtimeParametersOrDefault().getAttributes().get(ExecutionAttributes.AGENT_ID));
    }
}
