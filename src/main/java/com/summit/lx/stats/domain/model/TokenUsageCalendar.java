package com.summit.lx.stats.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * 一段窗口内的每日 Token 用量序列，以及由它派生的所有日粒度读数。
 *
 * <p><b>为什么把「峰值 / 连续天数 / 今日用量」放在这里，而不是结算时维护成标量状态</b>：
 * 增量状态机只看得见「这次结算落在哪一天」，看不见「同一轮在别的天被重新结算过」。
 * 真实的反例是 resume 跨天——同一轮的 {@code completed_at} 变到次日，账本里这一行的时间
 * 也随之搬走，增量状态机把 600 记在 D1、把差值 500 记在 D2，峰值停在 600；
 * 而从账本按天重算得到的是 D2=1100，正确。</p>
 *
 * <p><b>切天在读侧按业务时区做</b>：账本存 UTC 终态时刻（{@code completed_at}），
 * 「这是哪一天」由查询时选定的时区决定 —— 用户切换业务时区，整张热力图重新切天而不是只影响新数据。
 * 回填不到终态时刻的历史行退回结算时写死的 {@code stat_day}（那时按本机时区切）。</p>
 *
 * <p><b>被窗口截断的已知边界</b>：连续天数只在窗口内连号。1 月 1 日的前一天不在窗口里，
 * 因此跨年的连续会被截断；这是「只保留一年」这个口径的直接推论，不是计算遗漏。</p>
 *
 * <p>所有计数都是 {@code long}：{@code int} 的上限 21 亿会被重度使用的真实用量击穿。</p>
 *
 * @param year 窗口所属年份（用于回传与排周历）
 * @param days 有实际用量的天，按日期升序
 */
public record TokenUsageCalendar(int year, List<DailyTokenUsage> days) {

    public TokenUsageCalendar {
        List<DailyTokenUsage> sorted = new ArrayList<>(days == null ? List.of() : days);
        sorted.sort(Comparator.comparing(DailyTokenUsage::day));
        days = List.copyOf(sorted);
    }

    /** 某年的窗口起点（含）。 */
    public static LocalDate yearStart(int year) {
        return LocalDate.of(year, 1, 1);
    }

    /** 某年的窗口终点（不含）：用半开区间，跨年那天不会两边都算。 */
    public static LocalDate yearEndExclusive(int year) {
        return LocalDate.of(year + 1, 1, 1);
    }

    /** 生效业务时区的今日。 */
    public static LocalDate today(ZoneId zone) {
        return LocalDate.now(zone);
    }

    /**
     * 从账本行按目标时区分桶，得到某年的每日序列。
     *
     * <p>零用量的天不点亮格子（{@code HAVING SUM > 0} 的等价规则）：账本里存在「这一轮发生过
     * 但没采集到用量」的行，把它们算成活跃日会让连续天数与热力图都撒谎。</p>
     *
     * @param year 窗口年份（{@code [YYYY-01-01, YYYY+1-01-01)}）
     * @param rows 账本行（已按自动化口径过滤）
     * @param zone 生效业务时区
     * @return 该年的每日用量序列
     */
    public static TokenUsageCalendar of(int year, List<TokenUsageLedger> rows, ZoneId zone) {
        LocalDate from = yearStart(year);
        LocalDate to = yearEndExclusive(year);
        Map<String, Long> totalsByDay = new TreeMap<>();
        if (rows != null) {
            for (TokenUsageLedger row : rows) {
                LocalDate day = localDay(row, zone);
                if (day == null || day.isBefore(from) || !day.isBefore(to)) {
                    continue;
                }
                totalsByDay.merge(day.toString(), row.totals().totalTokens(), Long::sum);
            }
        }
        List<DailyTokenUsage> active = new ArrayList<>();
        for (Map.Entry<String, Long> entry : totalsByDay.entrySet()) {
            if (entry.getValue() > 0L) {
                active.add(new DailyTokenUsage(entry.getKey(), entry.getValue()));
            }
        }
        return new TokenUsageCalendar(year, active);
    }

