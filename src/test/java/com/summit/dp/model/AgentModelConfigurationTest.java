package com.summit.dp.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.agent.application.service.AgentService;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.execution.RuntimeConfigurationTestSupport;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.model.application.vo.RuntimeModel;
import com.summit.dp.model.domain.ModelNoFoundException;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.ToolListProcessorTestSupport;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.vo.SettingsView;
import com.summit.dp.workflow.application.chat.BusinessSystemPromptBuilder;
import com.summit.dp.workflow.application.chat.RequestPreparer;
import com.summit.dp.workflow.application.chat.RequestPreparerTestSupport;
import com.summit.dp.workflow.infrastructure.policy.SkillRootResolver;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.CallSubAgentTool;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.SubAgentToolScope;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.delegation.SubAgentRequestFactory;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentModelConfigurationTest {
    private final ModelService models = mock(ModelService.class);
    private final SettingsProvider settings = mock(SettingsProvider.class);
    private final AgentService agents = mock(AgentService.class);
    private final CallSubAgentTool child = new CallSubAgentTool(new ObjectMapper(), agents, null,
            new SubAgentRequestFactory(null, models, settings, null, new SkillRootResolver(""), new BusinessSystemPromptBuilder(""), ToolListProcessorTestSupport.create(), RuntimeConfigurationTestSupport.create(), List.of()),
            null, null, new SubAgentToolScope(null), null, null);
    /** 子模型解析已下沉到请求组装器，这里直接打它，避免再经工具入口绕行。 */
    private final SubAgentRequestFactory childModels = new SubAgentRequestFactory(null, models, settings, null,
            new SkillRootResolver(""), new BusinessSystemPromptBuilder(""), ToolListProcessorTestSupport.create(), RuntimeConfigurationTestSupport.create(), List.of());

    @Test void unconfiguredChildFailsBeforeCreatingSessionOrInvokingModel() {
        AgentVO agent = new AgentVO();
        agent.setId(7L);
        when(agents.findById(7L)).thenReturn(Result.success(agent));
        ToolExecution execution = mock(ToolExecution.class);
        when(execution.getArgs()).thenReturn("{\"agentId\":7,\"task\":\"work\",\"workDir\":\"/work\"}");
        // 团队身份随 attributes 流动：等价于根请求携带 TEAM_ID=1（替代旧 ThreadLocal 绑定）。
        when(execution.getAttributes()).thenReturn(Map.of(ExecutionAttributes.TEAM_ID, "1"));
        ToolExecuteResult result = child.execute(execution);
        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("子 Agent 未配置模型"));
        verifyNoInteractions(models, settings);
    }

    @Test void missingChildModelNeverFallsBackToSettings() {
        ClientException error = assertThrows(ClientException.class,
                () -> ReflectionTestUtils.invokeMethod(childModels, "resolveChildModel", (Object) null));
        assertTrue(error.getMessage().contains("子 Agent 未配置模型"));
        verifyNoInteractions(models, settings);
    }

    @Test void configuredChildUsesItsOwnIdAndRuntimeSettings() {
        SettingsView selected = SettingsView.builder()
                .modelId(99L).maxTokens(1234).reasoningEffort("high").teamSize(10).build();
        TextModelConfig configured = config("child");
        when(settings.current()).thenReturn(Optional.of(selected));
        when(models.resolveRuntimeConfig(7L, selected)).thenReturn(new RuntimeModel(configured, false));
        AgentVO agent = new AgentVO();
        agent.setId(7L);
        agent.setModelId(7L);
        assertSame(configured, ((RuntimeModel) ReflectionTestUtils.invokeMethod(childModels, "resolveChildModel", agent)).config());
        verify(models).resolveRuntimeConfig(7L, selected);
        verifyNoMoreInteractions(models);
    }

    @Test void deletedChildPresetModelFailsWithActionableMessage() {
        AgentVO agent = new AgentVO();
        agent.setId(7L);
        agent.setName("评审员");
        agent.setModelId(7L);
        when(settings.current()).thenReturn(Optional.empty());
        when(models.resolveRuntimeConfig(7L, null)).thenThrow(new ModelNoFoundException());

        ClientException error = assertThrows(ClientException.class,
                () -> ReflectionTestUtils.invokeMethod(childModels, "resolveChildModel", agent));
        assertTrue(error.getMessage().contains("已被删除"));
        assertTrue(error.getMessage().contains("评审员"));
    }

    @Test void rootResolvesExplicitThenSettingsThenFails() {
        RequestPreparer root = RequestPreparerTestSupport.builder()
                .modelService(models)
                .settingsProvider(settings)
                .toolListProcessor(ToolListProcessorTestSupport.create())
                .runtimeConfigurations(RuntimeConfigurationTestSupport.create())
                .build();
        SettingsView selected = SettingsView.builder()
                .modelId(99L).maxTokens(1234).reasoningEffort("high").teamSize(10).build();
        TextModelConfig explicit = config("explicit");
        TextModelConfig fallback = config("settings");
        when(models.resolveRuntimeConfig(7L, selected)).thenReturn(new RuntimeModel(explicit, false));
        when(models.resolveRuntimeConfig(99L, selected)).thenReturn(new RuntimeModel(fallback, false));
        // 显式 modelId 优先；未指定时回落单例设置（user_configs.model_id）。
        assertSame(explicit, ((RuntimeModel) ReflectionTestUtils.invokeMethod(root, "rootModel", 7L, selected)).config());
        assertSame(fallback, ((RuntimeModel) ReflectionTestUtils.invokeMethod(root, "rootModel", null, selected)).config());
        // 无显式、无设置：业务侧不再读 lingxi.agent.model.conf.*，直接报「未配置可用的模型连接」。
        SettingsView unconfigured = SettingsView.builder()
                .maxTokens(1000).reasoningEffort("low").teamSize(10).build();
        ClientException error = assertThrows(ClientException.class,
                () -> ReflectionTestUtils.invokeMethod(root, "rootModel", null, unconfigured));
        assertTrue(error.getMessage().contains("未配置可用的模型连接"));
    }

    private TextModelConfig config(String name) {
        return TextModelConfig.builder().baseUrl("https://example.invalid").apiKey("test-key").modelName(name).build();
    }
}
