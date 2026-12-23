package com.summit.lx.stats.infrastructure.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.ddd.infrastructure.repository.AbstractRepository;
import com.summit.lx.stats.domain.model.TokenUsageLedger;
import com.summit.lx.stats.domain.repository.TokenUsageLedgerRepository;
import com.summit.lx.stats.infrastructure.persistence.convert.TokenUsageLedgerConverter;
import com.summit.lx.stats.infrastructure.persistence.mapper.TokenUsageLedgerMapper;
import com.summit.lx.stats.infrastructure.persistence.po.TokenUsageLedgerPO;
import org.springframework.stereotype.Repository;

import java.util.List;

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
     * 不需要先 select 一次。两个并发结算不会撞车 —— 结算侧由单实例串行化，这里不再叠一层锁。</p>
     */
    @Override
    public void upsert(TokenUsageLedger ledger) {
        if (ledger == null || ledger.turnId() == null) {
            return;
        }
        TokenUsageLedgerPO po = TokenUsageLedgerConverter.toPO(ledger);
        if (mapper.updateById(po) == 0) {
            mapper.insert(po);
        }
    }

    @Override
    public List<TokenUsageLedger> findRows(boolean includeAutomation) {
        List<TokenUsageLedgerPO> rows = includeAutomation ? mapper.findAllRows() : mapper.findManualRows();
        return rows.stream().map(TokenUsageLedgerConverter::toModel).toList();
    }

    @Override
    public int clearAll() {
        return mapper.deleteAllRows();
    }

    @Override
    protected TokenUsageLedgerPO toPO(TokenUsageLedger entity) {
        return TokenUsageLedgerConverter.toPO(entity);
    }

    @Override
    protected TokenUsageLedger toModel(TokenUsageLedgerPO po) {
        return TokenUsageLedgerConverter.toModel(po);
    }
}
