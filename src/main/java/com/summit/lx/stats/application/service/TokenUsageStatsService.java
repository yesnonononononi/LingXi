package com.summit.lx.stats.application.service;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.stats.application.query.TokenUsageBreakdownQuery;
import com.summit.lx.stats.application.query.TokenUsageStatsQuery;
import com.summit.lx.stats.application.vo.DailyTokenUsageVO;
import com.summit.lx.stats.application.vo.TokenUsageBreakdownVO;
import com.summit.lx.stats.application.vo.TokenUsageSummaryVO;

/**
 * Token 用量读数：累计、每日序列与用量分布，三者都从同一份账本得出。
 *
 * <p><b>为什么是一个服务而不是「累计」和「热力图」两个</b>：日粒度读数（峰值、今日用量、
 * 连续天数）本来就是同一个聚合的三种问法。分成两个服务就必然有两份实现，而两份实现迟早
 * 会对同一天给出两个数字——那时用户问「热力图最亮那格说 1100，统计条说峰值 600，哪个对」
 * 是没法回答的。</p>
 *
 * <p><b>口径由调用方给定</b>：是否计入定时任务与子代理、按哪个时区切天都随请求走
 * （缺省读 {@code settings.json} 的 {@code profileStats}）。账本一行一轮、维度都在行上，
 * 所以「换口径」只是换一次聚合的过滤条件，历史账单不回退也不改写。</p>
 */
public interface TokenUsageStatsService {

    /**
     * 请求一次异步结算（提交后台任务，立即返回）。
     *
     * <p><b>幂等且可重复调用</b>：结算是「拿库里的当前用量跟账本比差异」，不是「把这次事件加进去」。
     * 因此终态事件重放、收口脚本重做、同一轮 resume 后再完成，重复调用都不会多算；
     * 调用方不必判断「是不是第一次」。</p>
     */
    void requestRefresh();

    /**
     * 读累计用量读数。
     *
     * <p>累计量与日粒度读数（峰值、今日用量、连续天数）都来自同一本账、同一套业务时区切天，
     * 且峰值与连续天数取<b>全历史</b>而不限当年：累计 Token 是历史全量，同一张卡片上的
     * 日粒度读数不能到 1 月 1 日就归零。</p>
     *
     * @param query 口径参数；{@code null} 表示全读配置
     * @return 展示读数；从未结算过时各计数为 0
     */
    Result<TokenUsageSummaryVO> currentSummary(TokenUsageStatsQuery query);

    /**
     * 读某一年的每日 Token 用量（热力图数据源）。
     *
     * <p>窗口是自然年（1 月 1 日 ~ 12 月 31 日），不是滑动 12 个月：热力图的横轴是日历月，
     * 让窗口滑动会让「上个月」在图上挪位置，用户没法跨天对比同一张图。</p>
     *
     * @param year  窗口年份；{@code null} 取生效时区的当年
     * @param query 口径参数；{@code null} 表示全读配置
     * @return 该年有用量的天与合计
     */
    Result<DailyTokenUsageVO> dailyUsage(Integer year, TokenUsageStatsQuery query);

    /**
     * 读用量分布（按模型或按工作区）。
     *
     * @param query 分组维度、时间窗口与口径参数
     * @return 分布明细；超出条数上限的部分收口为一项
     */
    Result<TokenUsageBreakdownVO> breakdown(TokenUsageBreakdownQuery query);

    /**
     * 清空 Token 用量统计（重置）：累计用量、活动热力图与用量分布一起归零。
     *
     * <p><b>清空不只是删账本</b>：结算是对账（{@code chat_turn} 的当前用量 vs 账本已计入值），
     * {@code chat_turn} 一直在库里，单删账本下一次结算就会把全部历史轮次原样写回来。
     * 因此同一个事务里既删账本、又在单行结算状态上记清空水位：对账只结算晚于水位的轮次。</p>
     *
     * <p>会话、轮次与单会话审计明细都不动 —— 这是统计重置，不是删历史。</p>
     *
     * @return 空结果（成功后读数即为 0）
     */
    Result<Void> resetUsage();
}
