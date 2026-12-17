package com.summit.dp.workflow.infrastructure.memory;

import com.summit.core.compact.TokenEstimator;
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
            你负责把用户的跨项目长期记忆（Markdown）压进高低水位预算。
            当前正文约 %d token（已超过高水位上限 %d token），请一次精简到 %d token 以内（低水位目标），为后续写入留出增长空间；只做这一次，超出的部分不会被再次压缩。

            取舍顺序（从先砍到后砍）：
            1. 请求复述、过程叙述、已被后续结论取代的旧条目、重复表述；
            2. 可合并的同类条目（合并后保留最后生效的约定）；
            3. 措辞冗余、举例与背景交代。

            必须保留：用户偏好、纠偏规则、稳定的工作约定、明确的环境与工具事实（路径、命令、版本）。
            严禁虚构新事实，严禁把条目改写成空泛总结。
            直接输出精简后的 Markdown 正文，不要任何开场白、解释或代码围栏。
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
     */
    public CompactionOutcome compactUserMemoryIfOverLimit(UserMemoryStore store) {
        String current = store.read();
        int maxTokens = settings.getUser().getMaxTokens();
        int beforeTokens = estimateTokens(current);
        if (maxTokens <= 0 || beforeTokens <= maxTokens) {
            return CompactionOutcome.withinLimit(beforeTokens);
        }
        int targetTokens = settings.compactTargetTokens(maxTokens);
        String prompt = USER_MEMORY_COMPACT_PROMPT.formatted(beforeTokens, maxTokens, targetTokens);
        String compacted = compactModelClient.chat(prompt, current).orElse(null);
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
