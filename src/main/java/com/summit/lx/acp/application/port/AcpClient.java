package com.summit.lx.acp.application.port;

import com.summit.lx.acp.domain.AcpPeer;

import java.util.List;

/**
 * 标准 ACP（JSON-RPC over stdio）出站客户端端口：
 * LingXi 作为 ACP Client 拉起外部编码 Agent 子进程（如 Gemini CLI / Antigravity / Claude Code / Codex），
 * 按会话复用子进程并驱动 {@code initialize → session/new → session/prompt}，同时桥接权限审批。
 */
public interface AcpClient {

    /** 单轮远端执行的默认空闲超时时长（连续无任何流式更新且非审批等待时触发中断）。 */
    long STREAM_TIMEOUT_MILLIS = 600_000L;

    /** 外部工具调用的四态归一口径：应用层不再解析 ACP 状态字符串。 */
    enum ToolCallPhase {
        STARTED,
        COMPLETED,
        FAILED,
        CANCELLED
    }

    /**
     * 外部工具调用更新快照。
     *
     * @param toolCallId    下游原始 id（解析层保证非空）
     * @param name          下游程序名，可空
     * @param title         下游标题，可空
     * @param kind          下游分类码，可空
     * @param phase         业务归一后的阶段
     * @param rawInputJson  参数 JSON 文本，可空
     * @param rawOutputText 输出文本摘要（已截断），可空
     */
    record ToolCallUpdate(
            String toolCallId,
            String name,
            String title,
            String kind,
            ToolCallPhase phase,
            String rawInputJson,
            String rawOutputText
    ) {
    }

    /** 单轮外部 ACP 流式更新回调（均在 SDK 回调线程触发，实现方自行保证线程安全）。 */
    interface SessionUpdateListener {
        SessionUpdateListener NOOP = new SessionUpdateListener() {
        };

        default void onTextChunk(String text) {
        }

        default void onThoughtChunk(String thought) {
        }

        /** 外部代理开始执行某个工具调用（或首帧即终态补齐开始信号）时回调。 */
        default void onToolCall(ToolCallUpdate update) {
        }

        /** 外部代理某个工具调用到达终态（完成/失败/取消）时回调。 */
        default void onToolCallCompleted(ToolCallUpdate update) {
        }

        /** 外部代理触发 ASK_USER 权限审批、开始挂起等待用户决策时回调。 */
        default void onApprovalWaiting() {
        }

        /** 外部代理权限审批结束（批准/拒绝/取消/超时）退出等待态时回调。 */
        default void onApprovalResumed() {
        }
    }

    /** 随提示发送给外部 ACP Agent 的图片负载（标准 ACP ImageContent）。 */
    record PromptImage(
            String data,
            String mimeType,
            String uri
    ) {
        public PromptImage(String data, String mimeType) {
            this(data, mimeType, null);
        }
    }

    /** 一次出站标准 ACP 委派或直连命令。 */
    record PromptCommand(
            Long rootSessionId,
            Long sessionId,
            Long executionId,
            Long turnId,
            AcpPeer peer,
            String cwd,
            String promptText,
            List<PromptImage> images,
            SessionUpdateListener listener
    ) {
        public PromptCommand {
            images = images == null ? List.of() : List.copyOf(images);
            listener = listener == null ? SessionUpdateListener.NOOP : listener;
        }

        public PromptCommand(Long rootSessionId, Long sessionId, Long executionId, Long turnId,
                             AcpPeer peer, String cwd, String promptText,
                             SessionUpdateListener listener) {
            this(rootSessionId, sessionId, executionId, turnId, peer, cwd, promptText, List.of(), listener);
        }

        public PromptCommand(Long rootSessionId, Long executionId, Long turnId,
                             AcpPeer peer, String cwd, String promptText) {
            this(rootSessionId, rootSessionId, executionId, turnId, peer, cwd, promptText, List.of(), SessionUpdateListener.NOOP);
        }

        /** 返回审批卡片与执行归属会话（异步子代理为子会话，根会话直连与同步调用归属根会话）。 */
        public Long effectiveSessionId() {
            return sessionId != null ? sessionId : rootSessionId;
        }
    }

    /** 一次远端轮次执行汇总结果。 */
    record PromptOutcome(
            String remoteSessionId,
            String stopReason,
            String output,
            String thought,
            String errorMessage,
            int interactionCount
    ) {
        public PromptOutcome(String remoteSessionId, String stopReason, String output,
                             String errorMessage, int interactionCount) {
            this(remoteSessionId, stopReason, output, null, errorMessage, interactionCount);
        }

        public boolean isSuccess() {
            return !"error".equalsIgnoreCase(stopReason) && !"cancelled".equalsIgnoreCase(stopReason);
        }

        public boolean isCancelled() {
            return "cancelled".equalsIgnoreCase(stopReason);
        }
    }

    /** 外部 ACP Agent 声明的单个可选模型项（来源于 {@code session/new} 的 {@code configOptions}）。 */
    record ModelOption(
            String value,
            String name,
            String description
    ) {
    }

    /** 手动测试连接（stdio 拉起 + ACP initialize 握手 + 可选模型探测）结果。 */
    record ProbeResult(
            boolean ok,
            Integer protocolVersion,
            String agentName,
            String agentVersion,
            String currentModel,
            List<ModelOption> availableModels,
            Boolean supportsImage,
            String errorMessage
    ) {
        public ProbeResult {
            availableModels = availableModels == null ? List.of() : List.copyOf(availableModels);
        }

        public static ProbeResult success(Integer protocolVersion, String agentName, String agentVersion) {
            return new ProbeResult(true, protocolVersion, agentName, agentVersion, null, List.of(), null, null);
        }

        public static ProbeResult success(Integer protocolVersion, String agentName, String agentVersion,
                                          String currentModel, List<ModelOption> availableModels,
                                          Boolean supportsImage) {
            return new ProbeResult(true, protocolVersion, agentName, agentVersion,
                    currentModel, availableModels, supportsImage, null);
        }

        public static ProbeResult failure(String errorMessage) {
            return new ProbeResult(false, null, null, null, null, List.of(), null, errorMessage);
        }
    }

    /**
     * 向已配置的外部标准 ACP Agent 发起一轮提示：
     * 同一 {@code (rootSessionId, peerKey)} 自动复用常驻子进程与远端 {@code sessionId}。
     */
    PromptOutcome prompt(PromptCommand command);

    /** 一次性探活：拉起子进程完成标准 ACP {@code initialize} 握手后立即优雅关闭。 */
    ProbeResult probe(AcpPeer peer);

    /** 中断某主会话下正在运行的外部 ACP 轮次（发送 {@code session/cancel} 并唤醒挂起审批）。 */
    void cancelSession(long rootSessionId);

    /** 中断某主会话下指定 peerKey 正在运行的外部 ACP 轮次（单子代理终止用）。 */
    default void cancelPeerSession(long rootSessionId, String peerKey) {
        cancelSession(rootSessionId);
    }

    /** 配置变更/停用/删除时关闭对应 peerKey 的所有复用子进程。 */
    void closePeerSessions(String peerKey);
}
