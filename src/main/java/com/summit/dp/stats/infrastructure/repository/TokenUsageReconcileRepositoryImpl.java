package com.summit.dp.stats.infrastructure.repository;

import com.summit.dp.stats.domain.model.TurnUsageReconcile;
import com.summit.dp.stats.domain.repository.TokenUsageReconcileRepository;
import com.summit.dp.stats.infrastructure.persistence.mapper.TurnUsageReconcileMapper;
import com.summit.dp.stats.infrastructure.persistence.po.TurnUsageReconcilePO;
import org.springframework.stereotype.Repository;

import java.util.List;

/** 对账读口实现：SQL 给出两侧原始列，这里只做空值归一与投影转换。 */
@Repository
public class TokenUsageReconcileRepositoryImpl implements TokenUsageReconcileRepository {

    private final TurnUsageReconcileMapper mapper;

    public TokenUsageReconcileRepositoryImpl(TurnUsageReconcileMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public List<TurnUsageReconcile> findPending(int tzOffsetMinutes) {
        return mapper.findPending(tzOffsetMinutes).stream()
                .map(TokenUsageReconcileRepositoryImpl::toModel)
                .toList();
    }

    private static TurnUsageReconcile toModel(TurnUsageReconcilePO po) {
        return new TurnUsageReconcile(po.getTurnId(), po.getSessionId(), po.getStatDay(),
                orZero(po.getTotalTokens()), orZero(po.getInputTokens()), orZero(po.getOutputTokens()),
                orZero(po.getCacheTokens()), orZero(po.getReasoningTokens()), po.getTaskMillis(),
                po.getSettledTotalTokens(), po.getSettledInputTokens(), po.getSettledOutputTokens(),
                po.getSettledCacheTokens(), po.getSettledReasoningTokens());
    }

    private static long orZero(Long value) {
        return value == null ? 0L : value;
    }
}
