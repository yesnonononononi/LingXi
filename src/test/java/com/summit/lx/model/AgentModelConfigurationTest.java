package com.summit.lx.model;

import com.summit.core.conf.TextModelConfig;
import com.summit.core.model.ModelProtocol;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.execution.RuntimeConfigurationTestSupport;
import com.summit.lx.mcp.application.service.McpService;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.execution.application.service.RuntimeConfigurationService;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.tools.ToolListProcessorTestSupport;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.application.chat.RequestPreparer;
import com.summit.lx.workflow.application.chat.RequestPreparerTestSupport;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import com.summit.lx.workflow.application.runtime.LocalRootAgentPreparationStrategy;
import com.summit.lx.workflow.application.runtime.RootAgentPreparationStrategy;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 根链路的模型与思考强度解析：显式 modelId → 默认模型 → 报错；
 * Agent 声明的档位压过全局设置，未声明时沿用全局设置。
 */
class AgentModelConfigurationTest {
    private final ModelService models = mock(ModelService.class);
    private final SettingsProvider settings = mock(SettingsProvider.class);
    private final AgentService agents = mock(AgentService.class);

    private RequestPreparer rootPreparer() {
        return RequestPreparerTestSupport.builder()
                .modelService(models)
                .settingsProvider(settings)
                .agentService(agents)
                .toolListProcessor(ToolListProcessorTestSupport.create())
                .runtimeConfigurations(RuntimeConfigurationTestSupport.create())
                .build();
    }

    /** 本地根会话的模型与思考强度解析已收口到这个策略，不再藏在请求装配器里。 */
    private LocalRootAgentPreparationStrategy strategy() {
        return new LocalRootAgentPreparationStrategy(models, agents, mock(McpService.class),
                mock(RuntimeConfigurationService.class));
    }

    private static RootAgentPreparationStrategy.ModelBindingInput bindingInput(Long agentId, Long modelId,
                                                                                SettingsView settings) {
        return new RootAgentPreparationStrategy.ModelBindingInput(agentId, modelId, settings, null);
    }

    @Test
    void rootResolvesExplicitThenSettingsThenFails() {
        LocalRootAgentPreparationStrategy strategy = strategy();
        SettingsView selected = SettingsView.builder()
                .modelId(99L).maxTokens(1234).reasoningEffort("high").teamSize(10).build();
        TextModelConfig explicit = config("explicit");
        TextModelConfig fallback = config("settings");
        when(models.resolveRuntimeConfig(7L, selected)).thenReturn(new RuntimeModel(explicit, false));
        when(models.resolveRuntimeConfig(99L, selected)).thenReturn(new RuntimeModel(fallback, false));
        // 显式 modelId 优先；未指定时回落单例设置（user_configs.model_id）。
        assertSame(explicit, strategy.resolveModelBinding(bindingInput(null, 7L, selected)).modelConfig());
        assertSame(fallback, strategy.resolveModelBinding(bindingInput(null, null, selected)).modelConfig());
        // 无显式、无设置：业务侧不再读 lingxi.agent.model.conf.*，直接报「未配置可用的模型连接」。
        SettingsView unconfigured = SettingsView.builder()
                .maxTokens(1000).reasoningEffort("low").teamSize(10).build();
        ClientException error = assertThrows(ClientException.class,
                () -> strategy.resolveModelBinding(bindingInput(null, null, unconfigured)));
        assertTrue(error.getMessage().contains("未配置可用的模型连接"));
    }

    @Test
    void agentDeclaredEffortWinsWithoutRewritingTheModelConfig() {
        LocalRootAgentPreparationStrategy strategy = strategy();
        SettingsView selected = SettingsView.builder()
                .modelId(99L).maxTokens(1234).reasoningEffort("high").teamSize(10).build();
        when(models.resolveRuntimeConfig(99L, selected)).thenReturn(resolved(selected, "default"));
        when(agents.findById(7L)).thenReturn(Result.success(agent(7L, "low")));

        RuntimeContext.RunProfile.ModelBinding binding = strategy.resolveModelBinding(bindingInput(7L, null, selected));

        assertEquals("high", binding.modelConfig().getReasoningEffort(),
                "模型配置只落全局设置：Agent 的强度随请求透传，不写进冻结的配置修订");
        assertEquals("low", binding.reasoningEffort(),
                "Agent 声明的强度压过全局设置，否则同一 Agent 在根执行与委派里下发两个强度");
    }

