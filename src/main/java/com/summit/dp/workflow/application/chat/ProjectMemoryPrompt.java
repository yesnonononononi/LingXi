package com.summit.dp.workflow.application.chat;

import com.summit.core.agent.ToolSpec;
import com.summit.core.workspace.WorkspaceSpec;

/**
 * 只返回待构建的提示词，不读取或修改执行上下文。
 *
 * <p>签名刻意要求 {@link ToolSpec}：记忆规则要不要下发、下发哪一版，由本轮真实工具权限决定。
 * 早先另有一个 {@code load(workspace)} 单参方法，以 {@code default} 形式让旧行为继续可用，
 * 结果是任何漏传 {@code toolSpec} 的调用方都静默退回「能力全开」——与它要修的越权诱导是同一个形状。
 * 现在漏传是编译错误。</p>
 */
@FunctionalInterface
public interface ProjectMemoryPrompt {
    String load(WorkspaceSpec workspace, ToolSpec toolSpec);
}
