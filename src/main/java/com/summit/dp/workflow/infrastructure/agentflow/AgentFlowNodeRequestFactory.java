package com.summit.dp.workflow.infrastructure.agentflow;

import cn.hutool.core.util.IdUtil;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.ContextSpec;
import com.summit.core.agent.ToolSpec;
import com.summit.core.conf.SkillConfig;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.workspace.WorkspaceOptions;
import com.summit.core.workspace.WorkspaceSpec;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.agentflow.application.vo.WorkflowNodeRunVO;
import com.summit.dp.agentflow.application.vo.WorkflowRunVO;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.execution.application.service.RuntimeConfigurationService;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.model.application.vo.ModelRetrySettings;
import com.summit.dp.model.application.vo.RuntimeModel;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionNameRules;
import com.summit.dp.session.domain.model.SessionSource;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.WorkspaceVO;
import com.summit.dp.tools.application.service.OrchestrationRole;
import com.summit.dp.tools.application.service.ToolListProcessor;
import com.summit.dp.tools.application.service.ToolProcessingContext;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.vo.SettingsView;
import com.summit.dp.workflow.application.chat.BusinessSystemPromptBuilder;
import com.summit.dp.workflow.application.chat.ChildSessionCreator;
import com.summit.dp.workflow.application.chat.ChildSessionCreator.ChildSessionSpec;
import com.summit.dp.workflow.application.chat.MemoryLoader;
import com.summit.dp.workflow.infrastructure.policy.SkillRootResolver;
import com.summit.dp.workspace.application.convert.WorkspaceConverter;
import com.summit.dp.workspace.application.service.WorkspaceService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 把一个冻结节点组装成可直接执行的 {@link AgentRequest}：成员版上下文 + 继承会话自己的工作区与权限档位。
 *
 * <p>与委派工厂共用同一套「成员版上下文」口径（人设来自 {@code buildMemberPrompt}、工具清单经
 * {@code ToolListProcessor}、记忆走 {@link MemoryLoader}），差别只在身份来源：委派方是父执行的
 * 工具调用上下文，节点这边是所属会话 —— 节点没有父执行，也不需要团队身份。</p>
 *
 * <p><b>每个节点一次执行单独开一条子会话</b>：节点之间必须上下文隔离（上一个节点的产出只按约定
 * 摘要注入，不靠聊天历史传话），同一条子会话被反复复用会让第二轮回环看见上一轮的错误尝试，
 * 把「重试」变成「接着错的聊」。</p>
 */
@Component
@RequiredArgsConstructor
public class AgentFlowNodeRequestFactory {

    private final SessionRepository sessionRepository;
    private final WorkspaceService workspaceService;
    private final WorkspaceConverter workspaceConverter;
    private final ModelService modelService;
    private final SettingsProvider settingsProvider;
    private final ToolListProcessor toolListProcessor;
    private final SkillRootResolver skillRootResolver;
    private final BusinessSystemPromptBuilder systemPromptBuilder;
    private final RuntimeConfigurationService runtimeConfigurations;
    private final ChildSessionCreator childSessionCreator;
    /** 记忆正文来源，与根会话、子 Agent 共用同一组实现。 */
    private final List<MemoryLoader> memoryLoaders;

