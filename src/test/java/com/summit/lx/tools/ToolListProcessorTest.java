package com.summit.lx.tools;

import com.summit.core.agent.ToolSpec;
import com.summit.core.conf.McpConfig;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.tools.application.service.OrchestrationRole;
import com.summit.lx.tools.application.service.ToolListProcessor;
import com.summit.lx.tools.application.service.ToolProcessingContext;
import com.summit.lx.shared.model.AgentPermissionMode;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ToolListProcessorTest {
    /** 定时任务四件：建、查、改、删，无人值守会话一律不给。 */
    private static final List<String> SCHEDULED_TASK_TOOLS = List.of(ToolCatalog.CREATE_SCHEDULED_TASK,
            ToolCatalog.LIST_SCHEDULED_TASKS, ToolCatalog.UPDATE_SCHEDULED_TASK,
            ToolCatalog.DELETE_SCHEDULED_TASK);

    private final ToolCatalog catalog = mock(ToolCatalog.class);
    private final ToolListProcessor processor = new ToolListProcessor(catalog);

    @Test
    void imageGenerationIsGlobalButStillRespectsReadOnlyAccess() {
        when(catalog.readOnlyNames()).thenReturn(Set.of(ToolCatalog.READ_FILE));
        assertTrue(processor.process(null, ToolProcessingContext.builder().imageGeneration(true)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build()).contains(ToolCatalog.GENERATE_IMAGE));
        assertFalse(processor.process(null, ToolProcessingContext.builder().imageGeneration(true)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).build()).contains(ToolCatalog.GENERATE_IMAGE));
        assertFalse(processor.process(List.of(ToolCatalog.GENERATE_IMAGE), root()).contains(ToolCatalog.GENERATE_IMAGE));
    }

    @Test
    void defaultAgentToolsComeFromTheAgentRecord() {
        ToolProcessingContext context = ToolProcessingContext.builder().projectMemory(true)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        List<String> tools = processor.process(ToolCatalog.DEFAULT_AGENT_TOOLS, context);
        assertTrue(tools.contains(ToolCatalog.READ_FILE));
        assertTrue(tools.contains(ToolCatalog.LOAD_MEMORY));
        assertTrue(tools.contains(ToolCatalog.REQUIRE_CHOICE));
        assertTrue(tools.contains(ToolCatalog.MANAGE_COMMAND));
        assertFalse(tools.contains(ToolCatalog.READ_IMAGE));
        assertFalse(tools.contains(ToolCatalog.CALL_SUB_AGENT));
        assertEquals(List.of(), processor.process(null, root()), "没配清单的 Agent 不会凭空拿到基础工具集");
    }

    @Test
    void unboundProjectLosesWikiToolsButKeepsUserLevelMemory() {
        // 静态基础集里带着四个项目 wiki 工具，没有工作区就必须剔除：否则模型会拿着必然被拒的
        // 入口去安排写 wiki。write_user_memory 写的是跨项目用户记忆，与是否绑定工作区无关。
        List<String> tools = processor.process(ToolCatalog.DEFAULT_AGENT_TOOLS, ToolProcessingContext.builder()
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build());

        for (String wikiTool : List.of(ToolCatalog.LOAD_MEMORY, ToolCatalog.SEARCH_WIKI,
                ToolCatalog.WRITE_WIKI, ToolCatalog.EDIT_WIKI)) {
            assertFalse(tools.contains(wikiTool), wikiTool);
        }
        assertTrue(tools.contains(ToolCatalog.WRITE_USER_MEMORY));
        // 显式配置同样不能绕过：能力事实优先于 Agent 自己写了什么。
        assertFalse(processor.process(List.of(ToolCatalog.WRITE_WIKI), ToolProcessingContext.builder()
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build()).contains(ToolCatalog.WRITE_WIKI));
    }

    @Test
    void readOnlyDefaultAgentsKeepTheMemoryReader() {
        when(catalog.readOnlyNames()).thenReturn(Set.of(ToolCatalog.LOAD_MEMORY));
        ToolProcessingContext context = ToolProcessingContext.builder().projectMemory(true)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).build();
        assertTrue(processor.process(ToolCatalog.DEFAULT_AGENT_TOOLS, context).contains(ToolCatalog.LOAD_MEMORY));
    }

    @Test
    void projectAgentsReceiveWikiToolsAndReadOnlyModeForbidsWriting() {
        when(catalog.readOnlyNames()).thenReturn(Set.of(ToolCatalog.LOAD_MEMORY, ToolCatalog.SEARCH_WIKI));
        ToolProcessingContext customWritable = ToolProcessingContext.builder().projectMemory(true)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        assertEquals(List.of(ToolCatalog.LOAD_MEMORY, ToolCatalog.SEARCH_WIKI),
                processor.process(null, customWritable));
        assertEquals(List.of(ToolCatalog.WRITE_WIKI, ToolCatalog.LOAD_MEMORY, ToolCatalog.SEARCH_WIKI),
                processor.process(List.of(ToolCatalog.WRITE_WIKI), customWritable));

        ToolProcessingContext customReadOnly = ToolProcessingContext.builder().projectMemory(true)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).build();
        assertEquals(List.of(ToolCatalog.LOAD_MEMORY, ToolCatalog.SEARCH_WIKI),
                processor.process(List.of(ToolCatalog.WRITE_WIKI), customReadOnly));
        assertEquals(List.of(ToolCatalog.WRITE_WIKI, ToolCatalog.LOAD_MEMORY, ToolCatalog.SEARCH_WIKI),
                processor.processSpec(List.of(ToolCatalog.WRITE_WIKI), customReadOnly).getToolList(),
                "自定义 Agent 显式勾选的写工具留在声明表，由禁用名单拦截");
        assertEquals(List.of(),
                processor.processSpec(List.of(ToolCatalog.WRITE_WIKI), customReadOnly).getDeferredTools());
        assertEquals(List.of(ToolCatalog.WRITE_WIKI),
                processor.processSpec(List.of(ToolCatalog.WRITE_WIKI), customReadOnly).getForbiddenTools());

        ToolProcessingContext defaultWritable = ToolProcessingContext.builder().projectMemory(true)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        assertTrue(processor.process(ToolCatalog.DEFAULT_AGENT_TOOLS, defaultWritable).contains(ToolCatalog.WRITE_WIKI));

        ToolProcessingContext defaultReadOnly = ToolProcessingContext.builder().projectMemory(true)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).build();
        assertFalse(processor.process(ToolCatalog.DEFAULT_AGENT_TOOLS, defaultReadOnly).contains(ToolCatalog.WRITE_WIKI));
        assertTrue(processor.processSpec(ToolCatalog.DEFAULT_AGENT_TOOLS, defaultReadOnly)
                .getForbiddenTools().contains(ToolCatalog.WRITE_WIKI));
    }

    @Test
    void visionAddsTheImageToolAndDisabledVisionRemovesEvenExplicitSelection() {
        assertEquals(List.of(ToolCatalog.READ_FILE, ToolCatalog.READ_IMAGE), processor.process(List.of(ToolCatalog.READ_FILE),
                ToolProcessingContext.builder().vision(true).permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build()));
        assertEquals(List.of(ToolCatalog.READ_FILE), processor.process(List.of(ToolCatalog.READ_FILE, ToolCatalog.READ_IMAGE), root()));
    }

    @Test
    void nullAndEmptyListsDoNotGrantRegisteredToolsAndInputOrderIsStable() {
        when(catalog.names()).thenReturn(Set.of(ToolCatalog.READ_FILE, ToolCatalog.EDIT_FILE));
        assertEquals(List.of(), processor.process(null, root()));
        assertEquals(List.of(), processor.process(List.of(), root()));
        assertEquals(List.of(ToolCatalog.READ_FILE, ToolCatalog.EDIT_FILE), processor.process(
                Arrays.asList(null, " ", " read_file ", ToolCatalog.READ_FILE, ToolCatalog.EDIT_FILE), root()));
    }

    @Test
    void commandersAndMembersReceiveDifferentCollaborationTools() {
        ToolProcessingContext commander = ToolProcessingContext.builder().agentId(7L).teamId(9L)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        assertEquals(List.of(ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT,
                        ToolCatalog.PEEK_TEAMMATE_STATE, ToolCatalog.SEND_MAIL_TO_AGENT),
                processor.process(null, commander));
        ToolProcessingContext member = ToolProcessingContext.builder().role(OrchestrationRole.MEMBER).agentId(8L).teamId(9L)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        assertEquals(List.of(ToolCatalog.SEND_MAIL_TO_AGENT), processor.process(
                List.of(ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT,
                        ToolCatalog.PEEK_TEAMMATE_STATE), member));
        assertTrue(processor.process(List.of(ToolCatalog.CALL_SUB_AGENT, ToolCatalog.SEND_MAIL_TO_AGENT), root()).isEmpty());
    }

    @Test
    void soloRootWithDelegationGetsTheFullCommanderSetAndWithoutItGetsNothing() {
        ToolProcessingContext enabled = ToolProcessingContext.builder().agentId(7L).delegationEnabled(true)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        // 通用委派的目标来自 delegatable 目录，窥探、终止与邮件均按委派回执里的 subSessionId 定位
        assertEquals(List.of(ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT,
                        ToolCatalog.PEEK_TEAMMATE_STATE, ToolCatalog.SEND_MAIL_TO_AGENT),
                processor.process(null, enabled));

        ToolProcessingContext disabled = ToolProcessingContext.builder().agentId(7L)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        assertEquals(List.of(), processor.process(List.of(ToolCatalog.CALL_SUB_AGENT), disabled));
    }

    @Test
    void commanderToolsSurviveTheReadOnlyGateBecauseTheyHaveNoWriteSideEffect() {
        when(catalog.readOnlyNames()).thenReturn(Set.of(ToolCatalog.READ_FILE, ToolCatalog.PEEK_TEAMMATE_STATE));
        ToolProcessingContext context = ToolProcessingContext.builder().agentId(7L).delegationEnabled(true)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).build();
        assertEquals(List.of(ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT,
                        ToolCatalog.PEEK_TEAMMATE_STATE),
                processor.process(null, context),
                "委派与终止走指挥者豁免，窥探本身只读；发信带写副作用，只读档删掉");
        ToolSpec spec = processor.processSpec(null, context);
        assertEquals(List.of(ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT,
                        ToolCatalog.PEEK_TEAMMATE_STATE, ToolCatalog.SEND_MAIL_TO_AGENT), spec.getToolList(),
                "声明清单保持恒定，只读限制落在禁用名单上");
        assertFalse(spec.getForbiddenTools().contains(ToolCatalog.CALL_SUB_AGENT));
        assertFalse(spec.getForbiddenTools().contains(ToolCatalog.TERMINATE_SUB_AGENT));
        assertTrue(spec.getForbiddenTools().contains(ToolCatalog.SEND_MAIL_TO_AGENT));
    }

    @Test
    void readOnlyAccessStripsMutationAndTerminalTools() {
        when(catalog.readOnlyNames()).thenReturn(Set.of(ToolCatalog.READ_FILE));
        ToolProcessingContext context = ToolProcessingContext.builder().agentId(7L).teamId(9L).vision(true)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).build();
        List<String> tools = processor.process(List.of(ToolCatalog.READ_FILE, ToolCatalog.EDIT_FILE,
                ToolCatalog.EXECUTE_COMMAND, ToolCatalog.MANAGE_COMMAND), context);
        // 委派与终止自身没有写副作用，只读档下保留它们（目标资格另由委派入口校验），其余写工具与终端工具一律拦掉
        assertEquals(List.of(ToolCatalog.READ_FILE, ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT), tools);
        assertFalse(tools.contains(ToolCatalog.EXECUTE_COMMAND));
        assertFalse(tools.contains(ToolCatalog.MANAGE_COMMAND));
        assertFalse(tools.contains(ToolCatalog.READ_IMAGE));
    }

    @Test
    void readOnlyAccessForbidsPlanToolsExceptThePlanCommandRound() {
        when(catalog.readOnlyNames()).thenReturn(Set.of(ToolCatalog.READ_FILE, ToolCatalog.CREATE_PLAN,
                ToolCatalog.REQUIRE_CHOICE, ToolCatalog.CREATE_CHECKLIST));
        ToolProcessingContext readOnly = ToolProcessingContext.builder().agentId(7L)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).build();
        assertEquals(List.of(ToolCatalog.READ_FILE, ToolCatalog.REQUIRE_CHOICE, ToolCatalog.CREATE_CHECKLIST),
                processor.process(
                        List.of(ToolCatalog.READ_FILE, ToolCatalog.CREATE_PLAN, ToolCatalog.REQUIRE_CHOICE,
                                ToolCatalog.CREATE_CHECKLIST), readOnly),
                "只读访问档位禁用方案卡，保留提问卡与执行清单");

        // 无人值守 + 只读访问必须继续禁用提问卡与方案卡，避免无人应答挂起
        ToolProcessingContext unattendedReadOnly = ToolProcessingContext.builder().agentId(7L)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).unattended(true).build();
        assertEquals(List.of(ToolCatalog.READ_FILE, ToolCatalog.CREATE_CHECKLIST),
                processor.process(
                        List.of(ToolCatalog.READ_FILE, ToolCatalog.CREATE_PLAN, ToolCatalog.REQUIRE_CHOICE,
                                ToolCatalog.CREATE_CHECKLIST), unattendedReadOnly),
                "无人值守模式下即便处于只读档也不得暴露 require_choice / create_plan");

        // /plan 轮次同样以只读访问档位执行，但它正是为了那张方案卡：放行计划工具，写工具与终端照旧拦掉
        ToolProcessingContext planRound = ToolProcessingContext.builder().agentId(7L)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).plan(true).build();
        List<String> tools = processor.process(
                List.of(ToolCatalog.READ_FILE, ToolCatalog.CREATE_PLAN, ToolCatalog.REQUIRE_CHOICE,
                        ToolCatalog.WRITE_FILE), planRound);
        assertTrue(tools.contains(ToolCatalog.CREATE_PLAN), "/plan 轮次必须拿得到 create_plan");
        assertTrue(tools.contains(ToolCatalog.REQUIRE_CHOICE), "/plan 轮次照旧拿得到 require_choice");
        assertFalse(tools.contains(ToolCatalog.WRITE_FILE));
    }

    @Test
    void registeredReadOnlyAdditionsSurviveTheSameFilter() {
        when(catalog.readOnlyNames()).thenReturn(Set.of(ToolCatalog.READ_IMAGE, ToolCatalog.CREATE_PLAN));
        ToolProcessingContext context = ToolProcessingContext.builder().vision(true)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).build();
        assertEquals(Set.of(ToolCatalog.READ_IMAGE),
                Set.copyOf(processor.process(List.of(ToolCatalog.EDIT_FILE), context)),
                "补齐的只读工具要能过只读滤网；计划工具在只读访问档位下另被禁掉");
    }

    @Test
    void availableMcpDoesNotInjectKernelEntries() {
        McpConfig mcp = mock(McpConfig.class);
        when(mcp.getMcp()).thenReturn(List.of(mock(McpConfig.MCP.class)));
        ToolProcessingContext context = ToolProcessingContext.builder().mcpConfig(mcp).permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        assertEquals(List.of(), processor.process(List.of(), context),
                "MCP 三级入口是框架内核工具，默认注册且恒准入，业务侧不再往名单里塞");
    }

    @Test
    void theReadOnlyFilterLeavesTheInjectedListAlone() {
        when(catalog.readOnlyNames()).thenReturn(Set.of(ToolCatalog.READ_FILE));
        McpConfig mcp = mock(McpConfig.class);
        when(mcp.getMcp()).thenReturn(List.of(mock(McpConfig.MCP.class)));
        ToolProcessingContext context = ToolProcessingContext.builder().mcpConfig(mcp)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).build();
        assertEquals(List.of(ToolCatalog.READ_FILE), processor.process(List.of(ToolCatalog.READ_FILE, ToolCatalog.EDIT_FILE), context),
                "只读档只按注册表剔除写工具，内核工具本来就不在名单里");
    }

    @Test
    void unattendedRunsCannotTouchScheduledTasks() {
        when(catalog.readOnlyNames()).thenReturn(Set.of(ToolCatalog.READ_FILE, ToolCatalog.LIST_SCHEDULED_TASKS));
        ToolProcessingContext attended = ToolProcessingContext.builder()
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        List<String> attendedTools = processor.process(ToolCatalog.DEFAULT_AGENT_TOOLS, attended);
        assertTrue(attendedTools.containsAll(SCHEDULED_TASK_TOOLS),
                "有人值守的会话要能建、查、改、删定时任务");

        // 无人值守会话若能写定时任务，任务会自我繁殖（每轮再建一个）或被自己改写；查询同样剔除，
        // 避免模型在无人值守轮次里把任务清单当上下文翻。
        ToolProcessingContext unattended = ToolProcessingContext.builder().unattended(true)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        List<String> tools = processor.process(ToolCatalog.DEFAULT_AGENT_TOOLS, unattended);
        for (String tool : SCHEDULED_TASK_TOOLS) {
            assertFalse(tools.contains(tool), tool);
        }
        assertTrue(processor.processSpec(ToolCatalog.DEFAULT_AGENT_TOOLS, unattended).getForbiddenTools()
                .containsAll(SCHEDULED_TASK_TOOLS));
    }

    @Test
    void readOnlyReviewForbidsCreatingTasksButStillAllowsListing() {
        when(catalog.readOnlyNames()).thenReturn(Set.of(ToolCatalog.READ_FILE, ToolCatalog.LIST_SCHEDULED_TASKS));
        ToolProcessingContext context = ToolProcessingContext.builder()
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).build();
        List<String> tools = processor.process(
                List.of(ToolCatalog.LIST_SCHEDULED_TASKS, ToolCatalog.CREATE_SCHEDULED_TASK), context);
        assertEquals(List.of(ToolCatalog.LIST_SCHEDULED_TASKS), tools,
                "建任务是写副作用，只读档必须拦掉；查询是只读，按注册表放行");
    }

    @Test
    void defaultAgentDefersTheRareToolsAndKeepsTheCoreDeclared() {
        ToolProcessingContext context = ToolProcessingContext.builder().projectMemory(true)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).deferRareTools(true).build();
        ToolSpec spec = processor.processSpec(ToolCatalog.DEFAULT_AGENT_TOOLS, context);

        assertEquals(ToolCatalog.DEFERRED_TOOLS, Set.copyOf(spec.getDeferredTools()));
        assertTrue(spec.getToolList().containsAll(List.of(ToolCatalog.READ_FILE, ToolCatalog.READ_DOCUMENT,
                ToolCatalog.WRITE_FILE, ToolCatalog.EXECUTE_COMMAND, ToolCatalog.CREATE_PLAN,
                ToolCatalog.UPDATE_CHECKLIST_STEP)), "核心工具与 create_plan 必须常驻声明");
        assertFalse(spec.getDeferredTools().contains(ToolCatalog.CREATE_PLAN));
        for (String deferred : ToolCatalog.DEFERRED_TOOLS) {
            assertFalse(spec.getToolList().contains(deferred), deferred);
            assertTrue(spec.grants(deferred), "下沉只改披露，不改授权：" + deferred);
        }
        assertEquals(ToolCatalog.DEFAULT_AGENT_TOOLS.size(),
                spec.getToolList().size() + spec.getDeferredTools().size(),
                "两档合起来就是 Agent 的授权全集，一个不多一个不少");
    }

    @Test
    void planRoundKeepsTheSameDeclaredToolsAsANormalRound() {
        ToolProcessingContext normalRound = ToolProcessingContext.builder().projectMemory(true)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).deferRareTools(true).build();
        ToolProcessingContext planRound = ToolProcessingContext.builder().projectMemory(true)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).plan(true).deferRareTools(true).build();
        ToolSpec normal = processor.processSpec(ToolCatalog.DEFAULT_AGENT_TOOLS, normalRound);
        ToolSpec planned = processor.processSpec(ToolCatalog.DEFAULT_AGENT_TOOLS, planRound);

        assertTrue(normal.getToolList().contains(ToolCatalog.CREATE_PLAN));
        assertTrue(planned.getToolList().contains(ToolCatalog.CREATE_PLAN));
        assertEquals(normal.getToolList(), planned.getToolList(),
                "普通轮与 /plan 轮声明表必须完全一致，避免切换时打穿前缀缓存");
        assertFalse(planned.getDeferredTools().contains(ToolCatalog.CREATE_PLAN));
    }

    @Test
    void customAgentKeepsExplicitlyConfiguredToolsDeclared() {
        List<String> configured = List.of(ToolCatalog.READ_FILE, ToolCatalog.WRITE_WIKI,
                ToolCatalog.CREATE_SCHEDULED_TASK);
        ToolProcessingContext custom = ToolProcessingContext.builder().projectMemory(true)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        ToolSpec spec = processor.processSpec(configured, custom);

        assertTrue(spec.getToolList().containsAll(configured), "自定义 Agent 显式勾选的工具不该被下沉");
        assertEquals(List.of(), spec.getDeferredTools());
    }

    @Test
    void recomputeForbiddenToolsMatchesProcessSpecWithoutChangingDeclaredOrDeferred() {
        when(catalog.readOnlyNames()).thenReturn(Set.of(ToolCatalog.READ_FILE, ToolCatalog.CREATE_CHECKLIST));
        ToolSpec initial = processor.processSpec(ToolCatalog.DEFAULT_AGENT_TOOLS, ToolProcessingContext.builder()
                .projectMemory(true)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW)
                .plan(true)
                .deferRareTools(true)
                .build());

        for (AgentPermissionMode mode : List.of(AgentPermissionMode.APPROVAL_REQUIRED,
                AgentPermissionMode.FULL_ACCESS, AgentPermissionMode.READ_ONLY_REVIEW)) {
            for (boolean unattended : List.of(false, true)) {
                ToolSpec expected = processor.processSpec(ToolCatalog.DEFAULT_AGENT_TOOLS,
                        ToolProcessingContext.builder()
                                .projectMemory(true)
                                .permissionMode(mode)
                                .plan(false)
                                .unattended(unattended)
                                .deferRareTools(true)
                                .build());
                ToolSpec recomputed = processor.recomputeForbiddenTools(initial, mode, unattended);
                assertEquals(initial.getToolList(), recomputed.getToolList());
                assertEquals(initial.getDeferredTools(), recomputed.getDeferredTools());
                assertEquals(Set.copyOf(expected.getForbiddenTools()), Set.copyOf(recomputed.getForbiddenTools()),
                        "mode=" + mode + ", unattended=" + unattended);
            }
        }
    }

    private ToolProcessingContext root() {
        return ToolProcessingContext.builder().permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
    }
}
