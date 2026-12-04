package com.summit.dp.tools.application.service;

import com.summit.core.agent.ToolSpec;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 所有补充规则先执行，权限限制最后执行，避免后补工具绕过只读与身份约束。 */
@Component
@RequiredArgsConstructor
public class ToolListProcessor {

    /** 协作类工具全集：取舍只由 {@link OrchestrationRole} 决定，不依赖 Agent 自己配了什么。 */
    private static final Set<String> COLLABORATION_TOOLS = Set.of(
            ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT,
            ToolCatalog.PEEK_TEAMMATE_STATE, ToolCatalog.SEND_MAIL_TO_AGENT);

    /**
     * 只读问答（{@code ASK}）不需要的能力：出方案、弹交互卡、记执行清单、派人干活。
     *
     * <p>这些工具本身<b>没有文件写副作用</b>，所以只读档的「剔写工具」规则会放过它们；
     * 但问答的语义是「直接回答」，让模型在这里排计划、等确认或派子代理都是答非所问。
     * 判据只落在这个集合上，别在各处再写一遍模式判断。</p>
     */
    private static final Set<String> ASK_EXCLUDED_TOOLS = Set.of(
            ToolCatalog.CREATE_PLAN, ToolCatalog.REQUIRE_CHOICE,
            ToolCatalog.CREATE_CHECKLIST, ToolCatalog.GET_CURRENT_CHECKLIST, ToolCatalog.GET_CHECKLIST,
            ToolCatalog.UPDATE_CHECKLIST_STEP, ToolCatalog.MODIFY_CHECKLIST, ToolCatalog.DELETE_CHECKLIST,
            ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT,
            ToolCatalog.PEEK_TEAMMATE_STATE, ToolCatalog.SEND_MAIL_TO_AGENT);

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

    public ToolSpec processSpec(List<String> configured, ToolProcessingContext context) {
        Set<String> tools = collectEligibleTools(configured, context);
        Set<String> forbidden = collectForbiddenTools(tools, context);
        return ToolSpec.builder()
                .toolList(List.copyOf(tools))
                .forbiddenTools(List.copyOf(forbidden))
                .build();
    }

    public List<String> process(List<String> configured, ToolProcessingContext context) {
        Set<String> tools = collectEligibleTools(configured, context);
        Set<String> forbidden = collectForbiddenTools(tools, context);
        tools.removeAll(forbidden);
        return List.copyOf(tools);
    }

    private Set<String> collectEligibleTools(List<String> configured, ToolProcessingContext context) {
        Set<String> tools = new LinkedHashSet<>();
        if (context.defaultAgent()) tools.addAll(ToolCatalog.DEFAULT_AGENT_TOOLS);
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
        // 工作区仅补齐项目记忆只读查阅工具；write_wiki / edit_wiki 属写权限，不再对自定义 Agent 自动补齐，
        // 仅由默认 Agent 基础集或 Agent 显式工具清单授予。
        if (context.projectMemory()) {
            tools.add(ToolCatalog.LOAD_MEMORY);
            tools.add(ToolCatalog.SEARCH_WIKI);
        } else {
            // 没有工作区就没有项目 wiki：静态基础集里的记忆工具一并剔除，否则模型拿着必然被拒的入口
            // 去安排写 wiki 的步骤。剔除而不是塞进黑名单，与协作工具、read_image 的能力取舍同一处理。
            tools.removeIf(PROJECT_MEMORY_TOOLS::contains);
        }
        // 默认 Agent 的基础集已含 create_plan，这一行只给自带清单的 Agent 补位。
        // 不许改成恒加：toolList 即授权，没配这件工具的清单不该因为加工层而多出来。
        if (context.submitMode().isPlan()) tools.add(ToolCatalog.CREATE_PLAN);
        if (context.vision()) tools.add(ToolCatalog.READ_IMAGE);
        else tools.remove(ToolCatalog.READ_IMAGE);
        if (context.imageGeneration()) tools.add(ToolCatalog.GENERATE_IMAGE);
        else tools.remove(ToolCatalog.GENERATE_IMAGE);
        return tools;
    }

