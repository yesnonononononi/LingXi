package com.summit.lx.workflow.infrastructure.memory;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 记忆系统的统一配置项：收敛用户级记忆、项目 wiki、工作记忆与旁路沉淀阈值。
 */
@Data
@Component
@ConfigurationProperties(prefix = "lingxi.memory")
public class MemorySettings {

    /** 项目 wiki 篇数上限的缺省：与 {@code lingxi.memory.wiki.max-entries} 的 yaml 缺省保持一致。 */
    public static final int DEFAULT_WIKI_MAX_ENTRIES = 30;

    /** 项目 wiki 单篇上限的缺省：与 {@code lingxi.memory.wiki.max-tokens} 的 yaml 缺省保持一致。 */
    public static final int DEFAULT_WIKI_MAX_TOKENS = 3000;

    /**
     * 高低水位压缩目标比例：超过高水位（maxTokens）后一次压回上限的该比例（低水位），给后续写入留增长缓冲。
     *
     * <p>唯一真源：提示词文案里的比例由 {@code lingxi.memory.instructions} 用
     * {@code ${lingxi.memory.compact-target-percent:75}} 插值，代码侧只读本字段，别在别处复述数字。</p>
     */
    private int compactTargetPercent = 75;

    private User user = new User();
    private Wiki wiki = new Wiki();
    private Work work = new Work();
    private Distill distill = new Distill();

    /** 按高低水位口径计算单次压缩目标 token：高水位上限的 {@code compactTargetPercent}%（1200 → 900）。 */
    public int compactTargetTokens(int maxTokens) {
        return (int) Math.floor(maxTokens * compactTargetPercent / 100.0d);
    }

    /**
     * 单篇项目 wiki 上限：与用户级记忆各自限额（各层水位不同），未配置时只回落本层缺省，
     * 不再跟用户级记忆走 —— 否则用户记忆降档会把 wiki 一并拉低。
     */
    public int effectiveWikiMaxTokens() {
        int wikiMax = wiki.getMaxTokens();
        return wikiMax > 0 ? wikiMax : DEFAULT_WIKI_MAX_TOKENS;
    }

    /** 项目 wiki 目录篇数上限的配置缺省；用户在设置里配过就以设置行为准。 */
    public int effectiveWikiMaxEntries() {
        return wiki.getMaxEntries() > 0 ? wiki.getMaxEntries() : DEFAULT_WIKI_MAX_ENTRIES;
    }

    @Data
    public static class User {
        private String location = System.getProperty("user.home") + "/.lingxi/memory/user/memory.md";
        private int maxTokens = 1200;
    }

    @Data
    public static class Wiki {
        private String relativeLocation = ".lingxi/memory/wiki";
        private int maxTokens = DEFAULT_WIKI_MAX_TOKENS;
        /** 目录最多列出多少篇、超过多少篇才提示合并；设置行未配时用它。 */
        private int maxEntries = DEFAULT_WIKI_MAX_ENTRIES;
    }

    @Data
    public static class Work {
        private String relativeLocation = ".lingxi/memory/work";
    }

    /** 沉淀门禁的工具调用数阈值：无文件改动且低于该值时跳过；缺省与 {@code lingxi.memory.distill.min-tool-calls} 同值。 */
    @Data
    public static class Distill {
        private int minToolCalls = 30;
    }
}
