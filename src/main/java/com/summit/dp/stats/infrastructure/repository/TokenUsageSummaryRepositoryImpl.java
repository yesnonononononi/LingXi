package com.summit.dp.stats.infrastructure.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.ddd.infrastructure.repository.AbstractRepository;
import com.summit.dp.stats.domain.model.TokenUsageSummary;
import com.summit.dp.stats.domain.repository.TokenUsageSummaryRepository;
import com.summit.dp.stats.infrastructure.persistence.json.TokenUsageSnapshotCodec;
import com.summit.dp.stats.infrastructure.persistence.mapper.TokenUsageSummaryMapper;
import com.summit.dp.stats.infrastructure.persistence.po.TokenUsageSummaryPO;
import org.springframework.stereotype.Repository;

/** 单行快照仓储：JSON 编解码与乐观锁版本推进都在这一层。 */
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
     * 读单行快照。
     *
     * <p>用 {@code selectById} 而不是条件查询：主键固定为 1，多一层条件只是多一条要维护的口径。</p>
     */
    @Override
    public TokenUsageSummary findSingleton() {
        TokenUsageSummaryPO po = mapper.selectById(TokenUsageSummary.SINGLETON_ID);
        return po == null ? TokenUsageSummary.empty(null) : toModel(po);
    }

    /**
     * 写单行快照。
     *
     * <p><b>版本号在这里加一</b>：{@code updateById} 不做条件更新，所以并发的两次结算
     * 「后写覆盖先写」—— 但两次都是「库内账本的完整结果」，覆盖掉的只是同一次对账的重复计算，
     * 不会丢账（权威在账本，下一次对账还会读出差异）。真要严格串行由调用方的锁负责，
     * 这里不重复加锁。</p>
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

    @Override
    protected TokenUsageSummaryPO toPO(TokenUsageSummary entity) {
        return TokenUsageSummaryPO.builder()
                .id(entity.getId() == null ? TokenUsageSummary.SINGLETON_ID : entity.getId())
                .version(entity.getVersion())
                .payload(TokenUsageSnapshotCodec.encode(entity.getSnapshot()))
                .refreshedAt(entity.getRefreshedAt())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    @Override
    protected TokenUsageSummary toModel(TokenUsageSummaryPO po) {
        return TokenUsageSummary.restore(po.getId(), po.getVersion(),
                TokenUsageSnapshotCodec.decode(po.getPayload()),
                po.getRefreshedAt(), po.getCreateTime(), po.getUpdateTime());
    }
}
