package com.summit.dp.tools;

import com.summit.core.conf.McpConfig;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.tools.application.service.OrchestrationRole;
import com.summit.dp.tools.application.service.ToolListProcessor;
import com.summit.dp.tools.application.service.ToolProcessingContext;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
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
    void onlyTheDefaultAgentReceivesTheDefaultTools() {
        ToolProcessingContext context = ToolProcessingContext.builder().defaultAgent(true).projectMemory(true)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        List<String> tools = processor.process(null, context);
        assertTrue(tools.contains(ToolCatalog.READ_FILE));
        assertTrue(tools.contains(ToolCatalog.LOAD_MEMORY));
        assertTrue(tools.contains(ToolCatalog.REQUIRE_CHOICE));
        assertTrue(tools.contains(ToolCatalog.MANAGE_COMMAND));
        assertFalse(tools.contains(ToolCatalog.READ_IMAGE));
        assertFalse(tools.contains(ToolCatalog.CALL_SUB_AGENT));
        assertEquals(List.of(), processor.process(null, root()));
    }

    @Test
    void unboundProjectLosesWikiToolsButKeepsUserLevelMemory() {
        // 静态基础集里带着四个项目 wiki 工具，没有工作区就必须剔除：否则模型会拿着必然被拒的
        // 入口去安排写 wiki。write_user_memory 写的是跨项目用户记忆，与是否绑定工作区无关。
        List<String> tools = processor.process(null, ToolProcessingContext.builder().defaultAgent(true)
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
        ToolProcessingContext context = ToolProcessingContext.builder().defaultAgent(true).projectMemory(true)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).build();
        assertTrue(processor.process(null, context).contains(ToolCatalog.LOAD_MEMORY));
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
        assertTrue(processor.processSpec(List.of(ToolCatalog.WRITE_WIKI), customReadOnly).getToolList()
                .contains(ToolCatalog.WRITE_WIKI));
        assertEquals(List.of(ToolCatalog.WRITE_WIKI),
                processor.processSpec(List.of(ToolCatalog.WRITE_WIKI), customReadOnly).getForbiddenTools());

        ToolProcessingContext defaultWritable = ToolProcessingContext.builder().defaultAgent(true).projectMemory(true)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        assertTrue(processor.process(null, defaultWritable).contains(ToolCatalog.WRITE_WIKI));

        ToolProcessingContext defaultReadOnly = ToolProcessingContext.builder().defaultAgent(true).projectMemory(true)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).build();
        assertFalse(processor.process(null, defaultReadOnly).contains(ToolCatalog.WRITE_WIKI));
        assertTrue(processor.processSpec(null, defaultReadOnly).getForbiddenTools().contains(ToolCatalog.WRITE_WIKI));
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
    void soloRootGetsOnlyDelegationWhenTheGlobalSwitchIsOn() {
        ToolProcessingContext enabled = ToolProcessingContext.builder().agentId(7L).delegationEnabled(true)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        // 没有团队就没有队友名单与收件人：只授予委派与终止，窥探与邮件一律不给
        assertEquals(List.of(ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT), processor.process(
                List.of(ToolCatalog.PEEK_TEAMMATE_STATE, ToolCatalog.SEND_MAIL_TO_AGENT), enabled));

        ToolProcessingContext disabled = ToolProcessingContext.builder().agentId(7L)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        assertEquals(List.of(), processor.process(List.of(ToolCatalog.CALL_SUB_AGENT), disabled));
    }

    @Test
    void bareModelRootGetsDelegationWithoutAnAgentIdentity() {
        // 裸模型会话（未绑定 Agent）同样是「非团队会话」：开关打开就授予委派。
        // 委派方没有 Agent 身份只意味着无从「委派给自己」，不等于没有委派权。
        ToolProcessingContext enabled = ToolProcessingContext.builder().delegationEnabled(true)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        assertEquals(List.of(ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT), processor.process(
                List.of(ToolCatalog.PEEK_TEAMMATE_STATE, ToolCatalog.SEND_MAIL_TO_AGENT), enabled));

        ToolProcessingContext disabled = ToolProcessingContext.builder()
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        assertTrue(processor.process(List.of(ToolCatalog.CALL_SUB_AGENT), disabled).isEmpty());
    }

    @Test
    void commanderToolsSurviveTheReadOnlyGateBecauseTheyHaveNoWriteSideEffect() {
        when(catalog.readOnlyNames()).thenReturn(Set.of(ToolCatalog.READ_FILE));
        ToolProcessingContext context = ToolProcessingContext.builder().agentId(7L).delegationEnabled(true)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).build();
        assertEquals(List.of(ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT),
                processor.process(null, context));
        assertEquals(List.of(ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT),
                processor.processSpec(null, context).getToolList(),
                "只读档下委派与终止都必须留在准入名单里，同时不得进入 forbidden 名单");
        assertFalse(processor.processSpec(null, context).getForbiddenTools().contains(ToolCatalog.CALL_SUB_AGENT));
        assertFalse(processor.processSpec(null, context).getForbiddenTools().contains(ToolCatalog.TERMINATE_SUB_AGENT));
    }

    @Test
    void readOnlyReviewAndPlanModeStripMutationAndTerminalTools() {
        when(catalog.readOnlyNames()).thenReturn(Set.of(ToolCatalog.READ_FILE));
        ToolProcessingContext context = ToolProcessingContext.builder().agentId(7L).teamId(9L).vision(true).mode(SubmitMode.PLAN)
                .skillRoot(Path.of("skills")).permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        List<String> tools = processor.process(List.of(ToolCatalog.READ_FILE, ToolCatalog.EDIT_FILE,
                ToolCatalog.EXECUTE_COMMAND, ToolCatalog.MANAGE_COMMAND), context);
        // 委派与终止自身没有写副作用（子执行继承档位），只读档下保留它们，其余写工具与终端工具一律拦掉
        assertEquals(List.of(ToolCatalog.READ_FILE, ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT), tools);
        assertFalse(tools.contains(ToolCatalog.EXECUTE_COMMAND));
        assertFalse(tools.contains(ToolCatalog.MANAGE_COMMAND));
        assertFalse(tools.contains(ToolCatalog.READ_IMAGE));
    }

    @Test
    void askModeStripsEveryInteractiveAndDelegationToolEvenUnderReadOnly() {
        when(catalog.readOnlyNames()).thenReturn(Set.of(ToolCatalog.READ_FILE, ToolCatalog.CREATE_PLAN,
                ToolCatalog.REQUIRE_CHOICE, ToolCatalog.CREATE_CHECKLIST));
        // teamId 会让协作工具进入候选名单，正好验证问答模式下它们被剔掉，而不是靠「没授予」蒙过去。
        ToolProcessingContext context = ToolProcessingContext.builder().agentId(7L).teamId(9L)
                .mode(SubmitMode.ASK).permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).build();
        List<String> tools = processor.process(List.of(ToolCatalog.READ_FILE), context);
        assertEquals(List.of(ToolCatalog.READ_FILE), tools,
                "问答模式只留只读查阅：计划卡、选择卡、执行清单与子代理协作都不得进入名单");
    }

    @Test
    void registeredReadOnlyAdditionsSurviveTheSameFilter() {
        when(catalog.readOnlyNames()).thenReturn(Set.of(ToolCatalog.READ_IMAGE, ToolCatalog.CREATE_PLAN));
        ToolProcessingContext context = ToolProcessingContext.builder().vision(true).mode(SubmitMode.PLAN).skillRoot(Path.of("skills"))
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW).build();
        assertEquals(Set.of(ToolCatalog.READ_IMAGE, ToolCatalog.CREATE_PLAN),
                Set.copyOf(processor.process(List.of(ToolCatalog.EDIT_FILE), context)),
                "补齐的只读工具要能过只读滤网；read_skill 属内核工具，不再由业务侧补");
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
        ToolProcessingContext attended = ToolProcessingContext.builder().defaultAgent(true)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        List<String> attendedTools = processor.process(null, attended);
        assertTrue(attendedTools.containsAll(SCHEDULED_TASK_TOOLS),
                "有人值守的会话要能建、查、改、删定时任务");

        // 无人值守会话若能写定时任务，任务会自我繁殖（每轮再建一个）或被自己改写；查询同样剔除，
        // 避免模型在无人值守轮次里把任务清单当上下文翻。
        ToolProcessingContext unattended = ToolProcessingContext.builder().defaultAgent(true).unattended(true)
                .permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
        List<String> tools = processor.process(null, unattended);
        for (String tool : SCHEDULED_TASK_TOOLS) {
            assertFalse(tools.contains(tool), tool);
        }
        assertTrue(processor.processSpec(null, unattended).getForbiddenTools()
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

    private ToolProcessingContext root() {
        return ToolProcessingContext.builder().permissionMode(AgentPermissionMode.APPROVAL_REQUIRED).build();
    }
}
