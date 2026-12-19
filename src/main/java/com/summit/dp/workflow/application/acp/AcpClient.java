package com.summit.dp.workflow.application.acp;

import com.summit.dp.acp.domain.AcpPeer;

import java.util.function.Consumer;

/**
 * ACP 出站客户端端口：由 LingXi 主动连接已登记的外部 ACP Agent 并驱动会话、消费 SSE、转发交互决策。
 */
public interface AcpClient {

    /** 远端流式事件轻量视图（屏蔽底层 SSE 传输细节）。 */
    record RemoteEvent(
            String type,
            String text,
            String toolName,
            String status,
            String interactionId,
            String title,
            String stopReason,
            String errorMessage
    ) {
    }

    /** 一次远端轮次执行汇总结果。 */
    record PromptOutcome(
            String remoteSessionId,
            String stopReason,
            String output,
            String errorMessage,
            int interactionCount
    ) {
        public boolean isSuccess() {
            return !"error".equalsIgnoreCase(stopReason) && !"cancelled".equalsIgnoreCase(stopReason);
        }
    }

    /** 在远端 ACP 节点创建会话并返回远端 sessionId。 */
    String createSession(AcpPeer peer, String cwd, String name);

    /**
     * 向远端会话发起一轮提示并消费 SSE 事件直至 {@code turn_completed} 或超时。
     *
     * @param peer            已登记且在线的外部节点
     * @param remoteSessionId 远端会话标识
     * @param promptText      委派任务全文
     * @param onEvent         可选事件回调（用于进度透传或审批感知）
     */
    PromptOutcome promptAndStream(AcpPeer peer,
                                  String remoteSessionId,
                                  String promptText,
                                  Consumer<RemoteEvent> onEvent);

    /** 向远端会话回传人工交互/权限审批结果。 */
    void respondInteraction(AcpPeer peer, String remoteSessionId, String interactionId, String action, String text);

    /** 中断远端会话正在执行的轮次。 */
    void cancelSession(AcpPeer peer, String remoteSessionId);
}
