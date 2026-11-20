package com.summit.dp.stats.application.service;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.stats.application.vo.TokenUsageSummaryVO;

/** Token 累计用量：终态后异步结算 + 供界面读取快照。 */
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
     * 读当前快照。
     *
     * @return 展示读数；从未结算过时各计数为 0
     */
    Result<TokenUsageSummaryVO> currentSummary();
}
