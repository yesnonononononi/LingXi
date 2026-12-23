package com.summit.lx.stats.infrastructure.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.ddd.infrastructure.repository.AbstractRepository;
import com.summit.lx.stats.domain.model.TokenUsageSummary;
import com.summit.lx.stats.domain.repository.TokenUsageSummaryRepository;
import com.summit.lx.stats.infrastructure.persistence.mapper.TokenUsageSummaryMapper;
import com.summit.lx.stats.infrastructure.persistence.po.TokenUsageSummaryPO;
import org.springframework.stereotype.Repository;

import java.time.Instant;

/** 单行结算状态仓储：版本推进与列映射都在这一层。 */
@Repository
public class TokenUsageSummaryRepositoryImpl
        extends AbstractRepository<TokenUsageSummary, TokenUsageSummaryPO, Long>
        implements TokenUsageSummaryRepository {

    private final TokenUsageSummaryMapper mapper;

    public TokenUsageSummaryRepositoryImpl(TokenUsageSummaryMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    protected BaseMapper<TokenUsageSummaryPO> mapper() {
        return mapper;
    }

    /**
     * 读单行结算状态。
     *
     * <p>用 {@code selectById} 而不是条件查询：主键固定为 1，多一层条件只是多一条要维护的口径。</p>
     */
    @Override
    public TokenUsageSummary findSingleton() {
        TokenUsageSummaryPO po = mapper.selectById(TokenUsageSummary.SINGLETON_ID);
        return po == null ? TokenUsageSummary.empty() : toModel(po);
    }

    /**
     * 写单行结算状态。
     *
     * <p><b>版本号在这里加一</b>：{@code updateById} 不做条件更新，所以并发的两次结算
     * 「后写覆盖先写」—— 覆盖掉的只是同一次对账的重复结果，不会丢账（权威在账本，
     * 下一次对账还会读出差异）。真要严格串行由调用方的锁负责，这里不重复加锁。</p>
     */
    @Override
    public void saveSingleton(TokenUsageSummary summary) {
        if (summary == null) {
            return;
        }
        TokenUsageSummaryPO po = toPO(summary);
        po.setVersion(summary.getVersion() == null ? 1L : summary.getVersion() + 1L);
        if (mapper.updateById(po) == 0) {
            mapper.insert(po);
        }
    }

    /**
     * 记一次账本清空：置清空水位并清掉提醒水位。
     *
     * <p>「清掉提醒水位」是写 {@code NULL}，{@code updateById} 的 NOT_NULL 策略写不进去，
     * 所以走专用语句；那一行还没落库时（从未结算过）才补插一行。</p>
     */
    @Override
    public void recordCleared(Instant clearedAt) {
        if (mapper.markCleared(TokenUsageSummary.SINGLETON_ID, clearedAt) > 0) {
            return;
        }
        TokenUsageSummary summary = TokenUsageSummary.empty();
        summary.recordCleared(clearedAt);
        saveSingleton(summary);
    }

    @Override
    protected TokenUsageSummaryPO toPO(TokenUsageSummary entity) {
        return TokenUsageSummaryPO.builder()
                .id(entity.getId() == null ? TokenUsageSummary.SINGLETON_ID : entity.getId())
                .version(entity.getVersion())
                .refreshedAt(entity.getRefreshedAt())
                .lastAlertDay(entity.getLastAlertDay())
                .lastAlertThreshold(entity.getLastAlertThreshold())
                .clearedAt(entity.getClearedAt())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    @Override
    protected TokenUsageSummary toModel(TokenUsageSummaryPO po) {
        return TokenUsageSummary.builder()
                .id(po.getId())
                .version(po.getVersion())
                .refreshedAt(po.getRefreshedAt())
                .lastAlertDay(po.getLastAlertDay())
                .lastAlertThreshold(po.getLastAlertThreshold())
                .clearedAt(po.getClearedAt())
                .createTime(po.getCreateTime())
                .updateTime(po.getUpdateTime())
                .build();
    }
}
