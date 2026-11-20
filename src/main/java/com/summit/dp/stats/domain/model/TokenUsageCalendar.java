package com.summit.dp.stats.domain.model;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * 一段窗口内的每日 Token 用量序列，以及由它派生的所有日粒度读数。
 *
 * <p><b>为什么把「峰值 / 连续天数 / 今日用量」放在这里，而不是结算时维护成标量状态</b>：
 * 增量状态机只看得见「这次结算落在哪一天」，看不见「同一轮在别的天被重新结算过」。
 * 真实的反例是 resume 跨天——同一轮的 {@code completed_at} 变到次日，账本里这一行的时间
 * 也随之搬走，增量状态机把 600 记在 D1、把差值 500 记在 D2，峰值停在 600；
 * 而从账本按天重算得到的是 D2=1100，正确。</p>
 *
 * <p><b>为什么窗口由调用方给定</b>：账本本身只增不减，能回答任何区间；「看哪一段」是
 * 产品口径（当前是「今年」），属于应用层的决策。领域对象只管「给定这些天，派生读数是多少」。</p>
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

    /**
     * 用户本地时区。
     *
     * <p>结算与读数都发生在本地服务里，没有请求上下文可以抄时区；桌面端服务与用户同机，
     * JVM 默认时区就是用户时区。跨时区双开这种极端情形由此产生的时间差，
     * 会体现为「某天被切到隔壁」，不会算错总量。</p>
     */
    public static ZoneId userZone() {
        return ZoneId.systemDefault();
    }

    /** 今天（用户本地日）。 */
    public static LocalDate today() {
        return LocalDate.now(userZone());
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
     * @param today 用户本地日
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
            try {
                active.add(LocalDate.parse(entry.day()));
            } catch (RuntimeException malformed) {
                // 见方法注释：跳过坏行，继续算其余的。
            }
        }
        return active;
    }
}
