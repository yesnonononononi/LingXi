package com.summit.dp.workspace.application.port;

/**
 * 删除工作空间时会话侧的级联清理端口（端口反转）。
 *
 * <p><b>为什么需要这个端口</b>：删工作空间必须先把该工作空间下的会话删干净，否则会话行会留下
 * 指向已删工作空间的 {@code workspace_id}，变成侧栏里删不掉也打不开的孤儿。但这条判定不能
 * 让 workspace 模块直接依赖 session 模块的应用服务 —— {@code SessionServiceImpl} 已经依赖
 * {@link com.summit.dp.workspace.application.service.WorkspaceService}，反向依赖会形成
 * Spring 构造器循环依赖。因此：<b>判据留在 workspace</b>（删工作空间前必须级联删会话），
 * <b>实现放在 session 侧</b>，口径完全复用 {@code SessionAggregateService#deleteById}
 * （整树解析 → 执行闸门 → 一个会话一个短事务删 → 发事件让各模块清文件）。</p>
 */
public interface WorkspaceSessionPurgePort {

    /**
     * 级联删除该工作空间下的全部会话（含子会话与挂在会话上的侧栏会话）。
     *
     * <p><b>先在动手之前做完闸门校验</b>：该工作空间下任一执行还没走完（{@code CREATED} /
     * {@code RUNNING} / {@code SUSPENDED} 挂起待审批）时整批拒绝，抛业务异常。这样不会出现
     * 「工作空间删了、一半会话还留着」的中间态 —— 拒绝发生在任何一行被删之前。</p>
     *
     * @param workspaceId 工作空间 id
     * @return 被清掉的根会话数量（子会话与侧栏会话随树带走，不计入）
     * @throws com.summit.dp.shared.exception.ClientException 该工作空间下仍有执行没走完
     */
    int purgeByWorkspace(Long workspaceId);
}
