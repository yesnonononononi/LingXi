package com.summit.lx.stats.domain.repository;

import com.summit.lx.stats.domain.model.TokenUsageLedger;

import java.time.Instant;
import java.util.List;

/**
 * 对账读口：把「库里的轮次用量」与「账本已计入用量」比出差异行。
 *
 * <p><b>刻意不继承 {@code RepositoryTemplate}</b>：返回的是跨表投影（{@code chat_turn}
 * LEFT JOIN 账本与 {@code session}），没有单独的身份；硬接模板就得为它编造 {@code toPO()}。
 * 投影长得就是账本行的形状，所以直接返回 {@link TokenUsageLedger}。</p>
 *
 * <p>读侧跨表取数是 CQRS 的正常形态：让 turn 域提供「跟账本比差异」的方法，
 * 等于把统计口径塞进轮次模块，那是另一种耦合。</p>
 */
public interface TokenUsageReconcileRepository {

    /**
     * 找出还没跟账本对齐的轮次。
     *
     * <p>判据是值比较，不是「有没有处理过」：只要库里当前用量与账本记录的不一致就是待结算。
     * 因此同一轮被重复触发时第二次返回空列表，天然幂等。</p>
     *
     * @param tzOffsetMinutes UTC 换算到结算本地日要加的分钟数
     * @param clearedAt 清空水位（UTC）；终态时刻不晚于它的轮次不再结算，{@code null} 表示从未清空
     * @return 待写进账本的行，按轮次 id 升序
     */
    List<TokenUsageLedger> findPending(int tzOffsetMinutes, Instant clearedAt);
}
