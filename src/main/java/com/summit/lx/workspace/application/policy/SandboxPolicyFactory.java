package com.summit.lx.workspace.application.policy;

import com.summit.lx.shared.local.LocalInstance;
import com.summit.sandbox.windows.WindowsWorkspaceSpec;

import java.util.Map;

/** 构造 Windows 沙箱工作区规格。 */
public final class SandboxPolicyFactory {
    private final Map<String, String> environment;

    public SandboxPolicyFactory(Map<String, String> environment) {
        this.environment = Map.copyOf(environment);
    }

    /**
     * 构造工作区规格：权限档位不参与沙箱构造，访问边界由框架的 {@code WorkspaceOptions}
     * 随请求下发，宿主只负责可执行目录与运行环境。
     */
    public WindowsWorkspaceSpec build(String workDir) {
        return new WindowsWorkspaceSpec(workDir, LocalInstance.ID, environment);
    }
}
