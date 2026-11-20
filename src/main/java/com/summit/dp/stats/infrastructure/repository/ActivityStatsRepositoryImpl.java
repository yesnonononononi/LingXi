package com.summit.dp.stats.infrastructure.repository;

import com.summit.dp.session.domain.model.SessionMessageType;
import com.summit.dp.stats.domain.model.ActivityMetric;
import com.summit.dp.stats.domain.model.DailyActivityStat;
import com.summit.dp.stats.domain.repository.ActivityStatsRepository;
import com.summit.dp.stats.infrastructure.persistence.mapper.DailyActivityStatMapper;
import com.summit.dp.stats.infrastructure.persistence.po.DailyActivityStatPO;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

/** 活动统计仓储实现：把口径换成库里的消息类型，再把投影行转成领域值对象。 */
@Repository
public class ActivityStatsRepositoryImpl implements ActivityStatsRepository {

    private final DailyActivityStatMapper mapper;

    public ActivityStatsRepositoryImpl(DailyActivityStatMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public List<DailyActivityStat> countDailyActivity(ActivityMetric metric,
                                                      Instant fromUtc,
                                                      Instant toUtc,
                                                      int tzOffsetMinutes) {
        // 口径 → 落库枚举名的映射只放在这一层：领域层不该知道消息是怎么存的，
        // 而用字面量 'USER' 又会和 SessionMessageType 形成两份事实来源。
        String messageType = resolveMessageType(metric);
        List<DailyActivityStatPO> rows =
                mapper.countDailyActivity(messageType, fromUtc, toUtc, tzOffsetMinutes);
        return rows.stream()
                .map(row -> new DailyActivityStat(row.getStatDay(), row.getStatCount() == null ? 0L : row.getStatCount()))
                .toList();
    }

    private String resolveMessageType(ActivityMetric metric) {
        return switch (metric) {
            case USER_MESSAGE -> SessionMessageType.USER.name();
        };
    }
}
