package com.summit.lx.shared.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Builder;
import lombok.Data;
import lombok.Getter;

import java.time.Instant;
import java.util.List;

/**
 * 会话内完整用户消息历史列表的单条展示视图（保留原始大小写、时间与非文本载荷摘要）。
 */
@Data
@Builder
public class SessionUserMessageItemVO {
    @JsonSerialize(using = ToStringSerializer.class)
    private Long messageId;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long turnId;

    /** 用户提问原样正文（按展示上限截断，保留原始大小写；纯图/纯附件消息为空串）。 */
    private String text;

    /** 正文是否因超出预览长度而被截断。 */
    private boolean truncated;

    /** 该条消息携带的图片数量（含附件图与旧格式内联图）。 */
    private int imageCount;

    /** 该条消息携带的非图片文档/文本附件数量。 */
    private int attachmentCount;

    /** 附件展示名列表（最多前 3 个，便于无文字或带文档提问时呈现可读摘要）。 */
    private List<String> attachmentNames;

    /** 结构化输入 Schema 类型清单（如 code_review / image_review / skill）。 */
    private List<String> schemaKinds;

    /** 是否为挂起期间用户主动发送的补充要求。 */
    @JsonProperty("isSupplement")
    @Getter(onMethod_ = @JsonProperty("isSupplement"))
    private boolean isSupplement;

    private Instant createTime;
}
