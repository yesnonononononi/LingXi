package com.summit.dp.workspace;

import com.summit.core.workspace.WorkspaceAccessMode;
import com.summit.dp.shared.local.LocalInstance;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workspace.application.policy.SandboxPolicyFactory;
import com.summit.sandbox.windows.WindowsWorkspaceSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SandboxPolicyFactoryTest {
    @TempDir Path temporary;

    @Test void sandboxSpecCarriesWorkDirAndLocalScope() {
        SandboxPolicyFactory factory = new SandboxPolicyFactory(Map.of());
        String project = temporary.resolve("project").toString();
        WindowsWorkspaceSpec spec = factory.build(project);
        assertEquals(project, spec.workDir());
        assertEquals(LocalInstance.ID, spec.scope());
    }

    @Test void reusingTheFactoryDoesNotLeakPreviousProjectPaths() {
        SandboxPolicyFactory factory = new SandboxPolicyFactory(Map.of());
        String first = temporary.resolve("first project").toString();
        String second = temporary.resolve("second project").toString();
        WindowsWorkspaceSpec firstSpec = factory.build(first);
        WindowsWorkspaceSpec secondSpec = factory.build(second);
        assertEquals(first, firstSpec.workDir());
        assertEquals(second, secondSpec.workDir());
        assertEquals(firstSpec, factory.build(first));
    }

    @Test void callerEnvironmentCannotChangeAnAlreadyCreatedPolicy() {
        Map<String, String> environment = new HashMap<>(Map.of("LANG", "C.UTF-8"));
        SandboxPolicyFactory factory = new SandboxPolicyFactory(environment);
        environment.put("NODE_OPTIONS", "--require=unexpected-preload.js");
        WindowsWorkspaceSpec spec = factory.build(temporary.toString());
        assertEquals(Map.of("LANG", "C.UTF-8"), spec.environment());
        assertThrows(UnsupportedOperationException.class, () -> spec.environment().put("LANG", "changed"));
    }

    @Test void permissionModeMapsToExpectedWorkspaceAccessMode() {
        assertEquals(WorkspaceAccessMode.READ_ONLY, AgentPermissionMode.READ_ONLY_REVIEW.toWorkspaceAccessMode());
        assertEquals(WorkspaceAccessMode.READ_WRITE, AgentPermissionMode.APPROVAL_REQUIRED.toWorkspaceAccessMode());
        assertEquals(WorkspaceAccessMode.READ_WRITE, AgentPermissionMode.DELEGATED_APPROVAL.toWorkspaceAccessMode());
        assertEquals(WorkspaceAccessMode.FULL_FILESYSTEM_ACCESS, AgentPermissionMode.FULL_ACCESS.toWorkspaceAccessMode());
    }
}
