package com.summit.lx.shared.persistence.schema;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 表退休契约：允许删除表的脚本，以及每个脚本各自被允许删除的表清单。
 *
 * <p><b>为什么需要显式契约</b>：建库脚本默认禁删（见 {@link SchemaScriptLoader#requireNonDestructive}），
 * 升级只能加不能减，否则一次误写就会带走用户数据。但配置类表转为 JSON 文件存储后必须从库里退场，
 * 而删表又不能开放给任意脚本。于是把「哪个脚本、删哪些表」做成一份登记：
 * 文件名对不上，或表名不在该脚本的清单里，一律拒绝。</p>
 *
 * <p><b>按脚本分账</b>：清单是「脚本 → 表」的一对一映射，不是全局合账。
 * 否则后登记的脚本能借前一个脚本的名额删掉不相干的表。</p>
 *
 * <p><b>对脚本的硬要求</b>：退休脚本只能写 {@code DROP TABLE IF EXISTS a, b, c;}，
 * 既保证重跑与「表本就不存在」都不报错，也保证 {@code TRUNCATE} 这条清数据路径永远走不通。</p>
 *
 * @param scriptTables 退休脚本文件名（与 {@code V<n>__<说明>.sql} 完全一致）→ 该脚本可删的表名
 */
public record SchemaRetirement(Map<String, Set<String>> scriptTables) {

    /** 退休脚本文件名：版本号既是执行顺序，也是「表何时退场」的界线。 */
    private static final Pattern VERSIONED_SCRIPT = Pattern.compile("^V(\\d+)__.+\\.sql$");

    public SchemaRetirement {
        if (scriptTables == null || scriptTables.isEmpty()) {
            throw new IllegalArgumentException("退休脚本登记不能为空");
        }
        Map<String, Set<String>> normalized = new LinkedHashMap<>();
        scriptTables.forEach((filename, tables) -> {
            if (filename == null || filename.isBlank()) {
                throw new IllegalArgumentException("退休脚本文件名不能为空");
            }
            if (!VERSIONED_SCRIPT.matcher(filename).matches()) {
                throw new IllegalArgumentException("退休脚本文件名必须是 V<n>__<说明>.sql: " + filename);
            }
            if (tables == null || tables.isEmpty()) {
                throw new IllegalArgumentException("退休表清单不能为空: " + filename);
            }
            normalized.put(filename, tables.stream()
                    .map(name -> name.toLowerCase(Locale.ROOT))
                    .collect(Collectors.toUnmodifiableSet()));
        });
        scriptTables = Map.copyOf(normalized);
    }

    /** 单个脚本的登记。 */
    public static SchemaRetirement of(String scriptFilename, Set<String> retirableTables) {
        return new SchemaRetirement(Map.of(scriptFilename, retirableTables));
    }

    /** 该脚本是否是本契约登记的退休脚本。 */
    public boolean appliesTo(SchemaScript script) {
        return script != null && scriptTables.containsKey(script.filename());
    }

    /** 表名是否在该脚本的退休清单内（大小写无关；脚本未登记即一律不可删）。 */
    public boolean isRetirable(String scriptFilename, String table) {
        if (scriptFilename == null || table == null) return false;
        Set<String> tables = scriptTables.get(scriptFilename);
        return tables != null && tables.contains(table.toLowerCase(Locale.ROOT));
    }

    /**
     * 已退休的表 → 退休它的脚本版本（同一张表被多个脚本登记时取最后一个版本）。
     *
     * <p>供「退休之后不许再引用」的门禁使用：脚本链按版本号串行执行，比这个版本更晚的脚本
     * 一旦再提到这张表，执行期就是一句 {@code Table not found}。</p>
     */
    public Map<String, Integer> retiredTableVersions() {
        Map<String, Integer> versions = new LinkedHashMap<>();
        scriptTables.forEach((filename, tables) -> {
            int version = scriptVersion(filename);
            for (String table : tables) {
                versions.merge(table, version, Math::max);
            }
        });
        return Map.copyOf(versions);
    }

    /** 从 {@code V<n>__<说明>.sql} 取出版本号（格式已在构造时校验）。 */
    private static int scriptVersion(String filename) {
        Matcher matcher = VERSIONED_SCRIPT.matcher(filename);
        matcher.matches();
        return Integer.parseInt(matcher.group(1));
    }

    /** 全部已退休的表名（各脚本清单的并集，供期望表清单与一致性测试剔除）。 */
    public Set<String> retirableTables() {
        return scriptTables.values().stream()
                .flatMap(Set::stream)
                .collect(Collectors.toUnmodifiableSet());
    }
}