    @Test
    void agentWithoutDeclaredEffortKeepsTheGlobalSetting() {
        LocalRootAgentPreparationStrategy strategy = strategy();
        SettingsView selected = SettingsView.builder()
                .modelId(99L).maxTokens(1234).reasoningEffort("high").teamSize(10).build();
        when(models.resolveRuntimeConfig(99L, selected)).thenReturn(resolved(selected, "default"));
        when(agents.findById(7L)).thenReturn(Result.success(agent(7L, null)));

        assertNull(strategy.resolveModelBinding(bindingInput(7L, null, selected)).reasoningEffort(),
                "Agent 未声明强度：请求不写强度，由模型配置上的全局设置生效");
    }

    @Test
    void agentFollowingDefaultModelUsesTheSelectedDefault() {
        RequestPreparer root = rootPreparer();
        SettingsView selected = SettingsView.builder().modelId(99L).teamSize(10).build();
        AgentVO followDefault = agent(7L, null);
        followDefault.setModelId(null);
        followDefault.setFollowDefaultModel(true);
        when(agents.findById(7L)).thenReturn(Result.success(followDefault));

        assertEquals(99L, (Long) ReflectionTestUtils.invokeMethod(root, "requireAgentPresetModel", 7L, selected),
                "显式勾选跟随默认模型时取设置里选中的那个");
    }

    @Test
    void agentFollowingDefaultModelWithoutDefaultFailsWithActionableMessage() {
        RequestPreparer root = rootPreparer();
        SettingsView noDefault = SettingsView.builder().teamSize(10).build();
        AgentVO followDefault = agent(7L, null);
        followDefault.setModelId(null);
        followDefault.setFollowDefaultModel(true);
        when(agents.findById(7L)).thenReturn(Result.success(followDefault));

        ClientException error = assertThrows(ClientException.class,
                () -> ReflectionTestUtils.invokeMethod(root, "requireAgentPresetModel", 7L, noDefault));
        assertTrue(error.getMessage().contains("默认模型"), "缺默认模型时要说清缺什么：" + error.getMessage());
    }

    @Test
    void agentWithoutModelAndWithoutFollowDefaultFailsInsteadOfFallingBack() {
        RequestPreparer root = rootPreparer();
        SettingsView selected = SettingsView.builder().modelId(99L).teamSize(10).build();
        AgentVO unconfigured = agent(7L, null);
        unconfigured.setModelId(null);
        when(agents.findById(7L)).thenReturn(Result.success(unconfigured));

        ClientException error = assertThrows(ClientException.class,
                () -> ReflectionTestUtils.invokeMethod(root, "requireAgentPresetModel", 7L, selected));
        assertTrue(error.getMessage().contains("未配置基座模型"),
                "未绑定模型且未勾选跟随不得静默回落默认模型：" + error.getMessage());
    }

    private static AgentVO agent(Long id, String reasoningEffort) {
        AgentVO agent = new AgentVO();
        agent.setId(id);
        agent.setName("浏览器操控");
        agent.setModelId(7L);
        agent.setReasoningEffort(reasoningEffort);
        return agent;
    }

    private TextModelConfig config(String name) {
        return TextModelConfig.builder().baseUrl("https://example.invalid").apiKey("test-key").modelName(name).build();
    }

    /** 与 ModelServiceImpl 同形：先按连接事实与设置装配出运行时模型（全局档位在这一步落下）。 */
    private static RuntimeModel resolved(SettingsView settings, String modelName) {
        return RuntimeModel.create(new RuntimeModel.Connection("https://example.invalid", "test-key", modelName,
                ModelProtocol.OPENAI, ModelCapability.CHAT, false, true), settings, Duration.ofSeconds(30), null, null);
    }
}
