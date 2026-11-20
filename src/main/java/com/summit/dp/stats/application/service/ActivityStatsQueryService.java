package com.summit.dp.stats.application.service;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.stats.application.vo.DailyActivityVO;

/** 活动统计查询：给客户端的热力图提供按天聚合的读数。 */
public interface ActivityStatsQueryService {

    /**
     * 查某一年的每日活动。
     *
     * @param year            年份；为空取当前年
     * @param metric          统计口径字面量；为空取默认口径
     * @param tzOffsetMinutes UTC 换算到本地要加的分钟数；为空取本机时区
     */
    Result<DailyActivityVO> dailyActivity(Integer year, String metric, Integer tzOffsetMinutes);
}
