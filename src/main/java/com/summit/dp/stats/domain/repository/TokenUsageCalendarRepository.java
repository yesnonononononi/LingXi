package com.summit.dp.stats.domain.repository;

import com.summit.dp.stats.domain.model.DailyTokenUsage;

import java.time.LocalDate;
import java.util.List;

/**
 * Token 账本的按天聚合读口。
 *
 * <p><b>刻意不继承 {@code RepositoryTemplate}</b>：那是实体聚合的 CRUD 契约，而这里返回的是
 * 聚合投影（{@code GROUP BY} 的结果行），没有身份、没有 save/delete/分页语义。硬接上去就得
 * 为它编造 {@code toPO()}——把聚合结果反写成一条账本行是彻底的语义错乱。</p>
 *
 * <p><b>为什么读账本而不是读 {@code chat_turn}</b>：{@code chat_turn} 随会话删除
 * （{@code SessionDataPurger}），按它聚合会让「删了会话，热力图跟着变浅」；账本只增不删，
 * 且 {@code stat_day} 在结算时就按本机时区切好了，查询侧不需要再造一个时区参数。</p>
 *
 * <p>区间是<b>本地日</b>的半开区间：{@code [fromDay, toExclusiveDay)}。跨年那天不会两边都算。</p>
 */
public interface TokenUsageCalendarRepository {

    /**
     * 按本地日聚合区间内的 Token 用量。
     *
     * @param fromDay        起始本地日（含）
     * @param toExclusiveDay 结束本地日（不含）
     * @return 只含有实际用量的天，按日期升序
     */
    List<DailyTokenUsage> findDailyTotals(LocalDate fromDay, LocalDate toExclusiveDay);
}