    /**
     * 组装一个节点的执行请求，并为这次执行现开一条独占子会话。
     *
     * @param run      所属运行实例（提供会话、工作区归属）
     * @param node     本次要执行的冻结节点
     * @param agent    节点绑定的 Agent
     * @param taskText 组装好的节点输入正文
     * @return 可直接交给框架的请求与本次执行所属的子会话标识
     */
    public AgentFlowNodeRequest build(WorkflowRunVO run, WorkflowNodeRunVO node, AgentVO agent, String taskText) {
        SettingsView settings = settingsProvider.current().orElse(null);
        Long workspaceId = sessionRepository.findById(run.sessionId())
                .map(Session::getWorkspaceId)
                .orElse(null);
        WorkspaceVO workspace = workspaceId == null ? null : workspaceService.findById(workspaceId).getData();
        AgentPermissionMode permissionMode = AgentPermissionMode.parse(
                settings == null ? null : settings.permissionMode());
        WorkspaceSpec workspaceSpec = workspace == null ? null
                : workspaceConverter.toSpec(workspace, workspaceConverter.resolveType(), permissionMode);

        RuntimeModel model = requireModel(agent, settings);
        Path skillRoot = skillRootResolver.root();
        boolean imageGeneration = settings != null && settings.imageModelId() != null
                && settings.imageGenerationMaxCalls() != null && settings.imageGenerationMaxCalls() > 0;

        ToolSpec toolSpec = toolListProcessor.processSpec(agent.getToolList(), ToolProcessingContext.builder()
                // 节点是来干活的人：Solo 角色拿不到委派与协作工具，不会把活继续往下派。
                .role(OrchestrationRole.SOLO)
                .agentId(agent.getId())
                .imageGeneration(imageGeneration)
                .vision(model.vision())
                .permissionMode(permissionMode)
                .skillRoot(skillRoot)
                .projectMemory(workspaceSpec != null)
                .build());

        long subSessionId = IdUtil.getSnowflakeNextId();
        String subSessionName = SessionNameRules.firstNonBlankName("工作流节点", node.title(), agent.getName());
        childSessionCreator.create(new ChildSessionSpec(
                subSessionId, run.sessionId(), workspaceId, agent.getId(), SessionSource.WORKFLOW, subSessionName));

        Map<String, Object> attributes = new HashMap<>(AgentPermissionMode.toAttributes(permissionMode));
        attributes.put(ExecutionAttributes.SESSION_ID, String.valueOf(subSessionId));
        attributes.put(ExecutionAttributes.ROOT_SESSION_ID, String.valueOf(run.sessionId()));
        attributes.put(ExecutionAttributes.AGENT_ID, String.valueOf(agent.getId()));
        attributes.put(ExecutionAttributes.MODEL_VISION, model.vision());
        if (workspaceId != null) {
            attributes.put(ExecutionAttributes.WORKSPACE_ID, workspaceId.toString());
        }

        AgentRequest.AgentRequestBuilder builder = AgentRequest.builder();
        if (workspaceSpec != null) {
            builder.workspaceSpec(workspaceSpec)
                    .workspaceOptions(WorkspaceOptions.builder()
                            .accessMode(permissionMode.toWorkspaceAccessMode())
                            .build());
        }
        return new AgentFlowNodeRequest(builder
                .contextSpec(ContextSpec.builder()
                        .context(List.of(UserMessageEntity.from(taskText)))
                        .systemPrompt(systemPromptBuilder.buildMemberPrompt(agent, null, workspaceSpec, toolSpec))
                        .memory(MemoryLoader.resolve(memoryLoaders, workspaceSpec, List.of()))
                        .build())
                .modelConfigSpec(runtimeConfigurations.freezeModel(agent.getModelId(), model.textConfig()))
                .retryConfig(ModelRetrySettings.toRequestConfig(settings))
                .executionId(String.valueOf(IdUtil.getSnowflakeNextId()))
                .runtimeParameters(AgentRuntimeParameters.builder().attributes(Map.copyOf(attributes)).build())
                .toolSpec(toolSpec)
                .skillConfig(skillRoot == null ? null : new SkillConfig(skillRoot))
                .build(), subSessionId);
    }

    /** 节点模型必须由 Agent 自己绑定：静默回落到会话模型会用一个别人没配过的模型跑用户的任务。 */
    private RuntimeModel requireModel(AgentVO agent, SettingsView settings) {
        Long modelId = agent == null ? null : agent.getModelId();
        if (modelId == null) {
            throw new ClientException("节点绑定的 Agent 未配置模型: " + (agent == null ? null : agent.getName()));
        }
        RuntimeModel model = modelService.resolveRuntimeConfig(modelId, settings);
        model.requireChatModel();
        return model;
    }
}
