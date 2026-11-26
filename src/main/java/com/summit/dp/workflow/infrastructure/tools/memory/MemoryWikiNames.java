package com.summit.dp.workflow.infrastructure.tools.memory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 记忆 wiki 名称的归一化与相似度判定：纯字符串运算，不碰文件系统。
 *
 * <p>写入口的「新建重名提示」与目录回执的「疑似重复篇目」共用同一套口径，
 * 否则两处判断会各说各话。</p>
 */
public final class MemoryWikiNames {

    private MemoryWikiNames() { }

    /**
     * 归一化用于比较的名称：去掉目录前缀与 {@code .md} 后缀，剔除空白/下划线/连字符并转小写。
     *
     * @param wikiName 记忆 wiki 名称
     * @return 比较用 key；名称为空时返回空串
     */
    public static String normalize(String wikiName) {
        String base = wikiName;
        int slash = base.lastIndexOf('/');
        if (slash >= 0) base = base.substring(slash + 1);
        if (base.endsWith(".md")) base = base.substring(0, base.length() - 3);
        return base.replaceAll("[\\s_\\-]+", "").toLowerCase(Locale.ROOT);
    }

    /** 较短一侧至少 2 个字符，单字名称（如 {@code a.md} 与 {@code ab.md}）不算相似。 */
    public static boolean similar(String leftKey, String rightKey) {
        if (leftKey.length() < 2 || rightKey.length() < 2) return false;
        return leftKey.equals(rightKey) || leftKey.contains(rightKey) || rightKey.contains(leftKey);
    }

    /**
     * 挑出与待建篇目疑似重复的既有篇目。
     *
     * @param candidate     待建篇目名称
     * @param existingNames 既有篇目名称
     * @param limit         最多返回条数
     * @return 疑似重复名称，按输入顺序，最多 {@code limit} 条
     */
    public static List<String> similarTo(String candidate, List<String> existingNames, int limit) {
        String key = normalize(candidate);
        if (key.length() < 2) return List.of();
        List<String> matches = new ArrayList<>();
        for (String existing : existingNames) {
            if (existing.equals(candidate)) continue;
            if (similar(key, normalize(existing))) {
                matches.add(existing);
                if (matches.size() >= limit) break;
            }
        }
        return List.copyOf(matches);
    }

    /**
     * 按名称粗聚类，供目录回执提示合并使用。
     *
     * <p>只按每组首个名称判定相似，不做传递闭包：这是提示而非分类，多归一组没有收益。</p>
     *
     * @param names 全部篇目名称
     * @param limit 最多返回组数
     * @return 疑似重复分组，最多 {@code limit} 组
     */
    public static List<List<String>> similarGroups(List<String> names, int limit) {
        if (names.size() < 2) return List.of();
        List<String> keys = names.stream().map(MemoryWikiNames::normalize).toList();
        boolean[] grouped = new boolean[names.size()];
        List<List<String>> groups = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            if (grouped[i] || keys.get(i).length() < 2) continue;
            List<String> cluster = null;
            for (int j = i + 1; j < names.size(); j++) {
                if (grouped[j] || !similar(keys.get(i), keys.get(j))) continue;
                if (cluster == null) {
                    cluster = new ArrayList<>();
                    cluster.add(names.get(i));
                    grouped[i] = true;
                }
                cluster.add(names.get(j));
                grouped[j] = true;
            }
            if (cluster != null) {
                groups.add(List.copyOf(cluster));
                if (groups.size() >= limit) break;
            }
        }
        return List.copyOf(groups);
    }
}
