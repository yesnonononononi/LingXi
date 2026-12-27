package com.summit.lx.shared.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 会话内用户消息历史游标分页视图（按时间倒序：最新提问在前）。
 */
@Data
@Builder
public class SessionUserMessagePageVO {
    private List<SessionUserMessageItemVO> records;
    /** 下一页游标（本页最老一条用户消息的 messageId；无更多时为 null）。 */
    private String nextCursor;
    private boolean hasMore;
    /** 本会话用户消息总条数。 */
    private long total;
}
