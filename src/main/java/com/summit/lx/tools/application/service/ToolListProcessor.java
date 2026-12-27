package com.summit.lx.tools.application.service;

import com.summit.core.agent.ToolSpec;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.tools.application.vo.ToolCategory;
import com.summit.lx.shared.model.AgentPermissionMode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 所有补充规则先执行，权限限制最后执行，避免后补工具绕过只读与身份约束。 */
@Component
@RequiredArgsConstructor
public class ToolListProcessor {

    /**
     * 协作类工具全集：从配置分组的声明派生，新增协作工具只需在 {@link ToolCatalog#CATEGORY_BY_TOOL} 登记一处。
     * 取舍只由 {@link OrchestrationRole} 决定，不依赖 Agent 自己配了什么。
     */
    private static final Set<String> COLLABORATION_TOOLS = toolsIn(ToolCategory.COLLABORATION);

    /** 终端命令工具：与写文件权限正交，由档位的终端开关单独判定。 */
    private static final Set<String> TERMINAL_TOOLS =
            Set.of(ToolCatalog.EXECUTE_COMMAND, ToolCatalog.MANAGE_COMMAND);

    /**
     * 计划书工具：只读访问档位默认不放行（{@code /plan} 轮次除外）。
     *
     * <p>{@link ToolCatalog#CREATE_PLAN} 与 {@link ToolCatalog#REQUIRE_CHOICE} 均无写副作用，
     * 都会通过只读滤网；只读访问档位放行 {@code require_choice} 供模型向用户澄清需求与歧义，
     * 仅禁用 {@code create_plan}（见 {@code AgentPermissionMode#allowsPlanTools()}），
     * {@code /plan} 轮次是其唯一例外。无人值守执行仍通过 {@link #UNATTENDED_EXCLUDED_TOOLS}
     * 将整组 {@link ToolCategory#PLAN}（含提问卡与方案卡）一并禁用。</p>
     */
    private static final Set<String> PLAN_TOOLS = Set.of(ToolCatalog.CREATE_PLAN);

    /** 无人值守执行严禁进入的能力：交互卡、子代理协作、定时任务自繁殖。 */
    private static final Set<String> UNATTENDED_EXCLUDED_TOOLS =
            toolsIn(ToolCategory.PLAN, ToolCategory.COLLABORATION, ToolCategory.SCHEDULE);

