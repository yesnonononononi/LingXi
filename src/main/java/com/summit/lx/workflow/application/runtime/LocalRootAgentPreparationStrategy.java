package com.summit.lx.workflow.application.runtime;

import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.message.content.ImageContent;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.execution.application.service.RuntimeConfigurationService;
import com.summit.lx.mcp.application.service.McpService;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.turn.domain.model.TurnModelSnapshot;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.Set;

/**
 * 本地智能体（{@link AgentKind#SYSTEM} / {@link AgentKind#CUSTOM}）根会话准备策略。
 *
 * <p>负责解析本地基座模型连接、校验识图能力、组装本地轮次模型留痕以及在受理前冻结本地模型与 MCP 配置。</p>
 */
@Component
@RequiredArgsConstructor
public class LocalRootAgentPreparationStrategy implements RootAgentPreparationStrategy {

    private static final Set<AgentKind> SUPPORTED = EnumSet.of(AgentKind.SYSTEM, AgentKind.CUSTOM);

    private final ModelService modelService;
    private final AgentService agentService;
    private final McpService mcpService;
    private final RuntimeConfigurationService runtimeConfigurations;

    @Override
    public Set<AgentKind> supportedKinds() {
        return SUPPORTED;
    }

    @Override
    public BindingPreparation prepareBinding(BindingPrepareInput input) {
        return BindingPreparation.localDefault();
    }

    @Override
    public RuntimeContext.RunProfile.ModelBinding resolveModelBinding(ModelBindingInput input) {
        RuntimeModel runtimeModel = resolveRootModel(input.requestedModelId(), input.settings());
        String reasoningEffort = resolveAgentReasoningEffort(input.agentId());
        requireVisionForImages(runtimeModel.vision(), input.modelUserMessage());
        return new RuntimeContext.RunProfile.ModelBinding(
                runtimeModel.textConfig(),
                runtimeModel.vision(),
                runtimeModel.headerTemplates(),
                reasoningEffort);
    }

    @Override
    public TurnModelSnapshot resolveTurnModelSnapshot(RuntimeContext context) {
        TextModelConfig modelConfig = context.modelConfig();
        String declaredEffort = context.profile().model().reasoningEffort();
        String reasoningEffort = declaredEffort != null
                ? declaredEffort
                : (modelConfig == null ? null : modelConfig.getReasoningEffort());
        return modelConfig == null
                ? TurnModelSnapshot.of(null, null, null)
                : TurnModelSnapshot.of(modelConfig.getModelName(), null, reasoningEffort);
    }

    @Override
    public void freezeConfigurations(RuntimeContext context) {
        runtimeConfigurations.freezeModel(context.executionContext().modelConfigId(), context.modelConfig());
        runtimeConfigurations.freezeMcp(mcpService.currentConfig());
    }

    private RuntimeModel resolveRootModel(Long modelId, SettingsView settings) {
        Long selected = modelId != null ? modelId : settings == null ? null : settings.modelId();
        if (selected == null) {
            throw new ClientException("未配置可用的模型连接");
        }
        RuntimeModel model = modelService.resolveRuntimeConfig(selected, settings);
        model.requireChatModel();
        return model;
    }

    private String resolveAgentReasoningEffort(Long agentId) {
        if (agentId == null) {
            return null;
        }
        AgentVO agent = agentService.findById(agentId).getData();
        return agent == null ? null : agent.getReasoningEffort();
    }

    private static void requireVisionForImages(boolean vision, UserMessageEntity modelMessage) {
        if (vision || modelMessage == null || modelMessage.getContent() == null) {
            return;
        }
        boolean carriesImage = modelMessage.getContent().stream().anyMatch(ImageContent.class::isInstance);
        if (carriesImage) {
            throw new ClientException("当前模型未开启识图，无法接收图片；请在模型设置中为它开启识图，或改用支持图片输入的模型");
        }
    }
}
