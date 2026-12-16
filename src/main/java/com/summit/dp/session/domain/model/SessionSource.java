package com.summit.dp.session.domain.model;

/**
 * 会话创建来源枚举：区分普通交互会话、定时任务自动派生的审计会话与侧栏聊天会话。
 */
public enum SessionSource {
    /** 用户在界面或常规入口发起的交互会话。 */
    USER,
    /** 定时任务每次触发自动创建的独立审计会话。 */
    SCHEDULED,
    /**
     * 侧栏聊天会话：以某个会话（根或子）的已提交上下文为基架、独立执行的旁路对话。
     *
     * <p>三条判据都靠它：不进主会话列表、不参与置顶、不能再开侧栏（限一层）。
     * 与 {@code SCHEDULED} 同性质 —— 都是「创建来源决定可见性」，所以复用 {@code session.source}，
     * 不另立 kind 列。</p>
     */
    SIDE,
    /**
     * 工作流节点子会话：依附所属会话的会话树（{@code root_session_id = 所属会话}），
     * 复用单根事件通道与级联删除，但在团队委派复用键与常规子代理列表中按此标识收敛隔离。
     */
    WORKFLOW_NODE;

    /** 宽松解析：空值或未知值回落为 {@link #USER}，兼容历史数据。 */
    public static SessionSource from(String raw) {
        if (raw == null || raw.isBlank()) {
            return USER;
        }
        String normalized = raw.trim().toUpperCase();
        for (SessionSource value : values()) {
            if (value.name().equals(normalized)) {
                return value;
            }
        }
        return USER;
    }
}
