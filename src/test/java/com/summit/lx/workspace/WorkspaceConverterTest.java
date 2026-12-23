package com.summit.lx.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.workspace.WorkspaceSpec;
import com.summit.lx.shared.local.LocalInstance;
import com.summit.lx.shared.model.WorkspaceType;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.workflow.infrastructure.config.JsonConfig;
import com.summit.lx.workspace.application.convert.WorkspaceConverter;
import com.summit.lx.workspace.application.policy.SandboxPolicyFactory;
import com.summit.lx.workspace.domain.model.Workspace;
import com.summit.sandbox.windows.WindowsWorkspaceProvider;
import com.summit.sandbox.windows.WindowsWorkspaceSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

class WorkspaceConverterTest {
    @TempDir Path temporary;
    private WorkspaceConverter converter() {
        return new WorkspaceConverter(mock(SettingsProvider.class), new SandboxPolicyFactory(Map.of("LANG", "C.UTF-8")));
    }
    @Test void sandboxSpecCarriesProviderScopeAndHostEnvironment() {
        Workspace project = new Workspace(1L, "project", temporary.toString());
        WindowsWorkspaceSpec spec = (WindowsWorkspaceSpec) converter().toSpec(project, WorkspaceType.SAND_BOX);
        assertEquals(WindowsWorkspaceProvider.TYPE, spec.provider());
        assertEquals(LocalInstance.ID, spec.scope());
        assertEquals(temporary.toString(), spec.workDir());
        assertEquals(Map.of("LANG", "C.UTF-8"), spec.environment());
    }
    @Test void projectOutsideModeBuildsSandboxSpec() {
        WindowsWorkspaceSpec spec = (WindowsWorkspaceSpec) converter().toSpec(new Workspace(1L,"project",temporary.toString()),
                WorkspaceType.SAND_BOX);
        assertEquals(temporary.toString(), spec.workDir());
    }
    @Test void localAndSandboxModesUseNativeHostPaths() {
        WorkspaceSpec local = converter().toSpec(new Workspace(1L,"project",temporary.toString()), WorkspaceType.LOCAL);
        assertEquals("local", local.provider());
        assertEquals(temporary.toString(), local.workDir());
        assertEquals(temporary.toString(), converter().toSpec(new Workspace(2L,"native",temporary.toString()),
                WorkspaceType.SAND_BOX).workDir());
    }
    @Test void businessSnapshotMapperRestoresWindowsSandboxPolicyAndItsReadOnlyFlag() throws Exception {
        ObjectMapper mapper = new JsonConfig().objectMapper();
        WorkspaceSpec spec = converter().toSpec(new Workspace(1L,"project",temporary.toString()),
                WorkspaceType.SAND_BOX);
        String json = mapper.writerFor(WorkspaceSpec.class).writeValueAsString(spec);
        assertEquals(spec, mapper.readValue(json, WorkspaceSpec.class));
    }

    @Test void projectPathIsNormalized() {
        Path project = temporary.resolve("项目 workspace");
        Workspace workspace = new Workspace(1L, "project", project.resolve("nested/..").toString());
        WindowsWorkspaceSpec spec = (WindowsWorkspaceSpec) converter().toSpec(workspace, WorkspaceType.SAND_BOX);
        assertEquals(project.toString(), spec.workDir());
    }
}
