package com.summit.dp.model.Infrastructure.config;

import com.summit.core.conf.ModelBehavior;
import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 压缩参数的只读快照（启动期绑定，改值需改 yaml 并重启）。
 *
 * <p>压缩策略不归业务：阈值与尝试次数归框架的
 * {@code lingxi.agent.runtime.tool.context-compact.*}，摘要的输出上限归框架常量
 * {@link ModelBehavior#COMPACT}。这里把同一批值读出来供设置页展示，让页面数字与运行时真值同源，
 * 而不是前端再抄一份默认值。</p>
 */
@Getter
@Component
public class CompactionProperties {

    private final double modelThreshold;
    private final Integer maxSummaryAttempts;
    private final Integer compactMaxTokens;

    public CompactionProperties(
            @Value("${lingxi.agent.runtime.tool.context-compact.model-threshold:0.85}") double modelThreshold,
            @Value("${lingxi.agent.runtime.tool.context-compact.max-summary-attempts:#{null}}") Integer maxSummaryAttempts) {
        this.modelThreshold = modelThreshold;
        this.maxSummaryAttempts = maxSummaryAttempts;
        this.compactMaxTokens = ModelBehavior.COMPACT.maxTokens();
    }
}
