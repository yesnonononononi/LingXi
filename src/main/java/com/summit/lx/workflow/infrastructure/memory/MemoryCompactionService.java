package com.summit.lx.workflow.infrastructure.memory;

import com.summit.core.compact.TokenEstimator;
import com.summit.lx.shared.model.ModelHeaderTemplates;
import com.summit.lx.user_configs.domain.model.BypassFeature;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 用户级长期记忆超限后的单次旁路精简服务（项目 wiki 归主模型自行精简或拆分，不由旁路改写）。
 *
 * <p><b>高低水位约束 + 最多发起 1 次精简请求</b>：超过高水位（{@code maxTokens}）触发，
 * 一次压回低水位（上限的 {@code compactTargetPercent}%，默认 75%），为后续写入留出缓冲，避免每次追加都贴线触发；精简成功即写回，
 * 即便写回后仍超过上限也<b>保留这次精简结果</b>（篇幅不达标也比原样留着更接近目标），
 * 仅记录 warn 告警、不再触发第二次请求；只有精简产物不合格（为空 / 没有变短 / 短于原文字符数的 25%）
 * 才放弃改写、保留原文，避免小模型一句话把事实压丢。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryCompactionService {

    /** 精简后正文不得低于原文字符数的 25%，防止小模型偷懒只输出空泛一句话把事实压丢。 */
    private static final double MIN_RETENTION_RATIO = 0.25d;

    private static final String USER_MEMORY_COMPACT_PROMPT = """
            You are responsible for compacting the user's cross-project long-term memory (Markdown) within the high/low-watermark budget.
            The current body is approximately %d tokens (exceeding the high-watermark limit of %d tokens). Compact it in one pass to under %d tokens (low-watermark target) to leave headroom for future additions; this runs only once and any excess will not be compacted again.

            Pruning priority (cut in order):
            1. Request restatements, process narratives, outdated entries superseded by later decisions, and duplicate phrasing;
            2. Mergeable similar entries (preserve the latest effective convention);
            3. Verbose phrasing, examples, and background filler.

            Must preserve: user profile facts (role, domain, stack, toolchain, long-term goals), user preferences, explicit correction rules, stable working conventions, and concrete environment/tool facts (paths, commands, versions).
            Never fabricate new facts, and never collapse entries into vague summaries.
            Output the compacted Markdown body directly with no preamble, explanation, or code fences.
            """;

    private final CompactModelClient compactModelClient;
    private final TokenEstimator tokenEstimator;
    private final MemorySettings settings;

    /** 记忆侧统一的 token 估算入口（wiki 侧直接注入 {@link TokenEstimator}）：空正文按 0 计。 */
    public int estimateTokens(String text) {
        return text == null || text.isEmpty() ? 0 : tokenEstimator.estimateText(text);
    }

    /**
     * 若用户级记忆超过上限，发起最多 1 次旁路精简；精简后仍超限或失败仅记告警日志。
     *
     * @param store         用户长期记忆存储
     * @param headerContext 本次调用的会话上下文；动态头靠它渲染，无上下文传 {@code HeaderContext.EMPTY}
     */
    public CompactionOutcome compactUserMemoryIfOverLimit(UserMemoryStore store,
                                                          ModelHeaderTemplates.HeaderContext headerContext) {
        String current = store.read();
        int maxTokens = settings.getUser().getMaxTokens();
        int beforeTokens = estimateTokens(current);
        if (maxTokens <= 0 || beforeTokens <= maxTokens) {
            return CompactionOutcome.withinLimit(beforeTokens);
        }
        int targetTokens = settings.compactTargetTokens(maxTokens);
        String prompt = USER_MEMORY_COMPACT_PROMPT.formatted(beforeTokens, maxTokens, targetTokens);
        String compacted = compactModelClient.chat(BypassFeature.MEMORY_DISTILL, prompt, current, headerContext)
                .orElse(null);
        if (!isAcceptableCompaction(current, compacted)) {
            log.warn("用户长期记忆超限但未能产出合格精简结果，保留原文: tokens={}, maxTokens={}, targetTokens={}",
                    beforeTokens, maxTokens, targetTokens);
            return CompactionOutcome.skipped(beforeTokens);
        }
        try {
            String saved = store.write(compacted, false).newContent();
            int afterTokens = estimateTokens(saved);
            if (afterTokens > maxTokens) {
                log.warn("用户长期记忆单次精简后仍超过上限，已保留精简结果（不再重试）: beforeTokens={}, afterTokens={}, maxTokens={}, targetTokens={}",
                        beforeTokens, afterTokens, maxTokens, targetTokens);
            }
            return CompactionOutcome.compacted(afterTokens);
        } catch (IOException error) {
            log.warn("写回精简后的用户长期记忆失败: reason={}", error.getMessage());
            return CompactionOutcome.skipped(beforeTokens);
        }
    }

    private boolean isAcceptableCompaction(String original, String compacted) {
        if (compacted == null || compacted.isBlank()) {
            return false;
        }
        String trimmed = compacted.strip();
        if (trimmed.length() >= original.length()) {
            return false;
        }
        int minChars = (int) Math.floor(original.length() * MIN_RETENTION_RATIO);
        return trimmed.length() >= Math.max(20, minChars);
    }

    public record CompactionOutcome(boolean attempted, boolean compacted, int finalTokens) {
        static CompactionOutcome withinLimit(int tokens) {
            return new CompactionOutcome(false, false, tokens);
        }

        static CompactionOutcome skipped(int tokens) {
            return new CompactionOutcome(true, false, tokens);
        }

        static CompactionOutcome compacted(int tokens) {
            return new CompactionOutcome(true, true, tokens);
        }
    }
}
