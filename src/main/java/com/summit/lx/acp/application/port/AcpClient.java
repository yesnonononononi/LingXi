package com.summit.lx.acp.application.port;

import cn.hutool.crypto.digest.DigestUtil;
import com.summit.lx.acp.domain.AcpPeer;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 标准 ACP（JSON-RPC over stdio）出站客户端端口：
 * LingXi 作为 ACP Client 拉起外部编码 Agent 子进程（如 Gemini CLI / Antigravity / Claude Code / Codex），
 * 按会话复用子进程并驱动 {@code initialize → session/new → session/prompt}，同时桥接权限审批。
 */
public interface AcpClient {

    /** 单轮远端执行的默认空闲超时时长（连续无任何流式更新且非审批等待时触发中断）。 */
    long STREAM_TIMEOUT_MILLIS = 1_800_000L;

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

    /** 随 {@code session/new} 注入外部 ACP 代理的 HTTP MCP Server 声明。 */
    record McpServerSpec(
            String name,
            String url,
            Map<String, String> headers
    ) {
        public McpServerSpec {
            headers = headers == null ? Map.of() : Map.copyOf(headers);
        }
    }

    /**
     * 新建远端 ACP 会话时的引导配置：回调 MCP 列表与仅在新建远端会话首轮注入的系统前缀。
     *
     * <p>复用既有远端会话时不重复注入前缀；若复用的子进程意外退出并重建，会随新建会话重新注入。</p>
     */
    record SessionBootstrap(
            List<McpServerSpec> mcpServers,
            String initialSystemPrefix
    ) {
        public static final SessionBootstrap NONE = new SessionBootstrap(List.of(), null);

        public SessionBootstrap {
            mcpServers = mcpServers == null ? List.of() : List.copyOf(mcpServers);
        }

        public String mcpSignature() {
            if (mcpServers.isEmpty()) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            for (McpServerSpec server : mcpServers) {
                sb.append(server.name()).append('=').append(server.url());
                if (!server.headers().isEmpty()) {
                    StringBuilder headerBuf = new StringBuilder();
                    new TreeMap<>(server.headers()).forEach((k, v) ->
                            headerBuf.append(k).append(':').append(v).append('\n'));
                    sb.append('#').append(DigestUtil.sha256Hex(headerBuf.toString()));
                }
                sb.append(';');
            }
            return sb.toString();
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

    /** 远端会话在本次执行中的续接状态。 */
    enum SessionContinuity {
        /** 复用内存池中既有活跃连接与远端会话。 */
        REUSED,
        /** 进程重建后经 {@code session/resume} 或 {@code session/load} 恢复原远端会话。 */
        RESTORED,
        /** 首次建立远端会话（无历史指针）。 */
        CREATED,
        /** 曾有远端指针但对端不支持恢复或加载失败，已新建远端会话。 */
        REBUILT_LOST
    }

    /** 一次远端轮次执行汇总结果。 */
    record PromptOutcome(
            String remoteSessionId,
            String stopReason,
            String output,
            String thought,
            String errorMessage,
            int interactionCount,
            SessionContinuity continuity
    ) {
        public PromptOutcome(String remoteSessionId, String stopReason, String output,
                             String thought, String errorMessage, int interactionCount) {
            this(remoteSessionId, stopReason, output, thought, errorMessage, interactionCount, SessionContinuity.REUSED);
        }

        public PromptOutcome(String remoteSessionId, String stopReason, String output,
                             String errorMessage, int interactionCount) {
            this(remoteSessionId, stopReason, output, null, errorMessage, interactionCount, SessionContinuity.REUSED);
        }

        public boolean isSuccess() {
            return !"error".equalsIgnoreCase(stopReason) && !"cancelled".equalsIgnoreCase(stopReason);
        }

        public boolean isCancelled() {
            return "cancelled".equalsIgnoreCase(stopReason);
        }

        /** 曾有远端指针但未能续接、被迫新建远端会话。 */
        public boolean isRebuiltLost() {
            return continuity == SessionContinuity.REBUILT_LOST;
        }
    }

    /** 原生 ACP {@code session/fork} 命令：从源会话当前远端状态派生独立远端会话并绑定到目标会话。 */
    record ForkCommand(
            long sourceSessionId,
            long targetSessionId,
            AcpPeer peer,
            String cwd
    ) {
    }

    /** 原生 ACP {@code session/fork} 返回的新远端会话指针。 */
    record ForkOutcome(
            String remoteSessionId,
            String cwd
    ) {
    }

    /** 外部 ACP Agent 在 {@code initialize} 中声明的会话持久化与分叉能力。 */
    record RemoteSessionCapabilities(
            Boolean loadSession,
            Boolean resumeSession,
            Boolean forkSession
    ) {
        public static final RemoteSessionCapabilities UNKNOWN = new RemoteSessionCapabilities(null, null, null);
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
            Boolean supportsMcpHttp,
            RemoteSessionCapabilities sessionCapabilities,
            String errorMessage
    ) {
        public ProbeResult {
            availableModels = availableModels == null ? List.of() : List.copyOf(availableModels);
            sessionCapabilities = sessionCapabilities == null ? RemoteSessionCapabilities.UNKNOWN : sessionCapabilities;
        }

        public Boolean supportsLoadSession() {
            return sessionCapabilities.loadSession();
        }

        public Boolean supportsResumeSession() {
            return sessionCapabilities.resumeSession();
        }

        public Boolean supportsForkSession() {
            return sessionCapabilities.forkSession();
        }

        public static ProbeResult success(Integer protocolVersion, String agentName, String agentVersion) {
            return new ProbeResult(true, protocolVersion, agentName, agentVersion, null, List.of(),
                    null, null, RemoteSessionCapabilities.UNKNOWN, null);
        }

        public static ProbeResult success(Integer protocolVersion, String agentName, String agentVersion,
                                          String currentModel, List<ModelOption> availableModels,
                                          Boolean supportsImage, Boolean supportsMcpHttp) {
            return success(protocolVersion, agentName, agentVersion, currentModel, availableModels,
                    supportsImage, supportsMcpHttp, RemoteSessionCapabilities.UNKNOWN);
        }

        public static ProbeResult success(Integer protocolVersion, String agentName, String agentVersion,
                                          String currentModel, List<ModelOption> availableModels,
                                          Boolean supportsImage, Boolean supportsMcpHttp,
                                          RemoteSessionCapabilities sessionCapabilities) {
            return new ProbeResult(true, protocolVersion, agentName, agentVersion,
                    currentModel, availableModels, supportsImage, supportsMcpHttp, sessionCapabilities, null);
        }

        public static ProbeResult failure(String errorMessage) {
            return new ProbeResult(false, null, null, null, null, List.of(),
                    null, null, RemoteSessionCapabilities.UNKNOWN, errorMessage);
        }
    }

    /**
     * 向已配置的外部标准 ACP Agent 发起一轮提示：
     * 同一 {@code (rootSessionId, peerKey)} 自动复用常驻子进程与远端 {@code sessionId}。
     */
    PromptOutcome prompt(PromptCommand command);

    /** 带会话级 MCP 注入与首轮引导前缀的出站提示（供外部团队指挥者使用）。 */
    default PromptOutcome prompt(PromptCommand command, SessionBootstrap bootstrap) {
        return prompt(command);
    }

    /** 一次性探活：拉起子进程完成标准 ACP {@code initialize} 握手后立即优雅关闭。 */
    ProbeResult probe(AcpPeer peer);

    /**
     * 通过原生 ACP {@code session/fork} 从源会话当前远端状态分叉出独立远端会话，并写入目标会话指针。
     *
     * <p>源会话尚未建立远端指针时返回 {@code null}（无需调用远端）；对端不支持 {@code session/fork} 时抛业务异常。</p>
     */
    default ForkOutcome forkSession(ForkCommand command) {
        throw new UnsupportedOperationException("当前 ACP 客户端不支持原生会话分叉");
    }

    /** 中断某主会话下正在运行的外部 ACP 轮次（发送 {@code session/cancel} 并唤醒挂起审批）。 */
    void cancelSession(long rootSessionId);

    /** 中断某主会话下指定 peerKey 正在运行的外部 ACP 轮次。 */
    default void cancelPeerSession(long rootSessionId, String peerKey) {
        cancelSession(rootSessionId);
    }

    /** 精确中断指定外部子会话正在运行的轮次（不影响同 peerKey 的根会话或其他并行子会话）。 */
    default void cancelChildSession(long rootSessionId, long childSessionId, String peerKey) {
        cancelPeerSession(rootSessionId, peerKey);
    }

    /** 配置变更或停用时关闭对应 peerKey 的内存子进程与挂起审批，保留持久化远端会话指针。 */
    void closePeerSessions(String peerKey);

    /** 删除节点或废弃旧 peerKey 时关闭进程并清除对应 peerKey 的持久化远端会话指针。 */
    default void purgePeerSessions(String peerKey) {
        closePeerSessions(peerKey);
    }
}
