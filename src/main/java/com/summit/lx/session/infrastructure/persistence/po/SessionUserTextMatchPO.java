package com.summit.lx.session.infrastructure.persistence.po;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 用户消息检索命中的窄投影：只取会话 ID 与消息 ID，避免回传整段正文。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SessionUserTextMatchPO {
    private Long sessionId;
    private Long messageId;
}
