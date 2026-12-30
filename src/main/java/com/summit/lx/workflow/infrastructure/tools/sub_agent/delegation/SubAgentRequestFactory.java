package com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation;

import cn.hutool.core.util.IdUtil;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.ContextSpec;
import com.summit.core.agent.ToolSpec;
import com.summit.core.conf.SkillConfig;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.RuntimeEnvironment;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.tool.ToolExecution;
import com.summit.core.workspace.WorkspaceSpec;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.application.service.RuntimeConfigurationService;
import com.summit.lx.mcp.application.service.McpService;
import com.summit.lx.model.application.config.CompactionProperties;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.ModelRetrySettings;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.ModelHeaderTemplates;
import com.summit.lx.shared.model.WorkspaceType;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.tools.application.service.OrchestrationRole;
import com.summit.lx.tools.application.service.ToolListProcessor;
import com.summit.lx.tools.application.service.ToolProcessingContext;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.skill.application.service.RequiredSkillPreloader;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.application.chat.LocalMemberPromptComposer;
import com.summit.lx.workflow.application.chat.MemoryLoader;
import com.summit.lx.workflow.infrastructure.policy.SkillRootResolver;
import com.summit.lx.workflow.infrastructure.tools.arguments.CallSubAgentToolArgument;
import com.summit.lx.workspace.application.convert.WorkspaceConverter;
import com.summit.lx.workspace.application.policy.WorkspaceDirResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.*;

/**
 * 把一次委派组装成子执行可用的 {@link AgentRequest}。
 *
 * <p>这里是「成员版上下文」的唯一落点：模型、工作空间、受控属性、系统提示词、工具清单。
 * 四个部分拼错任一个，子 Agent 要么起不来（缺模型 / 缺工作空间），要么越权（拿到
 * {@code call_sub_agent}），要么「失忆」（历史没交出去）。</p>
 */
@Component
@RequiredArgsConstructor
public class SubAgentRequestFactory {


    private final ModelService modelService;
    private final SettingsProvider settingsProvider;
    private final WorkspaceConverter workspaceConverter;
    /** Skill 根目录：子执行的 skillConfig 与 read_skill 都由它决定是否下发。 */
    private final SkillRootResolver skillRootResolver;
    /** 子 Agent 自己的预置技能 → {@code SKILL_BODY} 动态段；与根执行同一份解析口径。 */
    private final RequiredSkillPreloader requiredSkillPreloader;
    private final LocalMemberPromptComposer memberPromptComposer;
    private final ToolListProcessor toolListProcessor;
    private final RuntimeConfigurationService runtimeConfigurations;
    /** 记忆正文来源：与根会话共用 {@link MemoryLoader#collect}，子 Agent 拿到的口径完全一致。 */
    private final List<MemoryLoader> memoryLoaders;
    /** MCP 能力来源：子执行与根链路共用同一份配置快照，否则子 Agent 拿不到 MCP 工具。 */
    private final McpService mcpService;
    /** 上下文窗口的压缩部分：子执行与根执行共用同一份档位与阈值，不另外开一个窗口。 */
    private final CompactionProperties compactionProperties;

    /**
     * 组装子执行请求。
     *
     * @param argument          模型给出的委派参数
     * @param subAgent          目标 Agent
     * @param team              协作团队（决定成员名单与可委派队友）
     * @param toolExecution     本次工具执行上下文（给出父工作空间与执行 ID）
     * @param workDir           模型显式指定的工作目录，可为 null
     * @param subSessionId      已确定的子会话 id（复用或派生），写入执行属性
     * @param parentCwd         父会话绑定的工作目录，用于 workDir 落空时的回落
     * @param priorMessages     复用子会话时的既有历史；首次委派为空列表
     */
    public AgentRequest build(CallSubAgentToolArgument argument,
                              AgentVO subAgent,
                              TeamVO team,
                              ToolExecution toolExecution,
                              String workDir,
                              String subSessionId,
                              String parentCwd,
                              List<Message> priorMessages) {
        return build(new BuildRequest(argument, subAgent, team, toolExecution, workDir,
                subSessionId, parentCwd, priorMessages, null));
    }