    /**
     * 协作工具的授权集合：授予与剔除共用这一个判据，两处各写一份必然漂移。
     *
     * <p>三档语义各有边界：<b>团队成员</b>只有邮件（协调靠邮件，没有委派权，也没有终止权）；
     * <b>根执行 + 团队</b>拿到委派、终止、窥探与邮件（目标来源是团队名单）；
     * <b>根执行 + 非团队</b>只拿委派与终止 —— 没有团队就没有队友名单，窥探没有观察对象，
     * 邮件也没有收件人语义。子代理的档位全空：委派权不下放，邮件通道也不给。</p>
     *
     * <p>终止与委派同档授予：能派出去的才需要叫得回来。只给委派不给终止等于「发出去就等着」，
     * 模型只能靠邮件求子代理自己停，而失控的子代理恰恰读不到邮件。</p>
     *
     * <p>非团队档<b>不要求会话绑定 Agent</b>：裸模型会话（{@code user_configs.agent_id} 为空）
     * 同样是「非团队会话」，目标资格只由目标的 {@code delegatable} 决定，委派方是否有
     * Agent 身份不参与判定 —— 委派方没有身份时只是无从「委派给自己」，不是没有委派权。</p>
     *
     * <p>返回 {@code List} 而不是 {@code Set}：授予顺序即工具清单顺序，工具清单是提示词
     * 稳定前缀的一部分，换成无序集合会让同一份配置在不同进程里排出不同顺序。</p>
     */
    private static List<String> collaborationTools(ToolProcessingContext context) {
        if (context.unattended()) {
            return List.of();
        }
        if (context.role() == OrchestrationRole.MEMBER) {
            return List.of(ToolCatalog.SEND_MAIL_TO_AGENT);
        }
        if (!OrchestrationRole.isRoot(context.role())) {
            return List.of();
        }
        if (context.teamId() != null) {
            return List.of(ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT,
                    ToolCatalog.PEEK_TEAMMATE_STATE, ToolCatalog.SEND_MAIL_TO_AGENT);
        }
        return context.delegationEnabled()
                ? List.of(ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT)
                : List.of();
    }

    private Set<String> collectForbiddenTools(Set<String> tools, ToolProcessingContext context) {
        Set<String> forbidden = new LinkedHashSet<>();
        // 只读意图在这里再收口一次：上游通常已传入生效档位，但子执行等调用点传的是继承来的档位，
        // 一旦哪条路径漏做收口，「沙箱只读、工具却放行」就是静默越权。判据仍只有
        // {@code SubmitMode#isReadOnly()} 一处，重复调用是幂等的，不构成两套口径。
        AgentPermissionMode effectiveMode = AgentPermissionMode.resolveEffective(
                context.permissionMode(), context.submitMode().isReadOnly());
        if (!effectiveMode.allowsWriteTools()) {
            Set<String> readOnly = toolCatalog.readOnlyNames();
            // 只读审阅（计划 / 问答语义）下禁用文件写工具与终端工具，经黑名单拦截而非改写静态 toolList。
            for (String name : tools) {
                boolean isTerminal = ToolCatalog.EXECUTE_COMMAND.equals(name) || ToolCatalog.MANAGE_COMMAND.equals(name);
                if (isTerminal) {
                    if (!effectiveMode.allowsTerminalTools()) {
                        forbidden.add(name);
                    }
                } else if (!readOnly.contains(name) && !isCommanderExempt(name, context.unattended())) {
                    forbidden.add(name);
                }
            }
        } else if (!effectiveMode.allowsTerminalTools()) {
            if (tools.contains(ToolCatalog.EXECUTE_COMMAND)) {
                forbidden.add(ToolCatalog.EXECUTE_COMMAND);
            }
            if (tools.contains(ToolCatalog.MANAGE_COMMAND)) {
                forbidden.add(ToolCatalog.MANAGE_COMMAND);
            }
        }
        // 只读问答只要「回答」：计划卡、选择卡、执行清单、子代理协作一律不进本次执行。
        if (context.submitMode().isAsk()) {
            for (String name : tools) {
                if (ASK_EXCLUDED_TOOLS.contains(name)) {
                    forbidden.add(name);
                }
            }
        }
        // 无人值守执行严禁进入人工交互或子代理委派等待，源头禁用相关工具。
        // 定时任务四件同样剔除：无人值守会话若能建或改定时任务，任务会自我繁殖、自我改写。
        if (context.unattended()) {
            forbidden.add(ToolCatalog.CREATE_PLAN);
            forbidden.add(ToolCatalog.REQUIRE_CHOICE);
            forbidden.add(ToolCatalog.CALL_SUB_AGENT);
            forbidden.add(ToolCatalog.TERMINATE_SUB_AGENT);
            forbidden.add(ToolCatalog.PEEK_TEAMMATE_STATE);
            forbidden.add(ToolCatalog.SEND_MAIL_TO_AGENT);
            forbidden.add(ToolCatalog.CREATE_SCHEDULED_TASK);
            forbidden.add(ToolCatalog.LIST_SCHEDULED_TASKS);
            forbidden.add(ToolCatalog.UPDATE_SCHEDULED_TASK);
            forbidden.add(ToolCatalog.DELETE_SCHEDULED_TASK);
        }
        return forbidden;
    }

    /**
     * 只读档的豁免：指挥者专属协作工具（委派、终止）自身没有写副作用 —— 子执行的档位由
     * {@code SubAgentRequestFactory} 一并下行继承，只读档委派出去的子代理同样改不了文件；
     * 终止只是取消已有执行，更不改文件。但在无人值守模式下不得豁免。
     */
    private static boolean isCommanderExempt(String toolName, boolean unattended) {
        return !unattended && ToolCatalog.COMMANDER_TOOLS.contains(toolName);
    }
}