    /**
     * 一行账本落在目标时区的哪个本地日。
     *
     * <p>优先 UTC 终态时刻（切天可随业务时区变化）；历史行拿不到终态时刻，退回结算时写死的
     * {@code stat_day} —— 那个值已经是本地日，不能再拿去做时区换算，否则会平移一天。</p>
     *
     * @param row  账本行
     * @param zone 生效业务时区
     * @return 本地日；两者都缺失（或日期串损坏）时为 {@code null}
     */
    public static LocalDate localDay(TokenUsageLedger row, ZoneId zone) {
        Instant completedAt = row.dimensions().completedAt();
        if (completedAt != null) {
            return LocalDate.ofInstant(completedAt, zone);
        }
        return parseDay(row.statDay());
    }

    /** 解析 {@code yyyy-MM-dd}；账号本工程自己写，坏数据只可能来自手改库，一律当作未知。 */
    public static LocalDate parseDay(String statDay) {
        if (statDay == null || statDay.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(statDay.trim());
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    /** 窗口内合计用量。 */
    public long totalTokens() {
        long total = 0L;
        for (DailyTokenUsage day : days) {
            total += day.tokens();
        }
        return total;
    }

    /** 单日最高用量；窗口内没有任何用量时为 0。 */
    public long peakDailyTokens() {
        long peak = 0L;
        for (DailyTokenUsage day : days) {
            peak = Math.max(peak, day.tokens());
        }
        return peak;
    }

    /**
     * 指定某天的用量。
     *
     * <p>没有记录返回 0 —— 这是「这天没用」，不是「不知道」；两者在窗口内是同一件事。</p>
     *
     * @param day 本地日；为 {@code null} 时返回 0
     * @return 该天用量
     */
    public long tokensOn(LocalDate day) {
        if (day == null) {
            return 0L;
        }
        String key = day.toString();
        for (DailyTokenUsage entry : days) {
            if (entry.day().equals(key)) {
                return entry.tokens();
            }
        }
        return 0L;
    }

    /** 窗口内最长的连续使用天数。 */
    public long longestStreakDays() {
        long longest = 0L;
        long current = 0L;
        LocalDate previous = null;
        for (LocalDate day : activeDays()) {
            current = previous != null && previous.plusDays(1).equals(day) ? current + 1 : 1L;
            longest = Math.max(longest, current);
            previous = day;
        }
        return longest;
    }

    /**
     * 当前连续使用天数：从今天往回数连着用了几天。
     *
     * <p>今天还没用过时从昨天往回数（上午打开设置不该显示「连续 0 天」）；昨天也没有就是 0。
     * 断档的判断由「集合里查不到」天然得出，不需要再在别处补一次修正。</p>
     *
     * @param today 生效业务时区的今日
     * @return 当前连续天数；为 {@code null} 时返回 0
     */
    public long currentStreakDays(LocalDate today) {
        if (today == null) {
            return 0L;
        }
        Set<LocalDate> active = activeDays();
        LocalDate cursor = active.contains(today) ? today : today.minusDays(1);
        long streak = 0L;
        while (active.contains(cursor)) {
            streak += 1L;
            cursor = cursor.minusDays(1);
        }
        return streak;
    }

    /**
     * 窗口内有用的天（升序、去重）。
     *
     * <p>解析失败的行直接跳过：账本里的 {@code stat_day} 由本工程自己写，坏数据只可能来自
     * 手工改库，为它抛异常会让整个统计页打不开，代价不对等。</p>
     */
    private Set<LocalDate> activeDays() {
        Set<LocalDate> active = new TreeSet<>();
        for (DailyTokenUsage entry : days) {
            LocalDate day = parseDay(entry.day());
            if (day != null) {
                active.add(day);
            }
        }
        return active;
    }
}