    /** 指定配置分组下的全部已登记工具名。 */
    private static Set<String> toolsIn(ToolCategory... categories) {
        Set<ToolCategory> scope = Set.of(categories);
        return ToolCatalog.CATEGORY_BY_TOOL.entrySet().stream()
                .filter(entry -> scope.contains(entry.getValue()))
                .map(Map.Entry::getKey)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * 项目级记忆工具全集：读写的都是「工作区目录/.lingxi/memory/wiki」下的项目 wiki。
     *
     * <p>未绑定工作区的会话没有项目 wiki，授予这些工具只会让模型拿着必然被拒的入口安排计划；
     * 判据与提示词侧共用 {@link ToolProcessingContext#projectMemory()} 一个来源。
     * 用户级 {@code write_user_memory} 刻意不在列：它写的是跨项目用户记忆，与是否绑定工作区无关。
     */
    private static final Set<String> PROJECT_MEMORY_TOOLS = Set.of(
            ToolCatalog.LOAD_MEMORY, ToolCatalog.SEARCH_WIKI,
            ToolCatalog.WRITE_WIKI, ToolCatalog.EDIT_WIKI);

    private final ToolCatalog toolCatalog;

    /**
     * 产出本轮的工具授权表：声明名单（{@link ToolSpec#getToolList()}）、按需披露名单
     * （{@link ToolSpec#getDeferredTools()}）与禁用名单（{@link ToolSpec#getForbiddenTools()}）。
     *
     * <p>声明名单即模型可见的工具表，单次执行内恒定 —— 下沉工具不进声明，靠框架的
     * {@code <context>} 动态段提名字、{@code search_tool} 取 schema、{@code call_tool} 网关调用。</p>
     */
    public ToolSpec processSpec(List<String> configured, ToolProcessingContext context) {
        Set<String> tools = collectEligibleTools(configured, context);
        Set<String> forbidden = collectForbiddenTools(tools, context);
        Set<String> deferred = deferredOf(tools, configured, context);
        Set<String> declared = new LinkedHashSet<>(tools);
        declared.removeAll(deferred);
        return ToolSpec.builder()
                .toolList(List.copyOf(declared))
                .forbiddenTools(List.copyOf(forbidden))
                .deferredTools(List.copyOf(deferred))
                .build();
    }

    /**
     * 基于既有的声明清单与按需披露清单重算禁用名单，不改写 {@code toolList} 与 {@code deferredTools}。
     *
     * <p>用于 {@code /plan} 轮次计划获批后解除临时只读压制：保持声明清单恒定以保前缀缓存，
     * 按执行体真实档位且 {@code plan=false} 复用同一份 {@link #collectForbiddenTools} 判据。</p>
     */
    public ToolSpec recomputeForbiddenTools(ToolSpec current, AgentPermissionMode targetMode, boolean unattended) {
        List<String> declared = current == null || current.getToolList() == null
                ? List.of() : List.copyOf(current.getToolList());
        List<String> deferred = current == null || current.getDeferredTools() == null
                ? List.of() : List.copyOf(current.getDeferredTools());
        Set<String> eligible = new LinkedHashSet<>(declared);
        eligible.addAll(deferred);
        Set<String> forbidden = collectForbiddenTools(eligible, ToolProcessingContext.builder()
                .permissionMode(targetMode)
                .plan(false)
                .unattended(unattended)
                .build());
        return ToolSpec.builder()
                .toolList(declared)
                .deferredTools(deferred)
                .forbiddenTools(List.copyOf(forbidden))
                .build();
    }

    /** 本轮可用工具全集（声明 + 按需披露 − 禁用）；需要分档时用 {@link #processSpec}。 */
    public List<String> process(List<String> configured, ToolProcessingContext context) {
        Set<String> tools = collectEligibleTools(configured, context);
        Set<String> forbidden = collectForbiddenTools(tools, context);
        tools.removeAll(forbidden);
        return List.copyOf(tools);
    }

    /**
     * 本轮按需披露的集合：仅当 {@link ToolProcessingContext#deferRareTools()} 为真时，
     * 从 Agent 自己配的工具里挑出列在 {@link ToolCatalog#DEFERRED_TOOLS} 的条目。
     *
     * <p>两条不入选的口径：自定义 Agent 与子代理的工具均为显式勾选，一律常驻声明；
     * 不在 configured 里的（本轮上下文补齐的）同样常驻 —— 上下文临时放行的工具藏起来，
     * 等于让模型先搜一轮才能用。</p>
     */
    private static Set<String> deferredOf(Set<String> eligible, List<String> configured, ToolProcessingContext context) {
        if (!context.deferRareTools()) {
            return Set.of();
        }
        Set<String> deferred = new LinkedHashSet<>();
        for (String name : eligible) {
            if (!ToolCatalog.DEFERRED_TOOLS.contains(name) || !ToolSpec.named(configured, name)) {
                continue;
            }
            deferred.add(name);
        }
        return deferred;
    }

    private Set<String> collectEligibleTools(List<String> configured, ToolProcessingContext context) {
        Set<String> tools = new LinkedHashSet<>();
        if (configured != null) {
            configured.stream().filter(name -> name != null && !name.isBlank()).map(String::trim).forEach(tools::add);
        }
        // 写回执不再携带整份清单，已有清单写权限的 Agent 必须能按需读取权威步骤标识。
        if (tools.contains(ToolCatalog.CREATE_CHECKLIST) || tools.contains(ToolCatalog.UPDATE_CHECKLIST_STEP)
                || tools.contains(ToolCatalog.MODIFY_CHECKLIST) || tools.contains(ToolCatalog.DELETE_CHECKLIST)) {
            tools.add(ToolCatalog.GET_CURRENT_CHECKLIST);
        }
        // 协作工具一律按角色授予并按角色剔除：名单即授权，Agent 配置里写了也不能绕过身份约束。
        List<String> collaboration = collaborationTools(context);
        tools.addAll(collaboration);
        tools.removeIf(name -> COLLABORATION_TOOLS.contains(name) && !collaboration.contains(name));
        // 内核工具（MCP 三级入口、read_skill、compact_context）由框架默认注册并恒准入，
        // 不再由业务侧往名单里塞；这里只补充业务自己的工具。
        // 工作区仅补齐项目记忆只读查阅工具；write_wiki / edit_wiki 属写权限，不对任何 Agent 自动补齐，
        // 只能由 Agent 自己的工具清单授予（内置默认智能体的出厂清单已列它们）。
        if (context.projectMemory()) {
            tools.add(ToolCatalog.LOAD_MEMORY);
            tools.add(ToolCatalog.SEARCH_WIKI);
        } else {
            // 没有工作区就没有项目 wiki：静态基础集里的记忆工具一并剔除，否则模型拿着必然被拒的入口
            // 去安排写 wiki 的步骤。剔除而不是塞进黑名单，与协作工具、read_image 的能力取舍同一处理。
            tools.removeIf(PROJECT_MEMORY_TOOLS::contains);
        }
        // 默认 Agent 的工具清单已含 create_plan，这一行只给自带清单的 Agent 补位。
        // 不许改成恒加：toolList 即授权，没配这件工具的清单不该因为加工层而多出来。
        if (context.plan()) tools.add(ToolCatalog.CREATE_PLAN);
        if (context.vision()) tools.add(ToolCatalog.READ_IMAGE);
        else tools.remove(ToolCatalog.READ_IMAGE);
        if (context.imageGeneration()) tools.add(ToolCatalog.GENERATE_IMAGE);
        else tools.remove(ToolCatalog.GENERATE_IMAGE);
        return tools;
    }

    /**
     * 协作工具的授权集合：授予与剔除共用这一个判据，两处各写一份必然漂移。
     *
     * <p>三档语义各有边界：<b>团队成员 / 通用子代理</b>只有邮件（无委派权，也没有终止权与窥探权；
     * 团队成员可与队友及主理人通信，通用子代理仅与主理人双向通信）；
     * <b>根执行 + 团队</b>拿到委派、终止、窥探与邮件（目标来源是团队名单）；
     * <b>根执行 + 非团队（开启通用委派）</b>同样拿到委派、终止、窥探与邮件 —— 目标来源是
     * {@code delegatable} 目录，窥探、终止与邮件均按委派回执里的 {@code subSessionId} 定位。</p>
     *
     * <p>终止与委派同档授予：能派出去的才需要叫得回来。只给委派不给终止等于「发出去就等着」，
     * 模型只能靠邮件求子代理自己停，而失控的子代理恰恰读不到邮件。</p>
     *
     * <p>非团队档不要求会话绑定团队：委派目标资格只由目标的 {@code delegatable} 决定，
     * 委派方拿到的 {@code agentId} 只用于拦截「委派给自己」。</p>
     *
     * <p>返回 {@code List} 而不是 {@code Set}：授予顺序即工具清单顺序，工具清单是提示词
     * 稳定前缀的一部分，换成无序集合会让同一份配置在不同进程里排出不同顺序。</p>
     */
    private static List<String> collaborationTools(ToolProcessingContext context) {
        if (context.unattended()) {
            return List.of();
        }
        if (context.role() == OrchestrationRole.MEMBER || context.role() == OrchestrationRole.SOLO) {
            return List.of(ToolCatalog.SEND_MAIL_TO_AGENT);
        }
        if (!OrchestrationRole.isRoot(context.role())) {
            return List.of();
        }
        if (context.teamId() != null || context.delegationEnabled()) {
            return List.of(ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT,
                    ToolCatalog.PEEK_TEAMMATE_STATE, ToolCatalog.SEND_MAIL_TO_AGENT);
        }
        return List.of();
    }

    private Set<String> collectForbiddenTools(Set<String> tools, ToolProcessingContext context) {
        Set<String> forbidden = new LinkedHashSet<>();
        // 档位由上游解析完再传进来（含 /plan 轮次的只读收口），这里只按生效档位判定，不再重算。
        AgentPermissionMode effectiveMode = context.permissionMode();
        // 终端工具与写文件权限正交，两条各判一次；只读访问档位同时不通过两者。
        if (!effectiveMode.allowsTerminalTools()) {
            for (String name : tools) {
                if (TERMINAL_TOOLS.contains(name)) {
                    forbidden.add(name);
                }
            }
        }
        if (!effectiveMode.allowsWriteTools()) {
            Set<String> readOnly = toolCatalog.readOnlyNames();
            // 只读审阅（计划 / 问答语义）下禁用文件写工具，经黑名单拦截而非改写静态 toolList。
            for (String name : tools) {
                if (TERMINAL_TOOLS.contains(name)
                        || readOnly.contains(name)
                        || isCommanderExempt(name, context.unattended())) {
                    continue;
                }
                forbidden.add(name);
            }
        }
        // 只读访问档位不放行计划工具；/plan 轮次是本档位唯一例外 —— 它正是为了那张方案卡。
        if (!effectiveMode.allowsPlanTools() && !context.plan()) {
            for (String name : tools) {
                if (PLAN_TOOLS.contains(name)) {
                    forbidden.add(name);
                }
            }
        }
        // 无人值守执行严禁进入人工交互、子代理委派与定时任务：名单按配置分组派生，
        // 定时任务能自我繁殖、自我改写，四件一律剔除。
        if (context.unattended()) {
            forbidden.addAll(UNATTENDED_EXCLUDED_TOOLS);
        }
        return forbidden;
    }

    /**
     * 只读档的豁免：指挥者专属协作工具（委派、终止）自身没有写副作用 —— 只读档委派出去的子执行
     * 同样必须是只读的（委派入口按父执行档位校验目标，非只读本地 Agent 与外部 ACP 一律拒），
     * 终止只是取消已有执行，更不改文件。但在无人值守模式下不得豁免。
     */
    private static boolean isCommanderExempt(String toolName, boolean unattended) {
        return !unattended && ToolCatalog.COMMANDER_TOOLS.contains(toolName);
    }
}
