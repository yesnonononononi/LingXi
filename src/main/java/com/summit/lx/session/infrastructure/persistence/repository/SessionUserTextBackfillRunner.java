package com.summit.lx.session.infrastructure.persistence.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.session.domain.model.UserMessageSearchText;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionUserTextMapper;
import com.summit.lx.session.infrastructure.persistence.po.SessionMessagePO;
import com.summit.lx.session.infrastructure.persistence.po.SessionPO;
import com.summit.lx.session.infrastructure.persistence.po.SessionUserTextPO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 存量历史库的纯用户消息检索投影一次性回填。
 *
 * <p>表已有数据时直接跳过（新消息均由仓储同事务实时写入）；表为空时按主键游标分批读取存量根会话
 * {@code USER} 消息并幂等写入，不一次性拉全表进内存。</p>
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
@RequiredArgsConstructor
public class SessionUserTextBackfillRunner implements ApplicationRunner {

    private static final int BATCH_SIZE = 500;

    private final SessionUserTextMapper userTextMapper;
    private final ObjectMapper objectMapper;

    @Override
    public void run(ApplicationArguments args) {
        backfillIfEmpty();
    }

    /** 表为空时分批回填历史纯用户消息；返回本次写入的投影条数。 */
    public int backfillIfEmpty() {
        if (userTextMapper.countAll() > 0) {
            return 0;
        }
        long afterId = 0L;
        int inserted = 0;
        while (true) {
            List<SessionMessagePO> batch = userTextMapper.selectBackfillBatch(
                    SessionPO.ROOT_SESSION_ID, afterId, BATCH_SIZE);
            if (batch.isEmpty()) {
                break;
            }
            List<SessionUserTextPO> rows = new ArrayList<>(batch.size());
            for (SessionMessagePO message : batch) {
                afterId = message.getId();
                String plain = UserMessageSearchText.extractFromPayload(objectMapper, message.getContent());
                if (plain == null) {
                    continue;
                }
                rows.add(SessionUserTextPO.builder()
                        .messageId(message.getId())
                        .sessionId(message.getSessionId())
                        .turnId(message.getTurnId())
                        .plainText(plain)
                        .build());
            }
            if (!rows.isEmpty()) {
                userTextMapper.upsertBatch(rows);
                inserted += rows.size();
            }
            if (batch.size() < BATCH_SIZE) {
                break;
            }
        }
        if (inserted > 0) {
            log.info("已完成存量纯用户消息检索投影回填: count={}", inserted);
        }
        return inserted;
    }
}
