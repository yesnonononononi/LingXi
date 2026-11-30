package com.summit.dp.shared.persistence.schema;

import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 表退休契约：唯一允许删除表的脚本，以及它被允许删除的表清单。
 *
 * <p><b>为什么需要显式契约</b>：建库脚本默认禁删（见 {@link SchemaScriptLoader#requireNonDestructive}），
 * 升级只能加不能减，否则一次误写就会带走用户数据。但配置类表转为 JSON 文件存储后必须从库里退场，
 * 而删表又不能开放给任意脚本。于是把「哪个脚本、删哪些表」做成一份登记：
 * 文件名对不上，或表名不在清单里的 DROP 一律拒绝。</p>
 *
 * <p><b>对脚本的硬要求</b>：退休脚本只能写 {@code DROP TABLE IF EXISTS a, b, c;}，
 * 既保证重跑与「表本就不存在」都不报错，也保证 {@code TRUNCATE} 这条清数据路径永远走不通。</p>
 *
 * @param scriptFilename  退休脚本文件名（与 {@code V<n>__<说明>.sql} 完全一致）
 * @param retirableTables 允许被退休的表名（统一按小写比较）
 */
public record SchemaRetirement(String scriptFilename, Set<String> retirableTables) {

    public SchemaRetirement {
        if (scriptFilename == null || scriptFilename.isBlank()) {
            throw new IllegalArgumentException("退休脚本文件名不能为空");
        }
        if (retirableTables == null || retirableTables.isEmpty()) {
            throw new IllegalArgumentException("退休表清单不能为空: " + scriptFilename);
        }
        retirableTables = retirableTables.stream()
                .map(name -> name.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    /** 该脚本是否就是本契约登记的退休脚本。 */
    public boolean appliesTo(SchemaScript script) {
        return script != null && scriptFilename.equals(script.filename());
    }

    /** 表名是否在退休清单内（大小写无关）。 */
    public boolean isRetirable(String table) {
        return table != null && retirableTables.contains(table.toLowerCase(Locale.ROOT));
    }
}
