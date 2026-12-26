package com.summit.lx.session.application.event;

import java.util.List;

/**
 * 会话附属数据已被清理事件：供上游工作流层撤销会话级内存凭证与计数（如外部 ACP 回调 MCP 令牌），
 * 保持 {@code session} 模块不反向依赖 {@code workflow} 模块。
 */
public record SessionsPurgedEvent(List<Long> sessionIds) {
    public SessionsPurgedEvent {
        sessionIds = sessionIds == null ? List.of() : List.copyOf(sessionIds);
    }
}
