package com.summit.dp.workflow.application.chat;

import com.summit.core.conf.TextModelConfig;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.agent.application.service.AgentService;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.execution.RuntimeConfigurationTestSupport;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.model.application.vo.ModelConfigVO;
import com.summit.dp.model.application.vo.RuntimeModel;
import com.summit.dp.session.application.service.ConversationTranscriptService;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.model.WorkspaceType;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.shared.vo.WorkspaceVO;
import com.summit.dp.team.application.service.TeamService;
import com.summit.dp.team.application.vo.TeamVO;
import com.summit.dp.tools.ToolListProcessorTestSupport;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.vo.SettingsView;
import com.summit.dp.workspace.application.convert.WorkspaceConverter;
import com.summit.dp.workspace.application.service.WorkspaceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 读侧单点 {@code RequestPreparer#resolveBinding}：身份三级（团队指挥者 > 会话执行体 > 无 Agent）
 * 与档位（任务覆写 > 全局设置 → 只读收口），以及受理时把发送意图写回会话行。
 *
 * <p>身份来自会话行、模型仍按全局设置 / Agent 预设解析、审批档位是全局设置：
 * 这里同时钉住三者没有互相污染。</p>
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
                TextModelConfig.builder().modelName("model-" + invocation.getArgument(0, Long.class)).build(), false));
        when(modelService.findById(anyLong())).thenAnswer(invocation -> Result.success(
                ModelConfigVO.builder().id(invocation.getArgument(0, Long.class)).build()));
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(Session.builder()
                .id(SESSION_ID).rootSessionId(0L).historyRevision(1L).draftKey(null).build()));
        when(teamService.findById(TEAM_ID)).thenReturn(Result.success(
                TeamVO.builder().id(TEAM_ID).name("主理人团队").commanderAgentId(COMMANDER_AGENT_ID).build()));
        stubAgent(COMMANDER_AGENT_ID);
        stubAgent(EXECUTOR_AGENT_ID);
    }

    private void stubAgent(long agentId) {
        AgentVO agent = new AgentVO();
        agent.setId(agentId);
        agent.setModelId(AGENT_MODEL_ID);
        when(agentService.findById(agentId)).thenReturn(Result.success(agent));
    }

    private void stubSession(SessionVO session) {
        when(sessionService.findById(SESSION_ID)).thenReturn(Result.success(session));
    }

    private static ChatCommand command(SubmitMode mode) {
        return new ChatCommand("你好", SESSION_ID, null, null, null, null, mode, null, null);
    }

    @Test
    @DisplayName("会话绑了团队：身份取指挥者，会话执行体被团队接管（不参与本轮）")
    void teamSessionResolvesCommanderIdentity() {
        stubSession(SessionVO.builder().id(SESSION_ID).teamId(TEAM_ID)
                .executorAgentId(EXECUTOR_AGENT_ID).build());

        RuntimeContext context = preparer.prepare(command(SubmitMode.AUTO));

        assertEquals(TEAM_ID, context.teamId());
        assertEquals(COMMANDER_AGENT_ID, context.agentId());
        assertEquals("model-" + AGENT_MODEL_ID, context.modelConfig().getModelName());
        verify(agentService, never()).findById(EXECUTOR_AGENT_ID);
    }

    @Test
    @DisplayName("会话只有 executor_agent_id：身份取该 Agent，模型跟它的预设走")
    void executorAgentSessionResolvesThatAgent() {
        stubSession(SessionVO.builder().id(SESSION_ID).executorAgentId(EXECUTOR_AGENT_ID).build());

        RuntimeContext context = preparer.prepare(command(SubmitMode.AUTO));

        assertNull(context.teamId());
        assertEquals(EXECUTOR_AGENT_ID, context.agentId());
        assertEquals(AGENT_MODEL_ID, context.executionContext().modelConfigId());
        assertEquals(String.valueOf(EXECUTOR_AGENT_ID), preparer.buildRequest("prompt", context, List.of())
                .runtimeParametersOrDefault().getAttributes().get(ExecutionAttributes.AGENT_ID));
    }

    @Test
    @DisplayName("两列皆空：本轮无 Agent，模型仍取全局设置里的默认模型")
    void bareSessionHasNoAgentAndUsesGlobalModel() {
        stubSession(SessionVO.builder().id(SESSION_ID).build());

        RuntimeContext context = preparer.prepare(command(SubmitMode.AUTO));

        assertNull(context.agentId());
        assertEquals("model-" + SETTINGS_MODEL_ID, context.modelConfig().getModelName());
        assertEquals(SETTINGS_MODEL_ID, context.executionContext().modelConfigId());
        verify(agentService, never()).findById(anyLong());
    }

    @Test
    @DisplayName("全局配了完全访问但本轮是计划模式：生效档位仍被收口为只读审阅")
    void fullAccessGlobalModeWithPlanIntentCollapsesToReadOnly() {
        stubSession(SessionVO.builder().id(SESSION_ID).build());
        when(settingsProvider.current()).thenReturn(Optional.of(SettingsView.builder()
                .modelId(SETTINGS_MODEL_ID).teamSize(10)
                .permissionMode(AgentPermissionMode.FULL_ACCESS).build()));

        RuntimeContext context = preparer.prepare(command(SubmitMode.PLAN));

        assertEquals(AgentPermissionMode.READ_ONLY_REVIEW, context.permissionMode());
        assertEquals(AgentPermissionMode.READ_ONLY_REVIEW, context.executionContext().permissionMode());
        verify(workspaceConverter).toSpec(nullable(WorkspaceVO.class), any(WorkspaceType.class),
                eq(AgentPermissionMode.READ_ONLY_REVIEW));
    }

    @Test
    @DisplayName("档位跟着全局设置走：全局选了代我审批，本轮就是代我审批")
    void globalSettingsPermissionModeDrivesTheRun() {
        stubSession(SessionVO.builder().id(SESSION_ID).build());
        when(settingsProvider.current()).thenReturn(Optional.of(SettingsView.builder()
                .modelId(SETTINGS_MODEL_ID).teamSize(10)
                .permissionMode(AgentPermissionMode.DELEGATED_APPROVAL).build()));

        RuntimeContext context = preparer.prepare(command(SubmitMode.AUTO));

        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, context.permissionMode());
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, context.executionContext().permissionMode());
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL,
                AgentPermissionMode.from(preparer.buildRequest("prompt", context, List.of())
                        .runtimeParametersOrDefault().getAttributes()));
    }

    @Test
    @DisplayName("会话行有档位覆写：优先于全局设置")
    void sessionOverrideWinsOverGlobalSettings() {
        stubSession(SessionVO.builder().id(SESSION_ID)
                .permissionMode(AgentPermissionMode.FULL_ACCESS.name()).build());
        when(settingsProvider.current()).thenReturn(Optional.of(SettingsView.builder()
                .modelId(SETTINGS_MODEL_ID).teamSize(10)
                .permissionMode(AgentPermissionMode.DELEGATED_APPROVAL).build()));

        RuntimeContext context = preparer.prepare(command(SubmitMode.AUTO));

        assertEquals(AgentPermissionMode.FULL_ACCESS, context.permissionMode());
    }

    @Test
    @DisplayName("全局未配档位：按默认档生效")
    void missingGlobalModeFallsBackToDefault() {
        stubSession(SessionVO.builder().id(SESSION_ID).build());

        RuntimeContext context = preparer.prepare(command(SubmitMode.AUTO));

        assertEquals(AgentPermissionMode.DEFAULT, context.permissionMode());
    }

    @Test
    @DisplayName("受理这一刻把本轮发送意图写回会话行（界面徽标与斜杠命令读的是这一列）")
    void commitWritesSubmitModeToSessionRow() {
        stubSession(SessionVO.builder().id(SESSION_ID).build());
        when(chatTurnService.acceptTurn(anyLong(), any(), any(), any(), any(), any(), any())).thenReturn(9001L);
        RuntimeContext context = preparer.prepare(command(SubmitMode.PLAN));

        Long turnId = preparer.commitUserMessage(context);

        assertEquals(9001L, turnId);
        verify(sessionRepository).changeSubmitMode(SESSION_ID, SubmitMode.PLAN);
    }
}
