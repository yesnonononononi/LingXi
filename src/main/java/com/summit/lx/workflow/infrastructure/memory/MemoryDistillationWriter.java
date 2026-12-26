package com.summit.lx.workflow.infrastructure.memory;

import com.summit.core.runtime.workspace.Workspace;
import com.summit.lx.shared.model.ModelHeaderTemplates;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * 旁路记忆沉淀落盘器：把结构化 JSON 结果写入工作记忆与用户长期记忆，
 * 并在用户记忆写入超限时触发最多 1 次精简。
 *
 * <p>项目模块 wiki 不由这里写：主模型持有完整会话上下文与篇目正文，
 * 判重质量远高于只看摘要的旁路模型。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryDistillationWriter {

    private final UserMemoryStore userMemoryStore;
    private final MemoryCompactionService compactionService;
    private final MemorySettings settings;

    /**
     * 现有用户级记忆的内容与预算刻度，供提示词判断「还剩多少余量」。
     *
     * <p>正文按行截断到 {@code maxTokens} 以内：沉淀只是旁路判重，没必要把超限记忆整篇塞进输入，
     * 否则输入会随记忆增长无限膨胀。返回的 {@code tokens} 是**真实占用量**，
     * 让模型知道当前已经超预算，从而自行收敛输出。</p>
     */
    public MemoryDistillationPrompt.UserMemorySnapshot userMemorySnapshot() {
        String content = userMemoryStore.read();
        int tokens = compactionService.estimateTokens(content);
        int maxTokens = userMemoryStore.maxTokens();
        return new MemoryDistillationPrompt.UserMemorySnapshot(bounded(content, tokens, maxTokens), tokens, maxTokens);
    }

    /** 按行截断到 token 预算以内，并标注被截掉的量，避免模型误以为这就是记忆全文。 */
    private String bounded(String content, int tokens, int maxTokens) {
        if (content == null || content.isBlank() || maxTokens <= 0 || tokens <= maxTokens) {
            return content;
        }
        StringBuilder kept = new StringBuilder();
        int used = 0;
        for (String line : content.lines().toList()) {
            int cost = compactionService.estimateTokens(line + "\n");
            if (used + cost > maxTokens) {
                break;
            }
            kept.append(line).append('\n');
            used += cost;
        }
        log.warn("沉淀输入的用户记忆已截断: totalTokens={}, keptTokens={}, maxTokens={}", tokens, used, maxTokens);
        return kept + "\n（记忆正文后续约 " + (tokens - used) + " token 已截断，判重只依据以上部分）";
    }

    public void persist(MemoryDistillationContextLoader.DistillationContext context,
                        MemoryDistillationPrompt.DistillationPayload payload) {
        if (payload == null || payload.skip()) {
            return;
        }
        String work = "none";
        if (context.workspace() != null) {
            work = appendWorkMemory(context.workspace(), context.executionId(), payload.work());
        }
        String user = persistUserMemories(payload.userMemories(), context.headerContext());
        // 一次沉淀一行汇总：谁落了什么、精简结果，按 exec= 可与前后阶段串起来。
        log.info("[记忆沉淀] step=persist exec={} session={} work={} user={}",
                context.executionId(), context.sessionId(), work, user);
    }

    /** @return 落盘摘要，未写入时返回 {@code none} */
    private String appendWorkMemory(Workspace workspace, String executionId, MemoryDistillationPrompt.WorkEntry work) {
        if (work == null || !hasWorkContent(work)) {
            return "none";
        }
        try {
            Path projectRoot = Path.of(workspace.workDir()).toAbsolutePath().normalize();
            Path workDir = projectRoot.resolve(settings.getWork().getRelativeLocation()).normalize();
            if (!workDir.startsWith(projectRoot) || workDir.equals(projectRoot)) {
                log.warn("工作记忆目录不在项目内，已跳过: workDir={}", workDir);
                return "skipped-dir";
            }
            Files.createDirectories(workDir);
            String dateFile = LocalDate.now(ZoneId.systemDefault()) + ".md";
            Path target = workDir.resolve(dateFile);
            String section = formatWorkSection(executionId, work);

            String existing = Files.isRegularFile(target) ? Files.readString(target, StandardCharsets.UTF_8) : "";
            String updated = existing.isBlank()
                    ? "# " + LocalDate.now(ZoneId.systemDefault()) + "\n\n" + section
                    : existing + (existing.endsWith("\n\n") ? "" : (existing.endsWith("\n") ? "\n" : "\n\n")) + section;
            Files.writeString(target, updated, StandardCharsets.UTF_8);
            return "facts=" + size(work.facts()) + ",pending=" + size(work.pending());
        } catch (Exception error) {
            log.warn("写入工作记忆失败: executionId={}, reason={}", executionId, error.getMessage());
            return "failed";
        }
    }

    /**
     * @param items         待写入的用户级记忆条目
     * @param headerContext 本次沉淀的请求头上下文；超限精简与沉淀同一口径
     * @return 落盘摘要，未写入时返回 {@code none} 或 {@code dedup}
     */
    private String persistUserMemories(List<String> items, ModelHeaderTemplates.HeaderContext headerContext) {
        List<String> validItems = cleanItems(items);
        if (validItems.isEmpty()) {
            return "none";
        }
        validItems = deduplicateAgainst(validItems, userMemoryStore.read());
        if (validItems.isEmpty()) {
            return "dedup";
        }
        try {
            userMemoryStore.write(formatBullets(validItems), true);
            MemoryCompactionService.CompactionOutcome compaction =
                    compactionService.compactUserMemoryIfOverLimit(userMemoryStore, headerContext);
            return "items=" + validItems.size() + compactSuffix(compaction);
        } catch (IOException error) {
            log.warn("旁路沉淀用户长期记忆失败: reason={}", error.getMessage());
            return "failed";
        }
    }

    private String compactSuffix(MemoryCompactionService.CompactionOutcome compaction) {
        if (compaction == null || !compaction.attempted()) {
            return "";
        }
        return compaction.compacted() ? " compact→" + compaction.finalTokens() + "token" : " compact-skipped";
    }

    private int size(List<String> items) {
        return cleanItems(items).size();
    }

    private List<String> cleanItems(List<String> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        return items.stream()
                .filter(item -> item != null && !item.isBlank())
                .map(String::strip)
                .toList();
    }

    /** 写入前基于归一化行文本去重，挡掉与既有内容或同批候选中重复的条目。 */
    private List<String> deduplicateAgainst(List<String> candidates, String existingContent) {
        Set<String> seen = new HashSet<>();
        if (existingContent != null && !existingContent.isBlank()) {
            existingContent.lines()
                    .map(this::normalizeForDedup)
                    .filter(norm -> !norm.isEmpty())
                    .forEach(seen::add);
        }
        List<String> unique = new ArrayList<>(candidates.size());
        for (String candidate : candidates) {
            String norm = normalizeForDedup(candidate);
            if (!norm.isEmpty() && seen.add(norm)) {
                unique.add(candidate);
            }
        }
        return List.copyOf(unique);
    }

    private String normalizeForDedup(String line) {
        if (line == null) {
            return "";
        }
        return line.strip()
                .replaceFirst("^[-*•]\\s+", "")
                .replaceAll("\\s+", " ")
                .replaceAll("[。；;,.，]+$", "")
                .strip()
                .toLowerCase(Locale.ROOT);
    }

    private boolean hasWorkContent(MemoryDistillationPrompt.WorkEntry work) {
        return hasContent(work.facts()) || hasContent(work.pending());
    }

    private boolean hasContent(List<String> items) {
        return items != null && items.stream().anyMatch(item -> item != null && !item.isBlank());
    }

    private String formatWorkSection(String executionId, MemoryDistillationPrompt.WorkEntry work) {
        StringBuilder sb = new StringBuilder();
        String title = work.title() == null || work.title().isBlank() ? "会话工作记录" : work.title().strip();
        sb.append("## ").append(title).append("（执行 ").append(executionId).append("）\n");
        appendSubList(sb, "客观事实", work.facts());
        appendSubList(sb, "待办与阻塞", work.pending());
        return sb.toString().stripTrailing() + "\n";
    }

    private void appendSubList(StringBuilder sb, String label, List<String> items) {
        if (!hasContent(items)) return;
        sb.append("- ").append(label).append("：\n");
        for (String item : items) {
            if (item != null && !item.isBlank()) {
                sb.append("  - ").append(item.strip()).append('\n');
            }
        }
    }

    private String formatBullets(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (String item : items) {
            if (!sb.isEmpty()) sb.append('\n');
            sb.append("- ").append(item);
        }
        return sb.toString();
    }
}
