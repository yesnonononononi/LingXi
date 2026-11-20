package com.summit.dp.stats.infrastructure.persistence.mapper;

import com.summit.dp.stats.infrastructure.persistence.po.DailyActivityStatPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

@Mapper
public interface DailyActivityStatMapper {

    /**
     * 按本地日历日聚合活动次数。
     *
     * <p>三个细节都不能省：</p>
     * <ul>
     *   <li><b>边界参数必须是 {@link Instant}</b>：本工程的 LocalDateTime 类型处理器把入参当
     *       JVM 本地时间换算成瞬时（见 {@code H2LocalDateTimeTypeHandler}），传「UTC 墙钟」
     *       会被再减一遍时区偏移，东八区实测整整差 8 小时——年边界用例就是这么红的。</li>
     *   <li><b>分组放在派生表里做</b>：H2 不认「选择列表的表达式」与「GROUP BY 的表达式」
     *       等价，哪怕文本相同，只要里面是两个不同的 ? 占位符就直接报
     *       「M.CREATE_TIME 必须在 GROUP BY 列表里」。</li>
     *   <li>范围用半开区间 {@code >= from AND < to}：闭区间会漏掉 12-31 23:59:59.999 之后的毫秒级数据。</li>
     * </ul>
     */
    @Select("SELECT t.stat_day AS stat_day, COUNT(1) AS stat_count"
            + " FROM ("
            + " SELECT CAST(CAST(DATEADD('MINUTE', #{tzOffsetMinutes}, m.create_time) AS DATE) AS VARCHAR)"
            + " AS stat_day"
            + " FROM session_message m"
            + " WHERE m.type = #{messageType}"
            + " AND m.create_time >= #{fromUtc}"
            + " AND m.create_time < #{toUtc}"
            + " ) t"
            + " GROUP BY t.stat_day"
            + " ORDER BY t.stat_day")
    List<DailyActivityStatPO> countDailyActivity(@Param("messageType") String messageType,
                                                 @Param("fromUtc") Instant fromUtc,
                                                 @Param("toUtc") Instant toUtc,
                                                 @Param("tzOffsetMinutes") int tzOffsetMinutes);
}
