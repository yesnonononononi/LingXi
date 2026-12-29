package com.summit.lx.session.api.dto;

/**
 * 会话接口入参（字段语义同 {@code SessionCommand}）。
 *
 * <p>{@code agentId} 已移除：Agent 身份是会话自己的执行绑定，见 {@code executionBinding}。</p>
 *
 * <p>{@code teamId} 是「会话绑定的协作团队」：创建时可不传（非团队会话）；换绑走
 * {@code PUT /session/{id}/execution-binding}。新建会话不再携带团队。</p>
 *
 * @param id               会话 id（更新时必填）
 * @param name             会话名
 * @param cwd              会话绑定的规范化工作目录路径（工作树会话为工作树路径）
 * @param projectDir       会话逻辑归属的项目目录路径；可空，空时默认同 {@code cwd}
 * @param teamId           协作团队 id；创建时可空
 * @param executionBinding 创建期的执行绑定（单 Agent 与权限档位）；空表示用初始值
 */
public record SessionRequest(
        Long id,
        String name,
        String cwd,
        String projectDir,
        Long teamId,
        SessionExecutionBindingSpec executionBinding
) {
}
