package com.summit.dp.session.infrastructure.persistence.po;

import lombok.Data;

/**
 * 会话消息条数的查询投影（非表映射）。
 *
 * <p>分组查询的列名由 H2 按大写回传，映射交给 MyBatis 的自动映射做大小写无关匹配 ——
 * 换成 {@code selectMaps} 拿列名当键就会变成静默丢行。</p>
 */
@Data
public class SessionMessageCountPO {

    /** 会话 id。 */
    private Long sessionId;
    /** 该会话的消息行数。 */
    private Long messageCount;
}
