package com.summit.dp.stats.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;

/**
 * 用户维度的 Token 累计快照（单行 JSON 的唯一形状）。
 *
 * <p><b>为什么是一份「可增量合并的标量状态」而不是一堆明细</b>：本快照要回答的是
 * 「这个用户一共花了多少 token」以及由它派生的峰值与连续天数，全是标量。把每日明细也塞进
 * JSON 会让正文随天数无界增长，每次收口都要整笔重写这个 CLOB（{@code V14} 记过这笔写放大的教训）。</p>
 *
 * <p><b>每一天的累计只保留一份</b>：{@code todayTokens} + {@code todayDay} 表示「最近一次结算
 * 落在哪一天、那天到目前为止多少」。结算跨天时它归零重算，峰值取历史最大 —— 因此
 * 「Token 使用峰值」不需要另存每日序列。</p>
 *
 * <p><b>连续天数用三字段状态机</b>：{@code lastActiveDay} / {@code currentStreakDays} /
 * {@code longestStreakDays}。结算日与上次活跃日相邻则 +1，相同则不变，断档则归 1。
 * 读侧还要再修一次（见 {@link #resolveCurrentStreakDays(LocalDate)}）：用户断档那几天
 * 根本不会产生终态事件，状态机自然不知道要归零。</p>
 *
 * <p>所有计数都是 {@code long}：{@code int} 的上限 21 亿在重度使用下会被真实 token 数击穿。</p>
 */
public record TokenUsageSnapshot(long totalTokens,
                                 long inputTokens,
                                 long outputTokens,
                                 long cacheTokens,
                                 long reasoningTokens,
                                 long turnCount,
                                 long peakDailyTokens,
                                 long todayTokens,
                                 String todayDay,
                                 long longestTaskMillis,
                                 long longestStreakDays,
                                 long currentStreakDays,
                                 String lastActiveDay,
                                 Instant refreshedAt) {

    /** 空快照：库里还没有那一行时的起点，语义是「确实一次都没用过」。 */
    public static TokenUsageSnapshot empty(Instant now) {
        return new TokenUsageSnapshot(0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, null, 0L, 0L, 0L, null, now);
    }

    /**
     * 合并一批待结算增量，得到新快照。
     *
     * <p><b>顺序敏感</b>：按结算日升序推进，连续天数状态机与当日峰值才有意义。
     * 首次回填会把几年历史一次灌进来，顺序错了峰值算不出来、连续天数会退化成 1。</p>
     *
     * <p>{@code delta.day()} 为空（轮次没有完成时间）时按 {@code today} 计入 —— 宁可算在今天，
     * 也不要把它扔进一个不存在的日期里让峰值失真。</p>
     *
     * @param deltas 待结算增量，方法内部自行排序
     * @param today  本次结算的本地日（{@code yyyy-MM-dd}）
     * @param now    结算时刻，写进 {@code refreshedAt}
     * @return 合并后的新快照（不修改本对象）
     */
    public TokenUsageSnapshot merge(List<TokenUsageDelta> deltas, String today, Instant now) {
        if (deltas == null || deltas.isEmpty()) {
            return this;
        }
        long total = this.totalTokens;
        long input = this.inputTokens;
        long output = this.outputTokens;
        long cache = this.cacheTokens;
        long reasoning = this.reasoningTokens;
        long turns = this.turnCount;
        long peak = this.peakDailyTokens;
        long todaySum = this.todayTokens;
        String todayKey = this.todayDay;
        long longestTask = this.longestTaskMillis;
        long longestStreak = this.longestStreakDays;
        long currentStreak = this.currentStreakDays;
        String lastActive = this.lastActiveDay;

        List<TokenUsageDelta> ordered = deltas.stream()
                .sorted(Comparator.comparing(delta -> resolveDay(delta, today)))
                .toList();
        for (TokenUsageDelta delta : ordered) {
            total += delta.totalTokens();
            input += delta.inputTokens();
            output += delta.outputTokens();
            cache += delta.cacheTokens();
            reasoning += delta.reasoningTokens();
            turns += delta.turnCount();
            if (delta.taskMillis() != null) {
                longestTask = Math.max(longestTask, delta.taskMillis());
            }

            String day = resolveDay(delta, today);
            if (!day.equals(todayKey)) {
                todayKey = day;
                todaySum = 0L;
            }
            todaySum += delta.totalTokens();
            peak = Math.max(peak, todaySum);

            if (!day.equals(lastActive)) {
                currentStreak = isNextDay(lastActive, day) ? currentStreak + 1 : 1L;
                lastActive = day;
                longestStreak = Math.max(longestStreak, currentStreak);
            }
        }
        return new TokenUsageSnapshot(total, input, output, cache, reasoning, turns, peak, todaySum,
                todayKey, longestTask, longestStreak, currentStreak, lastActive, now);
    }

    /**
     * 读侧修正「当前连续天数」。
     *
     * <p>断档的那几天没有任何终态事件，状态机不会被触发，所以库里的值会停在断档前的数字。
     * 判定放在读侧：只有最后活跃日是今天或昨天才算「还连着」，更早就是 0。</p>
     *
     * @param today 用户本地日
     * @return 修正后的当前连续天数
     */
    public long resolveCurrentStreakDays(LocalDate today) {
        if (lastActiveDay == null || today == null) {
            return 0L;
        }
        LocalDate last = parseDay(lastActiveDay);
        if (last == null) {
            return 0L;
        }
        long gap = today.toEpochDay() - last.toEpochDay();
        return gap <= 1 ? currentStreakDays : 0L;
    }

    /**
     * 读侧修正「今日已用」：库里记的是「最后结算日」的量，跨天之后就不该再算作今天。
     *
     * @param today 用户本地日
     * @return 今天已用的 token；不是今天则 0
     */
    public long resolveTodayTokens(LocalDate today) {
        return today != null && todayDay != null && todayDay.equals(today.toString()) ? todayTokens : 0L;
    }

    /** 用户本地日：{@code delta.day()} 为空时退回本次结算日。 */
    private static String resolveDay(TokenUsageDelta delta, String today) {
        return delta.day() == null || delta.day().isBlank() ? today : delta.day();
    }

    /** 上次活跃日的次日是否就是本次结算日（跨月、跨年由 {@link LocalDate} 负责）。 */
    private static boolean isNextDay(String lastActive, String day) {
        LocalDate last = parseDay(lastActive);
        LocalDate current = parseDay(day);
        return last != null && current != null && last.plusDays(1).equals(current);
    }

    /** 解析失败当作「没有那一天」，不抛：统计口径坏掉不该让收口链路失败。 */
    private static LocalDate parseDay(String day) {
        if (day == null || day.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(day);
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    /**
     * 用户本地时区。
     *
     * <p>结算发生在后台线程，没有请求上下文可以抄时区；桌面端服务与用户同机，
     * 取 JVM 默认时区就是用户时区。跨时区双开这种极端情形由「读侧按本地日再修一次」兜底。</p>
     */
    public static ZoneId userZone() {
        return ZoneId.systemDefault();
    }
}
