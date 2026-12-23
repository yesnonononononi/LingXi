package com.summit.lx.toolcall.application.port;

import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 零依赖的在途外部 ACP 审批注册表：作为 {@link LiveExternalPermissionChecker} 的唯一实现，
 * 打破 {@code ExternalPermissionBroker -> ToolCallConverter -> ToolCallActionResolver -> LiveExternalPermissionChecker}
 * 的 Bean 循环依赖。
 */
@Component
public class LiveExternalPermissionRegistry implements LiveExternalPermissionChecker {

    private final Set<String> pendingIds = ConcurrentHashMap.newKeySet();

    public void register(String toolCallId) {
        if (toolCallId != null && !toolCallId.isBlank()) {
            pendingIds.add(toolCallId);
        }
    }

    public void unregister(String toolCallId) {
        if (toolCallId != null) {
            pendingIds.remove(toolCallId);
        }
    }

    @Override
    public boolean isPending(String toolCallId) {
        return toolCallId != null && pendingIds.contains(toolCallId);
    }
}
