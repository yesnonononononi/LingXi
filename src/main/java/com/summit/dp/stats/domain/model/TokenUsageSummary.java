package com.summit.dp.stats.domain.model;

import java.time.Instant;

/**
 * 单行实体的实体（表 {@code token_usage_summary}，主键固定 {@value #SINGLETON_ID}）。
 *
 * <p><b>它现在只记「结算状态」</b>：最近一次对账时刻，以及单日超限提醒的去重水位。
 * 累计读数改由账本聚合得出（口径可切换，标量快照存不下多套口径），
 * 于是这份 JSON 快照退场、{@code payload} 列不再写入。</p>
 *
 * <p><b>去重为什么不是「一个开关」而是「日 + 阈值」两个值</b>：同一本地日只提醒一次，
 * 但用户当天把阈值调高后再次越线应当再提醒一次 —— 判据落在「上次提醒时的阈值」上，
 * 与现在的阈值不等就是新的一次越线。次日自然重置（日期变了）。</p>
 *
 * <p><b>version 是单调递增的计数列，不是并发锁</b>：仓储用 {@code updateById} 覆盖写，
 * 并发的两次结算「后写覆盖先写」—— 但两次写的都是账本的完整结果，覆盖掉的只是重复计算，
 * 不会丢账（权威在账本，下一轮结算还会读出差异）。真串行由结算任务的单飞闸门负责。</p>
 */
public class TokenUsageSummary {

    /** 单行表固定主键。 */
    public static final Long SINGLETON_ID = 1L;

    private final Long id;
    private Long version;
    private Instant refreshedAt;
    private String lastAlertDay;
    private Long lastAlertThreshold;
    private Instant createTime;
    private Instant updateTime;

    private TokenUsageSummary(Long id, Long version, Instant refreshedAt, String lastAlertDay,
                              Long lastAlertThreshold, Instant createTime, Instant updateTime) {
        this.id = id;
        this.version = version;
        this.refreshedAt = refreshedAt;
        this.lastAlertDay = lastAlertDay;
        this.lastAlertThreshold = lastAlertThreshold;
        this.createTime = createTime;
        this.updateTime = updateTime;
    }

    /** 库里还没有那一行时用的空实体：从未结算、从未提醒。 */
    public static TokenUsageSummary empty() {
        return new TokenUsageSummary(SINGLETON_ID, null, null, null, null, null, null);
    }

    /** 从库里的行还原。 */
    public static TokenUsageSummary restore(Long id, Long version, Instant refreshedAt,
                                            String lastAlertDay, Long lastAlertThreshold,
                                            Instant createTime, Instant updateTime) {
        return new TokenUsageSummary(id, version, refreshedAt, lastAlertDay, lastAlertThreshold,
                createTime, updateTime);
    }

    /** 记一次对账完成（只推进时刻，不动提醒水位）。 */
    public void markRefreshed(Instant now) {
        this.refreshedAt = now;
    }

    /** 该 (本地日, 阈值) 是否已经提醒过：日期相同且阈值相同才算重复。 */
    public boolean alerted(String statDay, long threshold) {
        return statDay != null && statDay.equals(lastAlertDay)
                && lastAlertThreshold != null && lastAlertThreshold == threshold;
    }

    /** 记下本次提醒的水位（同一本地日、新的阈值会覆盖成新值）。 */
    public void recordAlert(String statDay, long threshold) {
        this.lastAlertDay = statDay;
        this.lastAlertThreshold = threshold;
    }

    public Long getId() {
        return id;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getRefreshedAt() {
        return refreshedAt;
    }

    public String getLastAlertDay() {
        return lastAlertDay;
    }

    public Long getLastAlertThreshold() {
        return lastAlertThreshold;
    }

    public Instant getCreateTime() {
        return createTime;
    }

    public Instant getUpdateTime() {
        return updateTime;
    }
}
