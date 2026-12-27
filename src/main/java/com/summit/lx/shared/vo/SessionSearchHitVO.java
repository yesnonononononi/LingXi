package com.summit.lx.shared.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 侧栏会话搜索命中视图。
 *
 * <p>{@code matchType} 标识该条结果的最高命中优先级（{@code TITLE} &gt; {@code MESSAGE}）；
 * {@code matchedMessageIds} 按时间倒序（最新命中在前）携带该会话内命中的用户消息 ID（字符串形态防精度丢失），
 * 仅标题命中时为空列表。</p>
 */
@Data
@Builder
public class SessionSearchHitVO {
    /** 命中优先级：标题命中。 */
    public static final String MATCH_TITLE = "TITLE";
    /** 命中优先级：纯用户消息命中。 */
    public static final String MATCH_MESSAGE = "MESSAGE";

    private SessionVO session;
    private String matchType;
    private List<String> matchedMessageIds;
}
