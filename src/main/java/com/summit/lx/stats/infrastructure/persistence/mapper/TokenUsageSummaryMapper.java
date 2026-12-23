package com.summit.lx.stats.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.lx.stats.infrastructure.persistence.po.TokenUsageSummaryPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

/** 单行结算状态表的基础 CRUD，外加清空水位的写入语句。 */
@Mapper
public interface TokenUsageSummaryMapper extends BaseMapper<TokenUsageSummaryPO> {

    /**
     * 记一次账本清空：置清空水位，并把单日提醒水位一并置空。
     *
     * <p><b>为什么不走 {@code updateById}</b>：它只写非空字段，而这里「清掉提醒水位」恰恰要写
     * {@code NULL} —— 写不进去的话，清空后当天再次越线会被残留的 (本地日, 阈值) 判成「已提醒过」，
     * 用户永远收不到那次提醒。</p>
     *
     * @param id        单行表主键（固定 1）
     * @param clearedAt 清空时刻（UTC）
     * @return 命中的行数（0 = 那一行还没落库，由调用方补插）
     */
    @Update("UPDATE token_usage_summary SET cleared_at = #{clearedAt}, last_alert_day = NULL,"
            + " last_alert_threshold = NULL, version = version + 1 WHERE id = #{id}")
    int markCleared(@Param("id") Long id, @Param("clearedAt") Instant clearedAt);
}
