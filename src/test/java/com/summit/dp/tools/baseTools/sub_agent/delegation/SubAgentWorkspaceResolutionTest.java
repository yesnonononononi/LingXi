package com.summit.dp.tools.baseTools.sub_agent.delegation;

import com.summit.core.agent.AgentRequest;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.runtime.RuntimeEnvironment;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.tool.ToolExecution;
import com.summit.core.workspace.WorkspaceSpec;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.execution.RuntimeConfigurationTestSupport;
import com.summit.dp.mcp.application.service.McpService;
import com.summit.dp.model.Infrastructure.config.CompactionProperties;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.model.application.vo.RuntimeModel;
import com.summit.dp.shared.model.WorkspaceType;
import com.summit.dp.shared.vo.WorkspaceVO;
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
import com.summit.dp.workspace.application.service.WorkspaceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 缺陷B 的确定性回归守卫：为子执行解析 {@link WorkspaceSpec} 时，
 * sandbox 模式下「容器内 workDir 与 workspace.host_dir 不匹配」必须能回落到父会话绑定的工作空间，
 * 而不是抛 {@code IllegalStateException}。
 */
class SubAgentWorkspaceResolutionTest {
    private AgentRequest lastRequest;

    private final WorkspaceService workspaceService = mock(WorkspaceService.class);
    private final ModelService modelService = mock(ModelService.class);
    private final SettingsProvider settingsProvider = mock(SettingsProvider.class);
    private final WorkspaceConverter workspaceConverter = mock(WorkspaceConverter.class);

