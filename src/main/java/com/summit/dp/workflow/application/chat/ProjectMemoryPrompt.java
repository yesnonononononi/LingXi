package com.summit.dp.workflow.application.chat;

import com.summit.core.agent.ToolSpec;
import com.summit.core.workspace.WorkspaceSpec;

/** 只返回待构建的提示词，不读取或修改执行上下文。 */
@FunctionalInterface
public interface ProjectMemoryPrompt {
    String load(WorkspaceSpec workspace);

    /** 按本轮静态工具清单裁剪记忆规则段：只读代理不注入写 wiki 指令，无记忆工具时不注入。 */
    default String load(WorkspaceSpec workspace, ToolSpec toolSpec) {
        return load(workspace);
    }
}
