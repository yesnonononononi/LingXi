package com.summit.lx.stats.domain.model;

import java.time.Instant;

/**
 * 单行实体的实体（表 {@code token_usage_summary}，主键固定 {@value #SINGLETON_ID}）。
 *
 * <p><b>它现在只记「结算状态」</b>：最近一次对账时刻、单日超限提醒的去重水位，以及账本清空水位
 * （{@code clearedAt}，用户重置统计时置位）。累计读数改由账本聚合得出（口径可切换，
 * 标量快照存不下多套口径），于是那份 JSON 快照退场、{@code payload} 列不再写入。</p>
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
    private Instant clearedAt;
    private Instant createTime;
    private Instant updateTime;

    private TokenUsageSummary(Builder builder) {
        this.id = builder.id == null ? SINGLETON_ID : builder.id;
        this.version = builder.version;
        this.refreshedAt = builder.refreshedAt;
        this.lastAlertDay = builder.lastAlertDay;
        this.lastAlertThreshold = builder.lastAlertThreshold;
        this.clearedAt = builder.clearedAt;
        this.createTime = builder.createTime;
        this.updateTime = builder.updateTime;
    }

    /** 库里还没有那一行时用的空实体：从未结算、从未清空、从未提醒。 */
    public static TokenUsageSummary empty() {
        return builder().build();
    }

    /** 组装结算状态（八项字段均可省，缺省即「没有这个状态」）。 */
    public static Builder builder() {
        return new Builder();
    }

    /** 记一次对账完成（只推进时刻，不动提醒水位与清空水位）。 */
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

    /**
     * 记一次账本清空（重置 Token 用量统计）。
     *
     * <p><b>水位只置位、永不清除</b>：对账据此跳过清空前已结算的轮次 ——
     * 只删账本行的话，下一次结算会把它们原样写回来。</p>
     *
     * <p><b>提醒水位一并清掉</b>：用量从 0 重新累计，同一 (本地日, 阈值) 再次越线是用户
     * 重置之后的新事实，应当允许再提醒一次；留着旧水位会把这次提醒判成重复。</p>
     */
    public void recordCleared(Instant now) {
        this.clearedAt = now;
        this.lastAlertDay = null;
        this.lastAlertThreshold = null;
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

    /** 账本清空水位（UTC 终态时刻）；{@code null} 表示从未清空过。 */
    public Instant getClearedAt() {
        return clearedAt;
    }

    public Instant getCreateTime() {
        return createTime;
    }

    public Instant getUpdateTime() {
        return updateTime;
    }

    /** 单行结算状态的组装器。 */
    public static final class Builder {

        private Long id = SINGLETON_ID;
        private Long version;
        private Instant refreshedAt;
        private String lastAlertDay;
        private Long lastAlertThreshold;
        private Instant clearedAt;
        private Instant createTime;
        private Instant updateTime;

        private Builder() {
        }

        public Builder id(Long id) {
            this.id = id;
            return this;
        }

        public Builder version(Long version) {
            this.version = version;
            return this;
        }

        public Builder refreshedAt(Instant refreshedAt) {
            this.refreshedAt = refreshedAt;
            return this;
        }

        public Builder lastAlertDay(String lastAlertDay) {
            this.lastAlertDay = lastAlertDay;
            return this;
        }

        public Builder lastAlertThreshold(Long lastAlertThreshold) {
            this.lastAlertThreshold = lastAlertThreshold;
            return this;
        }

        public Builder clearedAt(Instant clearedAt) {
            this.clearedAt = clearedAt;
            return this;
        }

        public Builder createTime(Instant createTime) {
            this.createTime = createTime;
            return this;
        }

        public Builder updateTime(Instant updateTime) {
            this.updateTime = updateTime;
            return this;
        }

        public TokenUsageSummary build() {
            return new TokenUsageSummary(this);
        }
    }
}
