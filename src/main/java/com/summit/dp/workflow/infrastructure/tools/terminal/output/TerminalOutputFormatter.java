package com.summit.dp.workflow.infrastructure.tools.terminal.output;

import com.summit.core.compact.Tokenizer;
import com.summit.core.compact.TruncatedText;
import com.summit.core.runtime.OutputRetention;
import com.summit.core.tool.OutputTruncation;

/**
 * 终端命令输出的 token 预算裁剪器。
 *
 * <p>进程管道采集层已直接支持 token 预算（{@code OutputBudget.tokens}）与字符预算（{@code OutputBudget.chars}）；
 * 本类只负责在拼装超时提示、退出码或序列化 JSON 信封前，按精确 token 预算收口正文并保留上游截断事实，
 * 确保最终输出不触发外层拦截器的纯头部二次截断。</p>
 */
public final class TerminalOutputFormatter {

    /** 终端命令统一的进程级保留策略：保留首 20% + 尾 80%。 */
    public static final OutputRetention TERMINAL_RETENTION =
            OutputRetention.headAndTail(OutputRetention.DEFAULT_HEAD_RATIO);

    private static final String FALLBACK_TRUNCATION_NOTE =
            "[OUTPUT_TRUNCATED] Command output exceeded the budget and was truncated (head/tail retained).";
    private static final String SHORT_TRUNCATION_NOTE = "[OUTPUT_TRUNCATED]";

    private TerminalOutputFormatter() {
    }

    /** 截断后的正文及其真实截断状态。 */
    public record FormattedTerminalOutput(String text, boolean truncated) {
    }

    /**
     * 按 token 预算与指定策略裁剪终端输出正文，并保留上游进程层已触发截断的事实。
     *
     * @param tokenizer        token 估算与截断器
     * @param rawOutput        原始（或已由进程层按字符初步首尾保留的）输出
     * @param alreadyTruncated 进程采集阶段是否已经发生截断
     * @param bodyBudgetTokens 允许正文占用的最大 token 数（已扣除外部固定后缀开销）
     * @param truncation       截断策略（为 {@code null} 时回落 {@link OutputTruncation#HEAD_TAIL}）
     * @return 裁剪结果与最终截断标记
     */
    public static FormattedTerminalOutput truncateBody(Tokenizer tokenizer, String rawOutput,
                                                     boolean alreadyTruncated, int bodyBudgetTokens,
                                                     OutputTruncation truncation) {
        String source = rawOutput == null ? "" : rawOutput;
        int budget = Math.max(1, bodyBudgetTokens);
        OutputTruncation effective = truncation == null ? OutputTruncation.HEAD_TAIL : truncation;

        TruncatedText clipped = tokenizer.truncate(source, budget, effective);
        String text = clipped.text() == null ? "" : clipped.text();
        boolean truncated = alreadyTruncated || clipped.truncated();

        if (alreadyTruncated && !clipped.truncated() && !text.contains("[OUTPUT_TRUNCATED]")) {
            text = appendFallbackMarker(tokenizer, text, budget, effective);
        }
        return new FormattedTerminalOutput(text, truncated);
    }

    private static String appendFallbackMarker(Tokenizer tokenizer, String text, int budget,
                                               OutputTruncation effective) {
        String withFullNote = joinLine(text, FALLBACK_TRUNCATION_NOTE);
        if (tokenizer.countText(withFullNote) <= budget) {
            return withFullNote;
        }
        String withShortNote = joinLine(text, SHORT_TRUNCATION_NOTE);
        if (tokenizer.countText(withShortNote) <= budget) {
            return withShortNote;
        }
        int noteTokens = tokenizer.countText(SHORT_TRUNCATION_NOTE) + 1;
        if (budget > noteTokens) {
            TruncatedText shrunk = tokenizer.truncate(text, budget - noteTokens, effective);
            return joinLine(shrunk.text(), SHORT_TRUNCATION_NOTE);
        }
        return text;
    }

    private static String joinLine(String base, String suffix) {
        if (base == null || base.isEmpty()) {
            return suffix;
        }
        return base.endsWith("\n") ? base + suffix : base + "\n" + suffix;
    }
}
