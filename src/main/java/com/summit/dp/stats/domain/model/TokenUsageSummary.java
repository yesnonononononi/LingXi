package com.summit.dp.stats.domain.model;

import java.time.Instant;

/**
 * 单行 JSON 快照的实体（表 {@code token_usage_summary}，主键固定 {@value #SINGLETON_ID}）。
 *
 * <p><b>为什么要有实体而不是直接读写 JSON 字符串</b>：JSON 编解码属于持久化细节，
 * 放在基础设施层；应用层只跟 {@link TokenUsageSnapshot} 这个值对象打交道。
 * 这样换编码方式（例如将来加字段）不会波及业务代码。</p>
 *
 * <p><b>version 是单调递增的计数列，不是并发锁</b>：仓储用 {@code updateById} 覆盖写，
 * 并发的两次结算「后写覆盖先写」—— 但两次写的都是账本的完整结果，覆盖掉的只是重复计算，
 * 不会丢账（权威在账本，下一轮结算还会读出差异）。真串行由结算任务的单飞闸门负责。</p>
 */
public class TokenUsageSummary {

    /** 单行表固定主键（同 {@code user_configs} 的单例先例）。 */
    public static final Long SINGLETON_ID = 1L;

    private final Long id;
    private Long version;
    private TokenUsageSnapshot snapshot;
    private Instant refreshedAt;
    private Instant createTime;
    private Instant updateTime;

    private TokenUsageSummary(Long id, Long version, TokenUsageSnapshot snapshot,
                              Instant refreshedAt, Instant createTime, Instant updateTime) {
        this.id = id;
        this.version = version;
        this.snapshot = snapshot;
        this.refreshedAt = refreshedAt;
        this.createTime = createTime;
        this.updateTime = updateTime;
    }

    /** 库里还没有那一行时用的空实体，语义是「一次都没用过」，不是「不知道」。 */
    public static TokenUsageSummary empty(Instant now) {
        return new TokenUsageSummary(SINGLETON_ID, null, TokenUsageSnapshot.empty(now), null, null, null);
    }

    /** 从库里的行还原。 */
    public static TokenUsageSummary restore(Long id, Long version, TokenUsageSnapshot snapshot,
                                            Instant refreshedAt, Instant createTime, Instant updateTime) {
        return new TokenUsageSummary(id, version, snapshot, refreshedAt, createTime, updateTime);
    }

    /**
     * 用新快照覆盖当前快照。
     *
     * <p>覆盖而不是累加：增量已经合进快照对象了，这里再累加一遍就是双计。</p>
     *
     * @param merged 合并增量之后的新快照
     */
    public void refreshTo(TokenUsageSnapshot merged) {
        if (merged == null) {
            throw new IllegalArgumentException("快照不能为空");
        }
        this.snapshot = merged;
        this.refreshedAt = merged.refreshedAt();
    }

    public Long getId() {
        return id;
    }

    public Long getVersion() {
        return version;
    }

    public TokenUsageSnapshot getSnapshot() {
        return snapshot;
    }

    public Instant getRefreshedAt() {
        return refreshedAt;
    }

    public Instant getCreateTime() {
        return createTime;
    }

    public Instant getUpdateTime() {
        return updateTime;
    }
}
