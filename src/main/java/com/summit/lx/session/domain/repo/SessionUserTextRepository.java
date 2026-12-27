package com.summit.lx.session.domain.repo;

import java.util.List;

/**
 * 纯用户消息检索投影仓储：只暴露检索读路径，写入与删除随 {@link MessageRepository} 同事务同步。
 */
public interface SessionUserTextRepository {

    /**
     * 按规整后的 LIKE 模式查找命中的用户消息（按消息 ID 倒序 = 最新命中在前）。
     *
     * @param likePattern 已小写化并转义通配符的 LIKE 模式
     * @param limit       最多返回的消息命中行数
     */
    List<UserMessageMatch> searchMatches(String likePattern, int limit);

    /** 单条用户消息检索命中。 */
    record UserMessageMatch(long sessionId, long messageId) {
    }
}
