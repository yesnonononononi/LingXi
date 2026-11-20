package com.summit.dp.stats.domain.repository;

import com.summit.dp.stats.domain.model.TurnUsageReconcile;

import java.util.List;

/**
 * 对账读口：把「库里的轮次用量」与「账本已计入用量」比出差异行。
 *
 * <p><b>刻意不继承 {@code RepositoryTemplate}</b>：与 {@code ActivityStatsRepository} 同理 ——
 * 返回的是跨表投影（{@code chat_turn} LEFT JOIN 账本），没有身份、没有 save/delete 语义。
 * 硬接模板就得为它编造 {@code toPO()}，把一次「比较」反写成一条业务行，语义完全错位。</p>
 *
 * <p>读侧跨表取数是 CQRS 的正常形态：让 turn 域提供「跟账本比差异」的方法，
 * 等于把统计口径塞进轮次模块，那是另一种耦合。</p>
 */
public interface TokenUsageReconcileRepository {

    /**
     * 找出「今天还没跟账本对齐」的轮次。
     *
     * <p>判据是值比较，不是「有没有处理过」：只要库里当前用量与账本记录的不一致就是待结算。
     * 因此同一轮被重复触发时第二次返回空列表，天然幂等。</p>
     *
     * @param tzOffsetMinutes UTC 换算到结算本地日要加的分钟数
     * @return 待结算行，按轮次 id 升序
     */
    List<TurnUsageReconcile> findPending(int tzOffsetMinutes);
}
