package com.summit.dp.workflow.infrastructure.memory;

import com.summit.core.compact.TokenEstimator;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.dp.workflow.infrastructure.tools.memory.MemoryWikiManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 记忆超限后的单次旁路精简服务：用户级记忆与项目 wiki 统一受 {@code max-tokens} 约束。
 *
 * <p><b>最多发起 1 次精简请求</b>：精简成功即写回，即便写回后仍超过上限也<b>保留这次精简结果</b>
 * （篇幅不达标也比原样留着更接近目标），仅记录 warn 告警、不再触发第二次请求；
 * 只有精简产物不合格（为空 / 没有变短 / 短于原文字符数的 25%）才放弃改写、保留原文，
 * 避免小模型一句话把事实压丢。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryCompactionService {

    /** 精简后正文不得低于原文字符数的 25%，防止小模型偷懒只输出空泛一句话把事实压丢。 */
    private static final double MIN_RETENTION_RATIO = 0.25d;

    private static final String USER_MEMORY_COMPACT_PROMPT = """
            你负责把用户的跨项目长期记忆（Markdown）压进 token 预算。
            当前正文约 %d token，精简后必须不超过 %d token；只做这一次，超出的部分不会被再次压缩。

            取舍顺序（从先砍到后砍）：
            1. 请求复述、过程叙述、已被后续结论取代的旧条目、重复表述；
            2. 可合并的同类条目（合并后保留最后生效的约定）；
            3. 措辞冗余、举例与背景交代。

            必须保留：用户偏好、纠偏规则、稳定的工作约定、明确的环境与工具事实（路径、命令、版本）。
            严禁虚构新事实，严禁把条目改写成空泛总结。
            直接输出精简后的 Markdown 正文，不要任何开场白、解释或代码围栏。
            """;

    private static final String WIKI_COMPACT_PROMPT = """
            你负责把项目模块知识文档（wiki Markdown）压进 token 预算。
            当前正文约 %d token，精简后必须不超过 %d token；只做这一次，超出的部分不会被再次压缩。

            取舍顺序（从先砍到后砍）：
            1. 过程流水账、一次性验收读数、已被后续提交推翻的旧结论、失效的临时路径与计划文档引用；
            2. 同族或重复段落（合并后保留最新结论）；
            3. 叙述性铺陈改写为短句列表。

            必须保留：模块职责、关键入口、类名与文件路径、架构决策、约束与踩坑（含事故结论）。
            严禁编造未出现的类名、路径或行为。
            直接输出精简后的 Markdown 正文，不要任何开场白、解释或代码围栏。
            """;

    private final CompactModelClient compactModelClient;
    private final TokenEstimator tokenEstimator;
    private final MemorySettings settings;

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
        String prompt = USER_MEMORY_COMPACT_PROMPT.formatted(beforeTokens, maxTokens);
        String compacted = compactModelClient.chat(prompt, current).orElse(null);
        if (!isAcceptableCompaction(current, compacted)) {
            log.warn("用户长期记忆超限但未能产出合格精简结果，保留原文: tokens={}, maxTokens={}",
                    beforeTokens, maxTokens);
            return CompactionOutcome.skipped(beforeTokens);
        }
        try {
            String saved = store.write(compacted, false);
            int afterTokens = estimateTokens(saved);
            if (afterTokens > maxTokens) {
                log.warn("用户长期记忆单次精简后仍超过上限，已保留精简结果（不再重试）: beforeTokens={}, afterTokens={}, maxTokens={}",
                        beforeTokens, afterTokens, maxTokens);
            }
            return CompactionOutcome.compacted(afterTokens);
        } catch (IOException error) {
            log.warn("写回精简后的用户长期记忆失败: reason={}", error.getMessage());
            return CompactionOutcome.skipped(beforeTokens);
        }
    }

    /**
     * 若项目 wiki 超过统一上限，发起最多 1 次旁路精简；写回前备份原文到 {@code .lingxi/memory/.backup/}。
     */
    public CompactionOutcome compactWikiIfOverLimit(Workspace workspace, MemoryWikiManager manager, String wikiName) {
        String current;
        try {
            current = manager.findWikiDetail(wikiName);
        } catch (IOException error) {
            log.warn("读取待精简 wiki 失败: wikiName={}, reason={}", wikiName, error.getMessage());
            return CompactionOutcome.skipped(0);
        }
        if (current == null) {
            return CompactionOutcome.withinLimit(0);
        }
        int maxTokens = manager.getMaxTokens() > 0 ? manager.getMaxTokens() : settings.effectiveWikiMaxTokens();
        int beforeTokens = estimateTokens(current);
        if (maxTokens <= 0 || beforeTokens <= maxTokens) {
            return CompactionOutcome.withinLimit(beforeTokens);
        }
        String prompt = WIKI_COMPACT_PROMPT.formatted(beforeTokens, maxTokens);
        String compacted = compactModelClient.chat(prompt, current).orElse(null);
        if (!isAcceptableCompaction(current, compacted)) {
            log.warn("项目 wiki 超限但未能产出合格精简结果，保留原文: wikiName={}, tokens={}, maxTokens={}",
                    wikiName, beforeTokens, maxTokens);
            return CompactionOutcome.skipped(beforeTokens);
        }
        backupWikiOutsideIndex(workspace, wikiName, current);
        try {
            MemoryWikiManager.WriteOutcome rewritten = manager.writeWiki(
                    workspace, wikiName, MemoryWikiManager.WriteMode.OVERRIDE, compacted);
            int afterTokens = estimateTokens(rewritten.finalContent());
            if (afterTokens > maxTokens) {
                log.warn("项目 wiki 单次精简后仍超过上限，已保留精简结果（不再重试）: wikiName={}, beforeTokens={}, afterTokens={}, maxTokens={}",
                        wikiName, beforeTokens, afterTokens, maxTokens);
            }
            return CompactionOutcome.compacted(afterTokens);
        } catch (IOException error) {
            log.warn("写回精简后的项目 wiki 失败: wikiName={}, reason={}", wikiName, error.getMessage());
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

    /** 备份放在 .lingxi/memory/.backup/，不进 wiki/ 目录以免污染 MemoryWikiIndexCache。 */
    private void backupWikiOutsideIndex(Workspace workspace, String wikiName, String original) {
        if (workspace == null || workspace.workDir() == null || original == null || original.isEmpty()) {
            return;
        }
        try {
            Path backupDir = Path.of(workspace.workDir()).normalize().resolve(".lingxi/memory/.backup");
            Files.createDirectories(backupDir);
            String safeName = wikiName.replace('/', '_').replace('\\', '_');
            Files.writeString(backupDir.resolve(safeName + ".bak"), original, StandardCharsets.UTF_8);
        } catch (Exception error) {
            log.warn("备份项目 wiki 失败（继续写回精简内容）: wikiName={}, reason={}", wikiName, error.getMessage());
        }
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
