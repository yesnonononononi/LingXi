package com.summit.dp.model.Infrastructure.config;

import com.summit.core.agent.ContextWindow;
import com.summit.core.conf.ModelBehavior;
import com.summit.dp.user_configs.application.vo.SettingsView;
import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 压缩调优的业务配置（yaml 启动期绑定，改值需改 yaml 并重启）。
 *
 * <p>阈值与摘要尝试次数随每次请求的 {@link ContextWindow} 下发给框架，真源在业务 yaml；
 * 输入预算不在这里，它来自设置行的上下文窗口档位（{@link SettingsView#contextWindowTokens()}），
 * 两者由 {@link #contextWindow(SettingsView)} 拼成同一次请求的窗口。设置页展示的也是这一份数字，
 * 页面与运行时不会各算一套。</p>
 */
@Getter
@Component
public class CompactionProperties {

    /** 用量占预算的比例达到该值即触发模型摘要。 */
    private final double modelThreshold;
    /** 单个触发窗口内的摘要总尝试次数，用尽后由本地剪枝接管。 */
    private final int maxSummaryAttempts;
    /** 压缩模型的输出上限，取自框架行为常量 {@link ModelBehavior#COMPACT}。 */
    private final int compactMaxTokens;

    public CompactionProperties(
            @Value("${lingxi.context.compaction.model-threshold:0.95}") double modelThreshold,
            @Value("${lingxi.context.compaction.max-summary-attempts:9}") int maxSummaryAttempts) {
        this.modelThreshold = modelThreshold;
        this.maxSummaryAttempts = maxSummaryAttempts;
        this.compactMaxTokens = ModelBehavior.COMPACT.maxTokens();
    }

    /**
     * 本次请求的上下文窗口：运行参数取本类的压缩调优，输入预算取设置行的档位。
     *
     * <p>设置缺失（无设置行的兜底路径）时预算按框架默认 256K 下发，压缩调优不变 ——
     * 只有输入预算受用户档位影响，阈值与尝试次数始终来自同一份 yaml。</p>
     */
    public ContextWindow contextWindow(SettingsView settings) {
        return ContextWindow.builder()
                .inputTokens(settings == null ? ContextWindow.DEFAULT_INPUT_TOKENS : settings.contextWindowTokens())
                .compactionThreshold(modelThreshold)
                .summaryAttempts(maxSummaryAttempts)
                .build();
    }
}