    /**
     * 按收敛入参组装子执行请求；当调用方已在控制锁内预分配 {@code childExecutionId} 时直接沿用，
     * 未指定时由本方法生成新的雪花标识。
     */
    public AgentRequest build(BuildRequest req) {
        CallSubAgentToolArgument argument = req.argument();
        AgentVO subAgent = req.subAgent();
        TeamVO team = req.team();
        ToolExecution toolExecution = req.toolExecution();
        String workDir = req.workDir();
        String subSessionId = req.subSessionId();
        String parentCwd = req.parentCwd();
        List<Message> priorMessages = req.priorMessages();

        ResolvedChildModel child = resolveChildModel(subAgent);
        RuntimeModel childModel = child.model();

        Workspace parentWorkspace = toolExecution == null ? null : toolExecution.getWorkspace();

        AgentPermissionMode permissionMode = resolvePermissionMode(subAgent, toolExecution);

        ResolvedWorkspace resolvedWorkspace = resolveWorkspace(workDir, parentWorkspace, parentCwd);
        WorkspaceSpec workspaceSpec = resolvedWorkspace.spec();

        if (parentWorkspace != null && workspaceSpec == null) {
            throw new IllegalStateException("子执行缺少工作区配置，无法恢复工作目录: " + workDir);
        }

        String task = argument.getTask();

        // 与主链路同源：重试口径和生图判据取自同一份设置快照，
        // 否则子执行会悄悄用上另一套退避参数，而用户只配了一次。
        SettingsView settings = settingsProvider.current().orElse(null);
        boolean imageGeneration = settings != null && settings.imageModelId() != null
                && settings.imageGenerationMaxCalls() != null && settings.imageGenerationMaxCalls() > 0;

        AgentRequest.AgentRequestBuilder builder = AgentRequest.builder()
                .workspaceOptions(permissionMode.workspaceOptions())
                // Agent 声明的思考强度比全局设置更具体：随请求透传，与根执行同一条判据。
                .reasoningEffort(reasoningEffortOf(subAgent));
        // 目标 Agent 声明的最大轮数随委派下行；未声明时留给框架默认兑底。
        if (subAgent.getMaxSteps() != null) {
            builder.maxSteps(subAgent.getMaxSteps());
        }

        if (workspaceSpec != null) {
            builder.workspaceSpec(workspaceSpec);
        }

        // Skill 能力随委派下行：框架按请求级 skillConfig 渲染 Skill 提示词，read_skill 也按它做
        List<Path> skillRoots = skillRootResolver.roots();

        // 子 Agent 自己声明的预置技能照样预喂：委派不改变它是「哪个智能体在执行」。
        // 这里没有用户本轮选定的技能——子会话不吃父会话的输入 Schema。
        List<String> skillBodies = requiredSkillPreloader.preload(
                subAgent.getName(), subAgent.getRequireSkills(), List.of());

        Objects.requireNonNull(toolExecution);
        ToolSpec toolSpec = toolListProcessor.processSpec(subAgent.getToolList(), ToolProcessingContext.builder()
                // 有团队就是团队成员（可邮件协调），没有团队就是通用子代理（无队友、无邮件通道）。
                .role(team == null ? OrchestrationRole.SOLO : OrchestrationRole.MEMBER)
                .agentId(subAgent.getId())
                .imageGeneration(imageGeneration)
                .teamId(ExecutionAttributes.readLong(toolExecution.getAttributes(), ExecutionAttributes.TEAM_ID))
                .vision(childModel.vision()).permissionMode(permissionMode)
                .projectMemory(workspaceSpec != null).build());

        String childExecutionId = (req.childExecutionId() != null && !req.childExecutionId().isBlank())
                ? req.childExecutionId()
                : String.valueOf(IdUtil.getSnowflakeNextId());
        Long rootSessionId = ExecutionAttributes.mailboxSessionId(toolExecution.getAttributes());
        ModelHeaderTemplates.HeaderContext headerContext = ModelHeaderTemplates.HeaderContext.of(
                subSessionId, rootSessionId == null ? subSessionId : String.valueOf(rootSessionId), childExecutionId);

        return builder
                .contextSpec(ContextSpec.builder()
                        .context(buildContext(priorMessages, task, argument.getPrompt()))
                        .systemPrompt(memberPromptComposer.compose(new LocalMemberPromptComposer.Request(
                                subAgent, team, rootSessionId, workspaceSpec, toolSpec)))
                        .memory(MemoryLoader.resolve(memoryLoaders, workspaceSpec, priorMessages))
                        .skillBodies(skillBodies)
                        .contextWindow(compactionProperties.contextWindow(settings))
                        .build())
                .modelConfigSpec(runtimeConfigurations.freezeModel(child.modelId(), childModel.textConfig()))
                .requestHeaders(childModel.renderRequestHeaders(headerContext))
                .compactRequestHeaders(childModel.renderCompactRequestHeaders(headerContext))
                // MCP 三级入口与远端工具随配置下行：根链路也是这么发的（freezeMcp 同一份版本化快照）。
                // 不下发，子 Agent 就永远看不到 browser_* 这类宿主机 MCP 工具。
                .mcpConfigSpec(runtimeConfigurations.freezeMcp(mcpService.currentConfig()))
                .retryConfig(ModelRetrySettings.toRequestConfig(settings))
                .executionId(childExecutionId)
                .runtimeParameters(AgentRuntimeParameters.builder()
                        .attributes(childAttributes(subAgent, toolExecution, subSessionId, childModel, resolvedWorkspace.cwd()))
                        .build())
                .toolSpec(toolSpec)
                .skillConfig(skillRoots.isEmpty() ? null : new SkillConfig(skillRoots))
                .build();
    }

