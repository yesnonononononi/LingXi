package com.summit.dp.stats.infrastructure.repository;

import com.summit.dp.stats.domain.model.TokenUsageLedger;
import com.summit.dp.stats.domain.repository.TokenUsageReconcileRepository;
import com.summit.dp.stats.infrastructure.persistence.convert.TokenUsageLedgerConverter;
import com.summit.dp.stats.infrastructure.persistence.mapper.TurnUsageReconcileMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

/** 对账读口实现：SQL 给出跨表投影，这里只做投影到账本行的转换。 */
@Repository
public class TokenUsageReconcileRepositoryImpl implements TokenUsageReconcileRepository {

    private final TurnUsageReconcileMapper mapper;

    public TokenUsageReconcileRepositoryImpl(TurnUsageReconcileMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public List<TokenUsageLedger> findPending(int tzOffsetMinutes, Instant clearedAt) {
        return mapper.findPending(tzOffsetMinutes, clearedAt).stream()
                .map(TokenUsageLedgerConverter::toModel)
                .toList();
    }
}
