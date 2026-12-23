package com.summit.dp.stats.domain.repository;

import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.dp.stats.domain.model.TokenUsageSummary;

import java.time.Instant;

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

    /**
     * 记一次账本清空水位（重置 Token 用量统计）。
     *
     * <p><b>只置位、不删除</b>：水位只增不减（再清一次就是把水位推到更晚的时刻）。
     * 单日提醒水位一并清掉 —— 用量从 0 重新累计，同一 (本地日, 阈值) 再次越线
     * 应当能再提醒一次。</p>
     *
     * @param clearedAt 清空时刻（UTC）
     */
    void recordCleared(Instant clearedAt);
}
