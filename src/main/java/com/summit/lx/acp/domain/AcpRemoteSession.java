package com.summit.lx.acp.domain;

/**
 * 外部 ACP 远端会话绑定：本机会话与它曾在外部代理侧拉起的远端 {@code sessionId} 的对应关系。
 *
 * <p>绑定的存在本身就是事实：这个会话曾经有过远端历史。进程内会话池是缓存，绑定才是
 * 可跨回收、跨重启的依据 —— 远端会话失效时据此走 session/load 或摘要降级，而不是静默新建。</p>
 *
 * @param ownerSessionId  会话归属（根会话直连为根会话 id，异步子代理为子会话 id）
 * @param peerKey         外部 ACP 节点标识
 * @param remoteSessionId 远端会话标识
 * @param cwd             创建该远端会话时的工作目录；session/load 必须与之一致
 */
public record AcpRemoteSession(Long ownerSessionId, String peerKey, String remoteSessionId, String cwd) {
}