    /** 子执行请求组装参数载体（收敛长参数列表，并支持透传锁内预分配的子执行标识）。 */
    public record BuildRequest(CallSubAgentToolArgument argument,
                               AgentVO subAgent,
                               TeamVO team,
                               ToolExecution toolExecution,
                               String workDir,
                               String subSessionId,
                               String parentCwd,
                               List<Message> priorMessages,
                               String childExecutionId) {
    }

    /**
     * 本次执行的完整上下文快照：复用子会话时为「既有历史原样 + 本次任务」，首次委派时只有本次任务。
     *
     * <p>框架约定 {@code AgentRequest.messages} 是执行期对话历史的唯一来源（运行时不按 id 回读），
     * 因此复用必须在这里把历史显式交出去；否则子 Agent 会「接着聊」却看不到之前聊过什么。</p>
     *
     * <p><b>历史原样保留，一个字节都不改</b>：复用要的是前缀缓存命中和 thinking 块的签名绑定，
     * 两者都以「历史前缀与上次完全一致」为前提。框架确实会在内容变化时替换开头的系统消息
     * （{@code SYSTEM_PROMPT_REPLACED}），但那条路是一次真实的前缀失效 —— 不该由「本次任务」
     * 这种每轮都变的文本去触发。本次任务作为新的一条用户消息追加在末尾即可。</p>
     */
    private static List<Message> buildContext(List<Message> priorMessages, String task, String callerPrompt) {
        UserMessageEntity current = UserMessageEntity.from(renderTask(task, callerPrompt));
        if (priorMessages == null || priorMessages.isEmpty()) {
            return List.of(current);
        }
        List<Message> context = new ArrayList<>(priorMessages);
        context.add(current);
        return context;
    }

    /**
     * 尾条用户消息正文：任务 + 主理人给的任务上下文与约束。
     *
     * <p>上下文必须走这里而不是系统提示词：框架只在系统消息变化时如实替换并宣布前缀失效，
     * 而这里是每轮都变的文本 —— 塞进系统提示词等于每次委派都把整段缓存前缀作废。
     * 放在用户消息里还会被常规压缩保留。</p>
     */
    private static String renderTask(String task, String callerPrompt) {
        String context = Objects.toString(callerPrompt, "").strip();
        return context.isEmpty() ? task : task + "\n\n# 任务上下文与约束\n" + context;
    }

    /**
     * 本次子执行的权限档位：<b>取被委派 Agent 自己记录上的档位；未自定义（跟随默认档位）时
     * 继承父执行的生效档位</b>。
     *
     * <p>父执行的生效档位从本次工具执行的属性里读（{@code AgentPermissionMode.from(attributes)}）——
     * 那是父执行在准备阶段固化的档位，随执行快照持久化，不查库，也不会被挂起恢复后改掉的配置污染。
     * 父执行处于只读访问档位时，继承口径自然得到只读子执行，委派入口的只读门禁为此对「未自定义」
     * 的目标放行（见 {@code SubAgentToolScope#validateReadOnlyDelegation}）。</p>
     */
    private static AgentPermissionMode resolvePermissionMode(AgentVO subAgent, ToolExecution toolExecution) {
        AgentPermissionMode own = subAgent == null ? null
                : AgentPermissionMode.ownMode(subAgent.getPermissionMode(), subAgent.getFollowDefaultPermission());
        return own != null ? own : AgentPermissionMode.from(toolExecution.getAttributes());
    }

