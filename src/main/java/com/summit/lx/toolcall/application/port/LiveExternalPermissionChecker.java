package com.summit.lx.toolcall.application.port;

/**
 * 实时外部 ACP 审批挂起查询端口：避免 {@code toolcall} 模块反向依赖 {@code workflow} / {@code acp}。
 *
 * <p>当外部 ACP 子进程在主会话活跃执行期间发起 {@code session/request_permission} 时，
 * 对应的 {@code ToolCall} 卡片虽然处于主执行 {@code ACTIVE} 窗口内，仍允许用户点击批准或拒绝。</p>
 */
public interface LiveExternalPermissionChecker {

    /** 该 toolCallId 当前是否正对应一条在途等待人工审批的外部 ACP 权限请求。 */
    boolean isPending(String toolCallId);
}
