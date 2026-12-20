package com.summit.dp.tools.baseTools.sub_agent.delegation;

import com.summit.core.agent.AgentRequest;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.runtime.RuntimeEnvironment;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.tool.ToolExecution;
import com.summit.core.workspace.WorkspaceSpec;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.execution.RuntimeConfigurationTestSupport;
import com.summit.dp.mcp.application.service.McpService;
import com.summit.dp.model.Infrastructure.config.CompactionProperties;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.model.application.vo.RuntimeModel;
import com.summit.dp.shared.model.WorkspaceType;
import com.summit.dp.team.application.vo.TeamVO;
import com.summit.dp.tools.ToolListProcessorTestSupport;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.workflow.application.chat.BusinessSystemPromptBuilder;
import com.summit.dp.workflow.infrastructure.policy.SkillRootResolver;
import com.summit.dp.workflow.infrastructure.tools.arguments.CallSubAgentToolArgument;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.delegation.SubAgentRequestFactory;
import com.summit.dp.workspace.application.convert.WorkspaceConverter;
import com.summit.dp.workspace.application.policy.WorkspaceDirResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 子执行工作区解析的回归守卫：cwd 取值优先级（显式 workDir 胜出、空白时回落父会话 cwd）、
 * 运行类型与访问档位随父执行继承，以及确实没有 cwd 时不下发 workspaceSpec。
 *
 * <p>解析只按 cwd 字符串经 {@link WorkspaceConverter#toSpec(String, WorkspaceType, AgentPermissionMode)}
 * 组快照，不再回查工作区记录：同一条路径在不同运行类型下都由 {@code type} 决定挂载方式。</p>
 */
class SubAgentWorkspaceResolutionTest {
    private AgentRequest lastRequest;

    private final ModelService modelService = mock(ModelService.class);
    private final SettingsProvider settingsProvider = mock(SettingsProvider.class);
    private final WorkspaceConverter workspaceConverter = mock(WorkspaceConverter.class);

    private final SubAgentRequestFactory factory = new SubAgentRequestFactory(
            modelService, settingsProvider, workspaceConverter, new SkillRootResolver(""),
            new BusinessSystemPromptBuilder("", (workspace, toolSpec) -> workspace == null ? "" : "wiki=" + workspace.workDir()),
            ToolListProcessorTestSupport.create(), RuntimeConfigurationTestSupport.create(), List.of(),
            mock(McpService.class), new CompactionProperties(0.95, 9));

    @BeforeEach
    void stubModel() {
        when(settingsProvider.current()).thenReturn(Optional.empty());
        when(modelService.resolveRuntimeConfig(anyLong(), any())).thenReturn(new RuntimeModel(TextModelConfig.builder()
                .baseUrl("https://example.invalid").apiKey("k").modelName("m").build(), false));
    }

    @Test
    void explicitWorkDirWinsOverParentCwd() {
        WorkspaceSpec spec = mock(WorkspaceSpec.class);
        when(spec.workDir()).thenReturn("/explicit");
        when(workspaceConverter.resolveType()).thenReturn(WorkspaceType.LOCAL);
        when(workspaceConverter.toSpec(normalize("/explicit"), WorkspaceType.LOCAL, AgentPermissionMode.APPROVAL_REQUIRED))
                .thenReturn(spec);

        WorkspaceSpec resolved = build("/explicit", mock(Workspace.class), "/parent", AgentPermissionMode.APPROVAL_REQUIRED);

        assertSame(spec, resolved);
        verify(workspaceConverter).toSpec(normalize("/explicit"), WorkspaceType.LOCAL, AgentPermissionMode.APPROVAL_REQUIRED);
        assertEquals(normalize("/explicit"), ExecutionAttributes.readString(lastRequest.runtimeParametersOrDefault().getAttributes(), ExecutionAttributes.CWD));
        assertTrue(lastRequest.getContextSpec().getSystemPrompt().contains("wiki=/explicit"));
    }

    @Test
    void blankWorkDirFallsBackToParentCwd() {
        WorkspaceSpec spec = mock(WorkspaceSpec.class);
        when(workspaceConverter.resolveType()).thenReturn(WorkspaceType.LOCAL);
        when(workspaceConverter.toSpec(normalize("/parent"), WorkspaceType.LOCAL, AgentPermissionMode.APPROVAL_REQUIRED))
                .thenReturn(spec);

        WorkspaceSpec resolved = build("   ", mock(Workspace.class), "/parent", AgentPermissionMode.APPROVAL_REQUIRED);

        assertSame(spec, resolved);
        verify(workspaceConverter).toSpec(normalize("/parent"), WorkspaceType.LOCAL, AgentPermissionMode.APPROVAL_REQUIRED);
        assertEquals(normalize("/parent"), ExecutionAttributes.readString(lastRequest.runtimeParametersOrDefault().getAttributes(), ExecutionAttributes.CWD));
    }

    @Test
    void childInheritsParentSandboxAndReadOnlySnapshotAfterGlobalSettingsChange() {
        WorkspaceSpec spec = mock(WorkspaceSpec.class);
        Workspace parent = mock(Workspace.class);
        when(parent.runtimeEnvironment()).thenReturn(RuntimeEnvironment.builder().isolated(true).build());
        when(workspaceConverter.resolveType()).thenReturn(WorkspaceType.LOCAL);
        when(workspaceConverter.toSpec(normalize("/project"), WorkspaceType.SAND_BOX, AgentPermissionMode.READ_ONLY_REVIEW)).thenReturn(spec);

        WorkspaceSpec resolved = build(null, parent, "/project", AgentPermissionMode.READ_ONLY_REVIEW);

        assertSame(spec, resolved);
        verify(workspaceConverter).toSpec(normalize("/project"), WorkspaceType.SAND_BOX, AgentPermissionMode.READ_ONLY_REVIEW);
    }

    @Test
    void childInheritsParentSandboxFullAccessAfterGlobalSettingsChange() {
        WorkspaceSpec spec = mock(WorkspaceSpec.class);
        Workspace parent = mock(Workspace.class);
        when(parent.runtimeEnvironment()).thenReturn(RuntimeEnvironment.builder().isolated(true).build());
        when(workspaceConverter.resolveType()).thenReturn(WorkspaceType.LOCAL);
        when(workspaceConverter.toSpec(normalize("/project"), WorkspaceType.SAND_BOX, AgentPermissionMode.FULL_ACCESS)).thenReturn(spec);

        assertSame(spec, build(null, parent, "/project", AgentPermissionMode.FULL_ACCESS));
        verify(workspaceConverter).toSpec(normalize("/project"), WorkspaceType.SAND_BOX, AgentPermissionMode.FULL_ACCESS);
    }

    @Test
    void noParentWorkspaceAndNoWorkDirYieldsNullSpec() {
        WorkspaceSpec resolved = build(null, null, "/parent", AgentPermissionMode.APPROVAL_REQUIRED);

        assertNull(resolved);
        verify(workspaceConverter, never()).toSpec(anyString(), any(WorkspaceType.class), any(AgentPermissionMode.class));
    }

    @Test
    void subAgentWithWorkspaceDoesNotAutoReceiveWriteWiki() {
        WorkspaceSpec spec = mock(WorkspaceSpec.class);
        when(workspaceConverter.resolveType()).thenReturn(WorkspaceType.LOCAL);
        when(workspaceConverter.toSpec(normalize("/host/dir"), WorkspaceType.LOCAL, AgentPermissionMode.APPROVAL_REQUIRED)).thenReturn(spec);

        build("/host/dir", mock(Workspace.class), "/host/dir", AgentPermissionMode.APPROVAL_REQUIRED, List.of(ToolCatalog.READ_FILE));
        List<String> withoutWriteWiki = lastRequest.getToolSpec().getToolList();
        assertTrue(withoutWriteWiki.contains(ToolCatalog.LOAD_MEMORY));
        assertTrue(withoutWriteWiki.contains(ToolCatalog.SEARCH_WIKI));
        assertFalse(withoutWriteWiki.contains(ToolCatalog.WRITE_WIKI));

        build("/host/dir", mock(Workspace.class), "/host/dir", AgentPermissionMode.APPROVAL_REQUIRED,
                List.of(ToolCatalog.READ_FILE, ToolCatalog.WRITE_WIKI));
        assertTrue(lastRequest.getToolSpec().getToolList().contains(ToolCatalog.WRITE_WIKI));
    }

    /** 落库/比较用的路径形态由工厂统一归一化，断言跟着它走，不写死平台分隔符。 */
    private static String normalize(String input) {
        return WorkspaceDirResolver.normalizeString(input);
    }

    /** 经 build 走完整链路，断言最终落到请求上的 workspaceSpec。 */
    private WorkspaceSpec build(String workDir, Workspace parentWorkspace, String parentCwd, AgentPermissionMode accessMode) {
        return build(workDir, parentWorkspace, parentCwd, accessMode, List.of("read_file"));
    }

    private WorkspaceSpec build(String workDir, Workspace parentWorkspace, String parentCwd,
                               AgentPermissionMode accessMode, List<String> toolList) {
        AgentVO member = new AgentVO();
        member.setId(6L);
        member.setName("架构师");
        member.setModelId(4L);
        member.setToolList(toolList);

        CallSubAgentToolArgument argument = new CallSubAgentToolArgument();
        argument.setAgentId(6L);
        argument.setTask("任务");
        argument.setWorkDir(workDir);

        ToolExecution toolExecution = ToolExecution.builder()
                .executionId("900")
                .workspace(parentWorkspace)
                .attributes(Map.of(ExecutionAttributes.AGENT_ID, "5", ExecutionAttributes.TEAM_ID, "3",
                        AgentPermissionMode.ATTRIBUTE_KEY, accessMode.name()))
                .build();

        AgentRequest request = factory.build(argument, member, TeamVO.builder().id(3L).commanderAgentId(5L)
                .agents(List.of(member)).build(), toolExecution, workDir, "1234", parentCwd, List.of());
        lastRequest = request;
        assertEquals(accessMode, AgentPermissionMode.from(request.runtimeParametersOrDefault().getAttributes()));
        return request.getWorkspaceSpec();
    }
}
