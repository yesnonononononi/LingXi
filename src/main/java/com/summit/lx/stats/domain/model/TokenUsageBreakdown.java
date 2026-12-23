package com.summit.lx.stats.domain.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 用量分布：按模型或工作区聚合，长尾收口到「其他」。
 *
 * <p><b>为什么在领域里算而不是 SQL 分组</b>：切天要按<b>生效业务时区</b>把 UTC 终态时刻换成
 * 本地日，SQL 只能拿一个固定偏移去凑（跨夏令时那几天会把轮次切到隔壁日）。桌面单机账本规模
 * 在数千到数万行，读回来在内存里分桶是毫秒级，换来的是切天口径与热力图完全同源。</p>
 *
 * <p><b>占比分母是窗口内总量</b>（含长尾）：各项之和恒为 100%，不会出现「加起来不到 100%」。</p>
 *
 * <p><b>缓存命中率用 {@code cache / MAX(input, cache)}</b>：部分供应商的上报里
 * {@code input_tokens} 已包含缓存命中，另一部分不含，取 MAX 保证比值不会超过 100%。</p>
 *
 * @param groupBy     分组维度
 * @param range       时间窗口
 * @param totalTokens 窗口内总量（按当前自动化口径）
 * @param items       分组明细，按 {@code totalTokens} 降序
 */
public record TokenUsageBreakdown(TokenUsageGroupBy groupBy,
                                  TokenUsageRange range,
                                  long totalTokens,
                                  List<TokenUsageBreakdownItem> items) {

    /** 模型名缺失的合成键。 */
    public static final String KEY_UNKNOWN_MODEL = "UNKNOWN";
    /** 会话未绑定工作区的合成键。 */
    public static final String KEY_UNBOUND_WORKSPACE = "UNBOUND";
    /** 超出 {@code limit} 的长尾合成键。 */
    public static final String KEY_OTHER = "OTHER";

    public TokenUsageBreakdown {
        items = items == null ? List.of() : List.copyOf(items);
    }

    /**
     * 按入参口径聚合出分布。
     *
     * @param rows 账本行（已按自动化口径过滤）
     * @param spec 口径与窗口
     * @return 用量分布
     */
    public static TokenUsageBreakdown of(List<TokenUsageLedger> rows, TokenUsageBreakdownSpec spec) {
        List<TokenUsageLedger> inWindow = new ArrayList<>();
        long grandTotal = 0L;
        if (rows != null) {
            for (TokenUsageLedger row : rows) {
                if (!spec.range().covers(TokenUsageCalendar.localDay(row, spec.zone()), spec.today())) {
                    continue;
                }
                inWindow.add(row);
                grandTotal += row.totals().totalTokens();
            }
        }

        Map<String, Bucket> buckets = new LinkedHashMap<>();
        for (TokenUsageLedger row : inWindow) {
            buckets.computeIfAbsent(keyOf(row, spec.groupBy()), key -> new Bucket()).add(row);
        }

        List<Map.Entry<String, Bucket>> ordered = new ArrayList<>(buckets.entrySet());
        ordered.sort(Comparator.comparingLong((Map.Entry<String, Bucket> entry) -> entry.getValue().totalTokens)
                .reversed()
                .thenComparing(Map.Entry::getKey));

        List<TokenUsageBreakdownItem> items = new ArrayList<>();
        int limit = spec.limit();
        for (int index = 0; index < ordered.size() && index < limit; index++) {
            Map.Entry<String, Bucket> entry = ordered.get(index);
            items.add(toItem(entry.getKey(), entry.getValue(), grandTotal, spec));
        }
        if (ordered.size() > limit) {
            Bucket tail = new Bucket();
            for (int index = limit; index < ordered.size(); index++) {
                tail.merge(ordered.get(index).getValue());
            }
            items.add(new TokenUsageBreakdownItem(KEY_OTHER, null, null, tail.totalTokens, tail.inputTokens,
                    tail.outputTokens, tail.cacheTokens, tail.turnCount, shareRatio(tail.totalTokens, grandTotal),
                    cacheHitRate(tail)));
        }
        return new TokenUsageBreakdown(spec.groupBy(), spec.range(), grandTotal, items);
    }

    private static TokenUsageBreakdownItem toItem(String key, Bucket bucket, long grandTotal,
                                                  TokenUsageBreakdownSpec spec) {
        return new TokenUsageBreakdownItem(key, labelOf(key, spec), secondaryLabelOf(key, spec),
                bucket.totalTokens, bucket.inputTokens, bucket.outputTokens, bucket.cacheTokens,
                bucket.turnCount, shareRatio(bucket.totalTokens, grandTotal), cacheHitRate(bucket));
    }

    private static String keyOf(TokenUsageLedger row, TokenUsageGroupBy groupBy) {
        if (groupBy == TokenUsageGroupBy.MODEL) {
            String modelName = row.dimensions().modelName();
            return modelName == null ? KEY_UNKNOWN_MODEL : modelName;
        }
        String cwd = row.dimensions().workspaceCwd();
        return cwd == null ? KEY_UNBOUND_WORKSPACE : cwd;
    }

    private static String labelOf(String key, TokenUsageBreakdownSpec spec) {
        if (KEY_OTHER.equals(key) || KEY_UNKNOWN_MODEL.equals(key) || KEY_UNBOUND_WORKSPACE.equals(key)) {
            return null;
        }
        if (spec.groupBy() == TokenUsageGroupBy.MODEL) {
            return key;
        }
        String workspaceName = spec.workspaceNames().get(key);
        return workspaceName != null ? workspaceName : lastPathSegment(key);
    }

    private static String secondaryLabelOf(String key, TokenUsageBreakdownSpec spec) {
        // 模型项不给次要说明：provider 在新轮次恒为空（框架已不再声明），拿它做副标题只会大面积留白。
        return spec.groupBy() == TokenUsageGroupBy.WORKSPACE && !KEY_UNBOUND_WORKSPACE.equals(key) ? key : null;
    }

    private static String lastPathSegment(String path) {
        String trimmed = path.endsWith("/") || path.endsWith("\\") ? path.substring(0, path.length() - 1) : path;
        int index = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        return index < 0 ? trimmed : trimmed.substring(index + 1);
    }

    private static double shareRatio(long part, long grandTotal) {
        return grandTotal <= 0L ? 0d : (double) part / grandTotal;
    }

    private static double cacheHitRate(Bucket bucket) {
        long denominator = Math.max(bucket.inputTokens, bucket.cacheTokens);
        return denominator <= 0L ? 0d : (double) bucket.cacheTokens / denominator;
    }

    /** 单个分组的累加桶；只在 {@link #of} 里活着，不对外暴露。 */
    private static final class Bucket {

        private long totalTokens;
        private long inputTokens;
        private long outputTokens;
        private long cacheTokens;
        private long turnCount;

        private void add(TokenUsageLedger row) {
            TokenUsageTotals totals = row.totals();
            totalTokens += totals.totalTokens();
            inputTokens += totals.inputTokens();
            outputTokens += totals.outputTokens();
            cacheTokens += totals.cacheTokens();
            turnCount += 1L;
        }

        private void merge(Bucket other) {
            totalTokens += other.totalTokens;
            inputTokens += other.inputTokens;
            outputTokens += other.outputTokens;
            cacheTokens += other.cacheTokens;
            turnCount += other.turnCount;
        }
    }
}