    private final SubAgentRequestFactory factory = new SubAgentRequestFactory(
            mock(com.summit.dp.workspace.application.policy.WorkspaceDirResolver.class), modelService, settingsProvider, workspaceConverter, new SkillRootResolver(""),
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
    void containerWorkDirFallsBackToParentWorkspaceSpec() {
        WorkspaceSpec spec = mock(WorkspaceSpec.class);
        WorkspaceVO parentVo = WorkspaceVO.builder().id(1L).name("t05-ws")
                .hostDir("D:\\Code\\LingXi\\.run\\t05_ws").workDir("/t05_ws").build();
        Workspace parent = mock(Workspace.class);

        // sandbox：模型回传的 workDir 是容器内路径，findByDir 必然落空
        when(workspaceService.findByDir("/t05_ws")).thenReturn(Result.success(null));
        when(workspaceService.findById(1L)).thenReturn(Result.success(parentVo));
        when(workspaceConverter.resolveType()).thenReturn(WorkspaceType.SAND_BOX);
        when(workspaceConverter.toSpec(any(WorkspaceVO.class), any(WorkspaceType.class), any(AgentPermissionMode.class))).thenReturn(spec);

        WorkspaceSpec resolved = buildWithWorkDir("/t05_ws", parent, 1L);

        assertSame(spec, resolved);
        verify(workspaceService).findByDir("/t05_ws");
        assertEquals("/t05_ws", ExecutionAttributes.readString(lastRequest.runtimeParametersOrDefault().getAttributes(), ExecutionAttributes.CWD));
        verify(workspaceService).findById(1L);
    }

    @Test
    void registeredWorkDirWinsWithoutParentFallback() {
        WorkspaceSpec spec = mock(WorkspaceSpec.class);
        when(spec.workDir()).thenReturn("/host/dir");
        WorkspaceVO matched = WorkspaceVO.builder().id(9L).name("local-ws")
                .hostDir("/host/dir").workDir("/host/dir").build();
        Workspace parent = mock(Workspace.class);

        when(workspaceService.findByDir("/host/dir")).thenReturn(Result.success(matched));
        when(workspaceConverter.resolveType()).thenReturn(WorkspaceType.LOCAL);
        when(workspaceConverter.toSpec(any(WorkspaceVO.class), any(WorkspaceType.class), any(AgentPermissionMode.class))).thenReturn(spec);

        WorkspaceSpec resolved = buildWithWorkDir("/host/dir", parent, 1L);

        assertSame(spec, resolved);
        verify(workspaceService).findByDir("/host/dir");
        assertEquals("/host/dir", ExecutionAttributes.readString(lastRequest.runtimeParametersOrDefault().getAttributes(), ExecutionAttributes.CWD));
        assertTrue(lastRequest.getContextSpec().getSystemPrompt().contains("wiki=/host/dir"));
        verify(workspaceService, never()).findById(any());
    }

    @Test
    void childInheritsParentSandboxAndReadOnlySnapshotAfterGlobalSettingsChange() {
        WorkspaceSpec spec = mock(WorkspaceSpec.class);
        WorkspaceVO parentVo = WorkspaceVO.builder().id(1L).name("project").hostDir("/project").workDir("/project").build();
        Workspace parent = mock(Workspace.class);
        when(parent.runtimeEnvironment()).thenReturn(RuntimeEnvironment.builder().isolated(true).build());
        when(workspaceService.findById(1L)).thenReturn(Result.success(parentVo));
        when(workspaceConverter.resolveType()).thenReturn(WorkspaceType.LOCAL);
        when(workspaceConverter.toSpec(parentVo, WorkspaceType.SAND_BOX, AgentPermissionMode.READ_ONLY_REVIEW)).thenReturn(spec);
        WorkspaceSpec resolved = buildWithWorkDir(null, parent, 1L, AgentPermissionMode.READ_ONLY_REVIEW);
        assertSame(spec, resolved);
        verify(workspaceConverter).toSpec(parentVo, WorkspaceType.SAND_BOX, AgentPermissionMode.READ_ONLY_REVIEW);
    }

    @Test
    void childInheritsParentSandboxFullAccessAfterGlobalSettingsChange() {
        WorkspaceSpec spec = mock(WorkspaceSpec.class);
        WorkspaceVO parentVo = WorkspaceVO.builder().id(1L).name("project").hostDir("/project").workDir("/project").build();
        Workspace parent = mock(Workspace.class);
        when(parent.runtimeEnvironment()).thenReturn(RuntimeEnvironment.builder().isolated(true).build());
        when(workspaceService.findById(1L)).thenReturn(Result.success(parentVo));
        when(workspaceConverter.resolveType()).thenReturn(WorkspaceType.LOCAL);
        when(workspaceConverter.toSpec(parentVo, WorkspaceType.SAND_BOX, AgentPermissionMode.FULL_ACCESS)).thenReturn(spec);
        assertSame(spec, buildWithWorkDir(null, parent, 1L, AgentPermissionMode.FULL_ACCESS));
        verify(workspaceConverter).toSpec(parentVo, WorkspaceType.SAND_BOX, AgentPermissionMode.FULL_ACCESS);
    }

    @Test
    void noParentWorkspaceYieldsNullSpec() {
        when(workspaceService.findByDir(anyString())).thenReturn(Result.success(null));

        WorkspaceSpec resolved = buildWithWorkDir("/t05_ws", null, null);

        assertNull(resolved);
        verify(workspaceService, never()).findById(any());
    }

    @Test
    void subAgentWithWorkspaceDoesNotAutoReceiveWriteWiki() {
        WorkspaceSpec spec = mock(WorkspaceSpec.class);
        when(spec.workDir()).thenReturn("/host/dir");
        WorkspaceVO matched = WorkspaceVO.builder().id(9L).name("local-ws")
                .hostDir("/host/dir").workDir("/host/dir").build();
        Workspace parent = mock(Workspace.class);

        when(workspaceService.findByDir("/host/dir")).thenReturn(Result.success(matched));
        when(workspaceConverter.resolveType()).thenReturn(WorkspaceType.LOCAL);
        when(workspaceConverter.toSpec(any(WorkspaceVO.class), any(WorkspaceType.class), any(AgentPermissionMode.class))).thenReturn(spec);

        buildWithWorkDir("/host/dir", parent, 1L, AgentPermissionMode.APPROVAL_REQUIRED, List.of(ToolCatalog.READ_FILE));
        List<String> withoutWriteWiki = lastRequest.getToolSpec().getToolList();
        assertTrue(withoutWriteWiki.contains(ToolCatalog.LOAD_MEMORY));
        assertTrue(withoutWriteWiki.contains(ToolCatalog.SEARCH_WIKI));
        assertFalse(withoutWriteWiki.contains(ToolCatalog.WRITE_WIKI));

        buildWithWorkDir("/host/dir", parent, 1L, AgentPermissionMode.APPROVAL_REQUIRED,
                List.of(ToolCatalog.READ_FILE, ToolCatalog.WRITE_WIKI));
        assertTrue(lastRequest.getToolSpec().getToolList().contains(ToolCatalog.WRITE_WIKI));
    }

    /** 经 build 走完整链路，断言最终落到请求上的 workspaceSpec。 */
    private WorkspaceSpec buildWithWorkDir(String workDir, Workspace parentWorkspace, Long parentWorkspaceId) {
        return buildWithWorkDir(workDir, parentWorkspace, parentWorkspaceId, AgentPermissionMode.APPROVAL_REQUIRED);
    }

    private WorkspaceSpec buildWithWorkDir(String workDir, Workspace parentWorkspace, Long parentWorkspaceId, AgentPermissionMode accessMode) {
        return buildWithWorkDir(workDir, parentWorkspace, parentWorkspaceId, accessMode, List.of("read_file"));
    }

    private WorkspaceSpec buildWithWorkDir(String workDir, Workspace parentWorkspace, Long parentWorkspaceId,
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
                .agents(List.of(member)).build(), toolExecution, workDir, "1234", workDir, List.of());
        lastRequest = request;
        assertEquals(accessMode, AgentPermissionMode.from(request.runtimeParametersOrDefault().getAttributes()));
        return request.getWorkspaceSpec();
    }
}
