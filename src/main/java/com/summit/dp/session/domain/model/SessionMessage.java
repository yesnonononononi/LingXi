package com.summit.dp.session.domain.model;


import lombok.Builder;
import lombok.Getter;

import java.time.Instant;
import java.util.List;

@Builder
@Getter
public class SessionMessage {
    /** 单条用户消息的图片上限，所有入口和界面均以此为准。 */
    public static final int MAX_IMAGE_COUNT = 9;
    public static final int MAX_SUPPLEMENT_LENGTH = 20000;

    private final Long id;

    /** 框架响应身份只挂 AI 行，幂等判定以整轮为单位。 */
    private final String responseId;

    /** 补充请求的重试身份，与模型响应身份分开，普通提问为空。 */
    private final String resumeRequestId;

    private final Long sessionId;
    /**
     * 这条消息所属的**业务轮次** ID（关联 {@code chat_turn.id}）。
     *
     * <p>它是「回答分组」与「元信息归属」的唯一键：前端按它把 USER / AI / TOOL / ERROR
     * 归到同一轮，并把轮次信息挂到组上。{@code null} 表示归属未知 —— 只出现在本次改造
     * 之前落库的旧数据上（或该执行没有对应轮次行），展示层据此降级，
     * **不按消息位置或时间戳猜测**。</p>
     *
     * <p><b>业务侧只有这一个归属概念</b>：框架执行 ID 仅存在于
     * {@code chat_turn.execution_id}（接收框架生命周期信号）与 {@code tool_call.execution_id}
     * （定位工具调用）这两个「与框架交互」的边界上，不进入消息归属。</p>
     */
    private final Long turnId;
    private final SessionMessageType type;
    private String text;
    /** 用户消息随附的文件元数据清单（非空时表示结构化附件，与正文的模型指令解耦）。 */
    @Builder.Default
    private final List<MessageAttachment> attachments = List.of();
    /**
     * 用户消息的结构化输入 Schema（代码行评论 / 图片截取评论）。
     *
     * <p>空列表表示纯文本消息（包括所有旧数据）：展示层据此降级走纯文本反解。</p>
     */
    @Builder.Default
    private final List<ChatInputSchema> inputSchemas = List.of();
    private final Instant createTime;

}
