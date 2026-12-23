package com.summit.lx.stats.domain.repository;

import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.lx.stats.domain.model.TokenUsageLedger;

import java.util.List;

/**
 * Token 账本仓储：只增，不随会话删除而减少。
 *
 * <p>继承 {@link RepositoryTemplate} 而不是像 {@code ActivityStatsRepository} 那样自建接口：
 * 账本是有身份（轮次）的实体，被覆盖写、被按 id 查，是标准聚合根 —— 那套 CRUD 语义正好用得上。
 * 只有「对账投影」那种没有身份的聚合结果才需要绕开模板。</p>
 */
public interface TokenUsageLedgerRepository extends RepositoryTemplate<TokenUsageLedger, Long> {

    /**
     * 覆盖写一行账本（值替换语义）。
     *
     * <p>同一个轮次重复结算时写的是同一份值，落库结果完全一致 —— 幂等由「值替换」+
     * 「按轮次主键」共同保证，不依赖调用次数。</p>
     *
     * @param ledger 账本行
     */
    void upsert(TokenUsageLedger ledger);

    /**
     * 读出账本行供统计聚合。
     *
     * @param includeAutomation 是否把定时任务审计会话与子代理轮次也读进来
     * @return 账本行，按轮次 id 升序
     */
    List<TokenUsageLedger> findRows(boolean includeAutomation);

    /**
     * 清空账本（重置 Token 用量统计）。
     *
     * <p><b>账本唯一的删除入口</b>：平时只增不删（删会话不代表没花过），只有用户显式重置统计
     * 才走这里。单删表不够 —— 结算是对账，下一次对账会把清空前的轮次原样写回来，
     * 因此调用方必须同事务置上 {@code token_usage_summary} 的清空水位。</p>
     *
     * @return 被删除的行数
     */
    int clearAll();
}
