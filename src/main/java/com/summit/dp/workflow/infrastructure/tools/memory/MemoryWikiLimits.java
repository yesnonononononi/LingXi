package com.summit.dp.workflow.infrastructure.tools.memory;

import java.util.ArrayList;
import java.util.List;

/** 条数和字符数同时约束，深层长路径也不能撑大初始上下文。 */
public final class MemoryWikiLimits {
    /** 检索结果条数上限：一次搜索回给模型的命中篇数，与「用户可配的目录篇数上限」不是一回事。 */
    public static final int MAX_SEARCH_RESULTS = 30;
    public static final int MAX_CATALOG_CHARS = 5_000;
    public static final int MAX_SEARCH_CHARS = 12_000;
    /** 关键词上限；超长关键词截断后继续检索，不能因为关键词过长整轮失败。 */
    public static final int MAX_KEYWORD_CHARS = 256;
    /** 目录合并提醒的最大字符数，确保附带提醒后整体仍不突破目录字符上限。 */
    public static final int MAX_MERGE_REMINDER_CHARS = 320;
    /** 目录 JSON 信封（{@code total}/{@code returned}/{@code wikis}/{@code mergeReminder} 键名与括号）预留的字符数。 */
    private static final int CATALOG_ENVELOPE_CHARS = 128 + MAX_MERGE_REMINDER_CHARS + 64;

    private MemoryWikiLimits() { }

    /**
     * 按条数与字符预算裁剪目录名称。
     *
     * <p>预算里先扣掉目录 JSON 的信封字段，保证裁剪后的<b>完整</b> JSON 仍不超过
     * {@link #MAX_CATALOG_CHARS}，否则框架按字符数截断会留下半截 JSON，调用方解析直接失败。</p>
     *
     * @param names      候选名称，{@code null} 或空表示没有目录
     * @param maxEntries 篇数上限（用户在设置里可配），非正数按「不裁剪条数」之外没有意义，故至少按 1 条处理
     * @return 不可变名称列表，最多 {@code maxEntries} 条
     */
    public static List<String> limitNames(List<String> names, int maxEntries) {
        if (names == null || names.isEmpty()) return List.of();
        int limit = Math.max(1, maxEntries);
        List<String> loaded = new ArrayList<>();
        int remaining = MAX_CATALOG_CHARS - CATALOG_ENVELOPE_CHARS;
        for (String name : names) {
            if (name == null) continue;
            if (loaded.size() >= limit) break;
            // JSON 最坏会将一个字符转为六字符转义，预留引号和分隔符。
            int cost = name.length() * 6 + 4;
            if (cost > remaining) continue;
            loaded.add(name);
            remaining -= cost;
        }
        return List.copyOf(loaded);
    }
}
