package com.summit.dp.stats.infrastructure.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.ddd.infrastructure.repository.AbstractRepository;
import com.summit.dp.stats.domain.model.TokenUsageLedger;
import com.summit.dp.stats.domain.repository.TokenUsageLedgerRepository;
import com.summit.dp.stats.infrastructure.persistence.mapper.TokenUsageLedgerMapper;
import com.summit.dp.stats.infrastructure.persistence.po.TokenUsageLedgerPO;
import org.springframework.stereotype.Repository;

/** 账本仓储：主键是轮次标识，写入一律「覆盖成当前值」。 */
@Repository
public class TokenUsageLedgerRepositoryImpl
        extends AbstractRepository<TokenUsageLedger, TokenUsageLedgerPO, Long>
        implements TokenUsageLedgerRepository {

    private final TokenUsageLedgerMapper mapper;

    public TokenUsageLedgerRepositoryImpl(TokenUsageLedgerMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    protected BaseMapper<TokenUsageLedgerPO> mapper() {
        return mapper;
    }

    /**
     * 覆盖写：先按主键更新，没命中再插入。
     *
     * <p>{@code updateById} 返回受影响行数是判断「有没有这一行」的最便宜方式，
     * 不需要先 select 一次。两个并发结算不会撞车 —— 结算侧由单实例串行化（见
     * {@code TokenUsageSnapshotService}），这里不再叠一层锁。</p>
     */
    @Override
    public void upsert(TokenUsageLedger ledger) {
        if (ledger == null || ledger.getTurnId() == null) {
            return;
        }
        TokenUsageLedgerPO po = toPO(ledger);
        if (mapper.updateById(po) == 0) {
            mapper.insert(po);
        }
    }

    @Override
    protected TokenUsageLedgerPO toPO(TokenUsageLedger entity) {
        return TokenUsageLedgerPO.builder()
                .turnId(entity.getTurnId())
                .sessionId(entity.getSessionId())
                .statDay(entity.getStatDay())
                .inputTokens(entity.getInputTokens())
                .outputTokens(entity.getOutputTokens())
                .totalTokens(entity.getTotalTokens())
                .cacheTokens(entity.getCacheTokens())
                .reasoningTokens(entity.getReasoningTokens())
                .taskMillis(entity.getTaskMillis())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    @Override
    protected TokenUsageLedger toModel(TokenUsageLedgerPO po) {
        return TokenUsageLedger.restore(po.getTurnId(), po.getSessionId(), po.getStatDay(),
                orZero(po.getInputTokens()), orZero(po.getOutputTokens()), orZero(po.getTotalTokens()),
                orZero(po.getCacheTokens()), orZero(po.getReasoningTokens()), po.getTaskMillis(),
                po.getCreateTime(), po.getUpdateTime());
    }

    private static long orZero(Long value) {
        return value == null ? 0L : value;
    }
}
