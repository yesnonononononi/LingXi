package com.summit.dp.session.application.command;

/**
 * 会话应用命令。
 *
 * <p>字段一律「null 表示本次不改」：应用层按 {@code if (command.getXxx() != null)} 逐字段
 * 驱动领域方法，未传的字段保持库中原值。因此只承载「会话名」这一项元数据；
 * 执行绑定（团队 / 单 Agent / 权限档位）要能表达「清空到 null」，走
 * {@code SessionService#updateExecutionBinding}。</p>
 */
public record SessionCommand(Long id, String name) {
}
