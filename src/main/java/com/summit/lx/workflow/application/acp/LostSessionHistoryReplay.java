package com.summit.lx.workflow.application.acp;

/**
 * 远端会话失效后的历史回放口。
 *
 * <p>远端 ACP 会话续不上时（对端不支持 {@code session/load}、远端已失效、子进程换了新进程），
 * 外部代理那边就是一张白纸。它拿不到本侧历史，只能由本侧把历史压成一段前缀补进首轮提示里 ——
 * 这就是本口子存在的理由。</p>
 *
 * <p>实现必须自己把「拿不到历史」这个事实告知用户：回放失败时调用方拿到的只是空摘要，
 * 静默地让用户对着一个不记得前文的代理继续对话，正是要根治的那个缺陷。</p>
 */
public interface LostSessionHistoryReplay {

    /** 默认实现：不读历史、不做摘要，直接回报「历史未能续接」。 */
    LostSessionHistoryReplay NONE = request -> ReplayResult.lost();

    /**
     * 取一次历史回放文本。
     *
     * <p>只有真正需要重建远端会话时才调用 —— 摘要是一次完整的模型调用，不该为每一轮预付。</p>
     *
     * @param request 本次重建的会话、节点与轮次归属
     * @return 摘要文本，或「历史未能续接」的结果
     */
    ReplayResult replay(ReplayRequest request);

    /**
     * 一次历史回放的定位信息。
     *
     * @param rootSessionId 根会话标识
     * @param ownerSessionId 会话归属（根会话直连为根会话，异步子代理为子会话）
     * @param peerKey       外部 ACP 节点标识
     * @param executionId   触发重建的这一轮执行标识；数字形（外部 ACP 执行行以数字为主键）
     * @param turnId        触发重建的这一轮轮次标识
     */
    record ReplayRequest(long rootSessionId, long ownerSessionId, String peerKey, Long executionId, Long turnId) {
    }

    /**
     * 回放结果。
     *
     * @param historySummary 可注入首轮的历史摘要；未能续接时为 {@code null}
     * @param historyLost    历史是否未能续接（用户必须被明确告知）
     */
    record ReplayResult(String historySummary, boolean historyLost) {

        public static ReplayResult of(String summary) {
            return new ReplayResult(summary, false);
        }

        public static ReplayResult lost() {
            return new ReplayResult(null, true);
        }
    }
}
