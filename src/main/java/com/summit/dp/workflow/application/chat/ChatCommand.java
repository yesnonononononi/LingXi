package com.summit.dp.workflow.application.chat;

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
        boolean requirePlan,
        List<String> draftImageIds,
        List<String> imageUrl
) {

}
