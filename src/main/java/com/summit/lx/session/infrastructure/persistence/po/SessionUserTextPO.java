package com.summit.lx.session.infrastructure.persistence.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 会话纯用户消息检索投影行：每条根会话纯用户提问占一行，只追加不修改。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("session_user_text")
public class SessionUserTextPO {

    /** 对应 {@code session_message.id}（应用层雪花主键）。 */
    @TableId(type = IdType.INPUT)
    private Long messageId;

    /** 所属根会话 ID。 */
    private Long sessionId;

    /** 所属业务轮次 ID（用于重发回滚按轮精准清理；历史孤儿行为 null）。 */
    private Long turnId;

    /** 已剥离 JSON/图片、转小写并截断的纯文本（VARCHAR(2048) 行内存储）。 */
    private String plainText;
}
