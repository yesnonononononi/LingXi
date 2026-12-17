package com.summit.dp.workflow.application.chat;

import com.summit.core.conf.TextModelConfig;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.execution.RuntimeConfigurationTestSupport;
import com.summit.dp.mcp.application.service.McpService;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.model.application.vo.RuntimeModel;
import com.summit.dp.session.InMemorySessionDraftImageStore;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.tools.ToolListProcessorTestSupport;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.vo.BypassSettings;
import com.summit.dp.user_configs.application.vo.SettingsView;
import com.summit.dp.workflow.infrastructure.policy.SkillRootResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 目标判定闸门：有进行中目标的会话，缺旁路模型时在受理前直接拒绝。
 *
 * <p>目标判定只由旁路模型裁判执行（见 {@code ReadOnlyReviewJudge}），放行只会得到
 * 「受理成功、每轮收尾挂起」。闸门落在解析阶段，因此用户消息、轮次与执行行都不会落库。</p>
 */
class RequestPreparerGoalJudgeGateTest {

    private static final long SESSION_ID = 500L;
    private static final long MODEL_ID = 7L;
    private static final long GOAL_ID = 901L;
    private static final long BYPASS_MODEL_ID = 8L;

    private final SessionService sessionService = mock(SessionService.class);
    private final SessionRepository sessionRepository = mock(SessionRepository.class);
    private final ModelService modelService = mock(ModelService.class);
    private final SettingsProvider settingsProvider = mock(SettingsProvider.class);
    private final ModelContextService modelContextService = mock(ModelContextService.class);
    private final McpService mcpService = mock(McpService.class);

    /** 装配被测对象：目标端口给出的活动目标 ID 由用例指定。 */
    private RequestPreparer preparerWithGoal(Long activeGoalId) {
        return RequestPreparerTestSupport.builder()
                .sessionService(sessionService)
                .sessionRepository(sessionRepository)
                .modelService(modelService)
                .settingsProvider(settingsProvider)
                .toolListProcessor(ToolListProcessorTestSupport.create())
                .modelContextService(modelContextService)
                .activeGoalQuery(sessionId -> activeGoalId)
                .mcpService(mcpService)
                .skillRootResolver(new SkillRootResolver(""))
                .chatImageResolver(new ChatImageResolver(new InMemorySessionDraftImageStore()))
                .systemPromptBuilder(new BusinessSystemPromptBuilder(""))
                .runtimeConfigurations(RuntimeConfigurationTestSupport.create())
                .build();
    }

    @BeforeEach
    void stubCommonPath() {
        when(sessionService.findById(SESSION_ID))
                .thenReturn(Result.success(SessionVO.builder().id(SESSION_ID).build()));
        when(sessionRepository.findById(SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(SESSION_ID).rootSessionId(0L).historyRevision(1L).build()));
        // 查不到模型上下文即视为新会话，消息基线为空。
        when(modelContextService.find(SESSION_ID)).thenReturn(Optional.empty());
        when(mcpService.currentConfig()).thenReturn(null);
        when(modelService.resolveRuntimeConfig(anyLong(), any()))
                .thenAnswer(inv -> new RuntimeModel(
                        TextModelConfig.builder().modelName("model-" + inv.getArgument(0)).build(), false));
    }

    private static ChatCommand command() {
        return new ChatCommand("你好", SESSION_ID, null, null, null, null, SubmitMode.AUTO, null, null);
    }

    /** 未配旁路模型的设置：主对话模型有绑定，{@code bypass().modelId()} 为空。 */
    private void stubSettingsWithoutBypassModel() {
        when(settingsProvider.current()).thenReturn(Optional.of(
                SettingsView.builder().modelId(MODEL_ID).teamSize(10).build()));
    }

    @Test
    @DisplayName("有进行中目标且未配旁路模型：受理前直接拒绝，并说清缺什么")
    void goalWithoutBypassModelIsRejected() {
        stubSettingsWithoutBypassModel();

        ClientException error = assertThrows(ClientException.class,
                () -> preparerWithGoal(GOAL_ID).prepare(command()));

        assertTrue(error.getMessage().contains("旁路模型"));
    }

    @Test
    @DisplayName("有进行中目标且旁路模型已配置：正常受理")
    void goalWithBypassModelPasses() {
        when(settingsProvider.current()).thenReturn(Optional.of(SettingsView.builder()
                .modelId(MODEL_ID)
                .bypass(new BypassSettings(BYPASS_MODEL_ID, false, false, false, false))
                .teamSize(10).build()));

        assertNotNull(preparerWithGoal(GOAL_ID).prepare(command()));
    }

    @Test
    @DisplayName("没有进行中目标：旁路模型是否配置都不拦这条消息")
    void sessionWithoutGoalIsNotGated() {
        stubSettingsWithoutBypassModel();

        assertNotNull(preparerWithGoal(null).prepare(command()));
    }
}
