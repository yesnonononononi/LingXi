package com.summit.dp.workflow.infrastructure.memory;

import com.summit.core.runtime.workspace.Workspace;
import com.summit.dp.workflow.infrastructure.tools.memory.MemoryWikiManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 旁路记忆沉淀落盘器：将结构化 JSON 结果分别写入工作记忆、项目 wiki 与用户长期记忆，
 * 并在用户记忆 / 项目 wiki 写入超限时触发最多 1 次精简。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryDistillationWriter {

    /** 输入侧 wiki 大纲的预算：最多列出 20 篇、每篇 6 个标题、单标题 20 字，最近自动沉淀最多展开 3 条。 */
    private static final int MAX_OUTLINE_WIKIS = 20;
    private static final int MAX_OUTLINE_HEADINGS = 6;
    private static final int MAX_OUTLINE_HEADING_CHARS = 20;
    private static final int MAX_AUTO_SECTION_BULLETS = 3;

    private final UserMemoryStore userMemoryStore;
    private final ObjectProvider<MemoryWikiManager> wikiManagers;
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

    /**
     * 项目 wiki 大纲：篇名 + 各篇小节标题，让模型知道自己写过的知识长什么样，而不是只有一串篇名。
     *
     * @param workspace 当前工作区，为空时返回空列表
     * @return 每篇一行的大纲，形如 {@code - 记忆系统.md：职责 / 工具行为 / 坑}
     */
    public List<String> wikiOutline(Workspace workspace) {
        if (workspace == null) {
            return List.of();
        }
        try {
            MemoryWikiManager manager = wikiManagers.getObject();
            manager.loadWikis(workspace);
            List<String> outline = new ArrayList<>();
            for (String name : manager.getWikis()) {
                if (outline.size() >= MAX_OUTLINE_WIKIS) {
                    outline.add("- （其余篇目未列出）");
                    break;
                }
                outline.add("- " + name + "：" + headings(name, manager.findWikiDetail(name)));
            }
            return List.copyOf(outline);
        } catch (Exception error) {
            log.warn("加载项目 wiki 大纲失败，按空目录继续: workDir={}, reason={}",
                    workspace.workDir(), error.getMessage());
            return List.of();
        }
    }

    public void persist(MemoryDistillationContextLoader.DistillationContext context,
                        MemoryDistillationPrompt.DistillationPayload payload) {
        if (payload == null || payload.skip()) {
            return;
        }
        String work = "none";
        List<String> wikis = List.of();
        if (context.workspace() != null) {
            work = appendWorkMemory(context.workspace(), context.executionId(), payload.work());
            wikis = persistProjectWikis(context.workspace(), payload.projectWikis());
        }
        String user = persistUserMemories(payload.userMemories());
        // 一次沉淀一行汇总：谁落了什么、各自精简结果，按 exec= 可与前后阶段串起来。
        log.info("[记忆沉淀] step=persist exec={} session={} work={} wikis={} user={}",
                context.executionId(), context.sessionId(), work, wikis, user);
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

    /** @return 每篇一条落盘摘要，形如 {@code 记忆系统.md:APPEND items=2 compact→2800token} */
    private List<String> persistProjectWikis(Workspace workspace,
                                             List<MemoryDistillationPrompt.ProjectWikiEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        List<String> landed = new ArrayList<>();
        int created = 0;
        for (MemoryDistillationPrompt.ProjectWikiEntry entry : entries) {
            if (entry == null || entry.wikiName() == null || entry.wikiName().isBlank()) {
                continue;
            }
            List<String> items = cleanItems(entry.entries());
            if (items.isEmpty()) {
                continue;
            }
            try {
                MemoryWikiManager manager = wikiManagers.getObject();
                manager.loadWikis(workspace);
                String targetName = entry.wikiName().strip();
                boolean exists = manager.getWikis().contains(targetName);
                String existingBody = exists ? manager.findWikiDetail(targetName) : "";
                items = deduplicateAgainst(items, existingBody);
                if (items.isEmpty()) {
                    landed.add(targetName + ":DEDUP");
                    continue;
                }
                String bulletBlock = formatBullets(items);
                String content = exists
                        ? "\n\n## 自动沉淀（" + LocalDate.now(ZoneId.systemDefault()) + "）\n" + bulletBlock
                        : "# " + stripExtension(targetName) + "\n\n" + bulletBlock;
                MemoryWikiManager.WriteMode mode = exists
                        ? MemoryWikiManager.WriteMode.APPEND
                        : MemoryWikiManager.WriteMode.CREATE;
                MemoryWikiManager.WriteOutcome outcome = manager.writeWiki(workspace, targetName, mode, content);
                if (outcome.created() && ++created > 1) {
                    log.warn("单次沉淀新建了多篇 wiki，建议下次按域合并: wikiName={}", outcome.wikiName());
                }
                MemoryCompactionService.CompactionOutcome compaction =
                        compactionService.compactWikiIfOverLimit(workspace, manager, outcome.wikiName());
                landed.add(outcome.wikiName() + ":" + mode + " items=" + items.size() + compactSuffix(compaction));
            } catch (Exception error) {
                log.warn("旁路沉淀项目 wiki 失败: wikiName={}, reason={}", entry.wikiName(), error.getMessage());
                landed.add(entry.wikiName().strip() + ":FAILED");
            }
        }
        return landed;
    }

    /** @return 落盘摘要，未写入时返回 {@code none} 或 {@code dedup} */
    private String persistUserMemories(List<String> items) {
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
                    compactionService.compactUserMemoryIfOverLimit(userMemoryStore);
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

    /**
     * 抽取 wiki 大纲摘要：常规小节标题 + 最近「自动沉淀」段的尾部条目首句，
     * 避免日期标题成为判重盲区，同时跳过与篇名同义的一级标题（仅无任何其它内容时兜底保留）。
     */
    private String headings(String wikiName, String body) {
        if (body == null || body.isBlank()) {
            return "（空）";
        }
        String fileBaseName = stripExtension(wikiName);
        String h1Fallback = null;
        boolean inAutoSection = false;
        List<String> normalHeadings = new ArrayList<>();
        List<String> autoBullets = new ArrayList<>();

        for (String rawLine : body.lines().toList()) {
            String trimmed = rawLine.strip();
            if (trimmed.startsWith("#")) {
                String head = trimmed.replaceAll("^#+\\s*", "").strip();
                if (head.isEmpty()) {
                    continue;
                }
                if (head.startsWith("自动沉淀")) {
                    inAutoSection = true;
                    continue;
                }
                inAutoSection = false;
                if (trimmed.matches("^#\\s+.*") && head.equals(fileBaseName)) {
                    h1Fallback = head;
                    continue;
                }
                if (normalHeadings.size() < MAX_OUTLINE_HEADINGS) {
                    normalHeadings.add(clipHeading(head));
                }
            } else if (inAutoSection && (trimmed.startsWith("- ") || trimmed.startsWith("* "))) {
                String bullet = trimmed.substring(2).strip();
                if (!bullet.isEmpty()) {
                    autoBullets.add(clipHeading(bullet));
                }
            }
        }

        List<String> recentAuto = autoBullets.size() <= MAX_AUTO_SECTION_BULLETS
                ? autoBullets
                : autoBullets.subList(autoBullets.size() - MAX_AUTO_SECTION_BULLETS, autoBullets.size());

        if (normalHeadings.isEmpty() && recentAuto.isEmpty()) {
            return h1Fallback != null ? clipHeading(h1Fallback) : "（无小节标题）";
        }
        String headingPart = String.join(" / ", normalHeadings);
        if (recentAuto.isEmpty()) {
            return headingPart;
        }
        String autoPart = "近期沉淀：" + String.join(" / ", recentAuto);
        return headingPart.isEmpty() ? autoPart : headingPart + " | " + autoPart;
    }

    private String clipHeading(String text) {
        return text.length() > MAX_OUTLINE_HEADING_CHARS
                ? text.substring(0, MAX_OUTLINE_HEADING_CHARS) + "…" : text;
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
        String normalized = line.strip()
                .replaceFirst("^[-*•]\\s+", "")
                .replaceAll("\\s+", " ")
                .replaceAll("[。；;,.，]+$", "")
                .strip()
                .toLowerCase(Locale.ROOT);
        return normalized;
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

    private String stripExtension(String wikiName) {
        int slash = wikiName.lastIndexOf('/');
        String base = slash >= 0 ? wikiName.substring(slash + 1) : wikiName;
        return base.endsWith(".md") ? base.substring(0, base.length() - 3) : base;
    }
}
