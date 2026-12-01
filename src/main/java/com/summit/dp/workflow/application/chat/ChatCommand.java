package com.summit.dp.workflow.application.chat;

import com.summit.dp.turn.domain.model.SubmitMode;
import lombok.Builder;

import java.util.List;

/**
 * 聊天请求命令。归属概念已删除（HC-1），身份仅由会话本身承载。
 *
 * <p>{@code teamId} 已移除：团队是会话绑定（{@code session.team_id}）的属性，本轮编排按库中
 * 记录取值，请求不再携带、也无法覆盖。换绑走 {@code SessionService#bindTeam}。</p>
 *
 * <p><b>图片分两条通道</b>：{@code draftImageIds} 是本会话草稿目录里的图片标识（上传接口返回、
 * 发送时才读字节），{@code imageUrl} 是 Data URL / http 地址（粘贴与重发路径仍在用）。
 * 不再接收 multipart 文件：请求一结束 {@code MultipartFile} 就失效，字节必须在请求线程之外可读。</p>
 */
@Builder
public record ChatCommand(
        String input,
        Long sessionId,
        Long modelId,
        Long workspaceId,
        Long messageId,
        Long agentId,
        /* 本次发送意图；null 按普通提问处理。 */
        SubmitMode mode,
        List<String> draftImageIds,
        List<String> imageUrl,
        /**
         * 本次发送的幂等键：前端每轮发送生成一个，<b>重试复用同一个</b>。
         *
         * <p>受理成功但执行没跑起来时，前端重试必须能命中同一条已落库轮次，
         * 否则会写出第二条一模一样的用户消息。为空表示调用方不参与幂等（后端自建命令仍会补一个）。
         */
        String commandId
) {

    /**
     * 不带幂等键的构造：老调用点（测试、内部流程）沿用它，语义等价于「本次不参与判重」。
     *
     * <p>生产入口一律显式传 {@code commandId}，别在这里省事 —— 省了就等于放弃重试判重。</p>
     */
    public ChatCommand(String input, Long sessionId, Long modelId, Long workspaceId, Long messageId,
                       Long agentId, SubmitMode mode, List<String> draftImageIds, List<String> imageUrl) {
        this(input, sessionId, modelId, workspaceId, messageId, agentId, mode,
                draftImageIds, imageUrl, null);
    }

    /** 本次发送意图，永不为 {@code null}。 */
    public SubmitMode submitMode() {
        return mode == null ? SubmitMode.AUTO : mode;
    }
}
