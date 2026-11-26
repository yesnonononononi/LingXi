package com.summit.dp.workflow.infrastructure.memory;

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

    private User user = new User();
    private Wiki wiki = new Wiki();
    private Work work = new Work();
    private Distill distill = new Distill();

    /** 统一获取单篇项目 wiki 上限：未单独覆盖时与用户级记忆上限保持一致。 */
    public int effectiveWikiMaxTokens() {
        int wikiMax = wiki.getMaxTokens();
        return wikiMax > 0 ? wikiMax : user.getMaxTokens();
    }

    @Data
    public static class User {
        private String location = System.getProperty("user.home") + "/.lingxi/memory/user/memory.md";
        private int maxTokens = 3000;
    }

    @Data
    public static class Wiki {
        private String relativeLocation = ".lingxi/memory/wiki";
        private int maxTokens = 3000;
    }

    @Data
    public static class Work {
        private String relativeLocation = ".lingxi/memory/work";
    }

    @Data
    public static class Distill {
        private int minToolCalls = 20;
    }
}