    /**
     * 子执行的受控属性。
     *
     * <p>{@code TEAM_ID} <b>随委派一并下行</b>：团队成员现在也有 {@code send_mail_to_agent}，
     * 而发信要带上本次协作轮次的团队快照；不下行，成员发出的信就丢了团队归属。父执行没有该属性时
     * 不写入，不凭空制造团队身份。</p>
     *
     * <p>{@code ROOT_SESSION_ID} 也随委派下行：邮箱业务键是协作根会话 id，子执行发信 / 收信都靠它
     * 算出与根同一把邮箱键。与会话表回查相比，属性下行免去拦截器里的 SessionRepository IO。</p>
     *
     * <p>注意：子执行拿到 {@code TEAM_ID} 之后，「靠属性缺失拦住二次委派」这层保险就不存在了 ——
     * 真正的守卫是工具加工层把 {@code call_sub_agent} 从子执行工具清单里剔除。</p>
     */
    private Map<String, Object> childAttributes(AgentVO subAgent, ToolExecution toolExecution, String subSessionId,
                                               RuntimeModel childModel, String cwd) {
        Map<String, Object> attributes = new HashMap<>(AgentPermissionMode.toAttributes(
                resolvePermissionMode(subAgent, toolExecution)));

        attributes.put(ExecutionAttributes.SESSION_ID, subSessionId);
        attributes.put(ExecutionAttributes.MODEL_VISION, childModel.vision());
        if (cwd != null && !cwd.isBlank()) attributes.put(ExecutionAttributes.CWD, cwd);

        attributes.put(ExecutionAttributes.AGENT_ID, subAgent.getId().toString());

        attributes.put(ExecutionAttributes.ROOT_EXECUTION_ID, toolExecution.getExecutionId());

        Long rootSessionId = ExecutionAttributes.readLong(toolExecution.getAttributes(), ExecutionAttributes.SESSION_ID);

        if (rootSessionId != null) {
            attributes.put(ExecutionAttributes.ROOT_SESSION_ID, rootSessionId.toString());
        }

        Long teamId = ExecutionAttributes.readLong(toolExecution.getAttributes(), ExecutionAttributes.TEAM_ID);

        if (teamId != null) {
            attributes.put(ExecutionAttributes.TEAM_ID, teamId.toString());
        }

        return Map.copyOf(attributes);
    }

    /**
     * 为子执行解析可用的 {@link WorkspaceSpec}。
     *
     * 优先使用显式 workDir，未指定时沿用父工作目录；执行环境（沙箱 / 本地）也沿用父执行，
     * 设置页切换运行类型不能把子执行带出父沙箱。访问边界由子执行自己的权限档位决定。
     */
    private ResolvedWorkspace resolveWorkspace(String workDir,
                                               Workspace parentWorkspace,
                                               String parentCwd
    ) {
        RuntimeEnvironment parentEnvironment = parentWorkspace == null ? null : parentWorkspace.runtimeEnvironment();
        // 已开始的执行沿用父环境，设置页切换运行类型不能把子执行带出父沙箱。
        WorkspaceType type = parentEnvironment == null ? workspaceConverter.resolveType()
                : parentEnvironment.isolated() ? WorkspaceType.SAND_BOX : WorkspaceType.LOCAL;
        String candidate = workDir != null && !workDir.isBlank() ? workDir : (parentWorkspace != null ? parentCwd : null);
        String normalized = WorkspaceDirResolver.normalizeString(candidate);
        if (normalized != null) {
            return new ResolvedWorkspace(normalized, workspaceConverter.toSpec(normalized, type));
        }
        return new ResolvedWorkspace(null, null);
    }

    private record ResolvedWorkspace(String cwd, WorkspaceSpec spec) { }

    /** 子模型与它实际用到的模型标识：跟随默认模型时两者不同源，冻结配置要认已解析的那个。 */
    private record ResolvedChildModel(Long modelId, RuntimeModel model) { }

    /** 子模型不继承父配置；预设不可用时保留成员名与业务原因，方便定位。 */
    private ResolvedChildModel resolveChildModel(AgentVO subAgent) {
        SettingsView settings = settingsProvider.current().orElse(null);
        Long childModelId = subAgent == null ? null : subAgent.getModelId();
        if (subAgent != null && Boolean.TRUE.equals(subAgent.getFollowDefaultModel())) {
            // 显式跟随默认模型 = 取当前默认模型；连默认模型都没选才真的无从起步。
            childModelId = settings == null ? null : settings.modelId();
            if (childModelId == null) {
                throw new ClientException("子 Agent「" + subAgent.getName()
                        + "」跟随默认模型，但尚未选择默认模型：请在设置里选择默认模型，或取消跟随并为其绑定一个基座模型");
            }
        } else if (childModelId == null) {
            // 既未绑定模型也没勾选跟随：未配置故障态，不静默回落默认模型。
            throw new ClientException("子 Agent「" + (subAgent == null ? "" : subAgent.getName())
                    + "」未配置基座模型：请在「智能体」设置里为它选择基座模型，或勾选「跟随默认模型」");
        }
        try {
            RuntimeModel model = modelService.resolveRuntimeConfig(childModelId, settings);
            model.requireChatModel();
            return new ResolvedChildModel(childModelId, model);
        } catch (ClientException e) {
            throw new ClientException("子 Agent「" + subAgent.getName()
                    + "」绑定的模型不可用，请检查预设是否已被删除或连接配置是否完整: " + e.getMessage());
        }
    }

    /** Agent 上声明的思考强度（预设或自定义强度）；未声明时为 {@code null}，沿用全局设置。 */
    private static String reasoningEffortOf(AgentVO subAgent) {
        return subAgent == null ? null : subAgent.getReasoningEffort();
    }

}
