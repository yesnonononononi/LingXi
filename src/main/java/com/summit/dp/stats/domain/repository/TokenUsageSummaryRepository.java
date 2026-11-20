package com.summit.dp.stats.domain.repository;

import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.dp.stats.domain.model.TokenUsageSummary;

/**
 * Token 累计快照仓储（单行表）。
 *
 * <p>单例语义靠固定主键表达，不额外造「findFirst」这类会随数据量变化的取法。</p>
 */
public interface TokenUsageSummaryRepository extends RepositoryTemplate<TokenUsageSummary, Long> {

    /**
     * 读那一行快照。
     *
     * @return 快照实体；库里还没有时返回 {@code empty()} 语义的实体（不是 {@code Optional.empty()}）——
     *         「一次都没用过」与「读失败」是两件事，调用方不该为前者写分支
     */
    TokenUsageSummary findSingleton();

    /**
     * 覆盖写快照（主键固定，不存在则插入）。
     *
     * @param summary 快照实体
     */
    void saveSingleton(TokenUsageSummary summary);
}
