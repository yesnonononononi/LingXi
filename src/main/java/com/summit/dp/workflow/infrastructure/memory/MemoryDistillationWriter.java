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
import java.util.List;

/**
 * 旁路记忆沉淀落盘器：将结构化 JSON 结果分别写入工作记忆、项目 wiki 与用户长期记忆，
 * 并在用户记忆 / 项目 wiki 写入超限时触发最多 1 次精简。
 *
 * <p>落盘前只认「带来源」的条目：{@code evidence} 为空的结论整条丢弃并计数告警，
 * 挡掉模型从无关上下文里硬凑出来的记忆。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryDistillationWriter {

    /** 输入侧 wiki 大纲的预算：最多列出 20 篇、每篇 6 个标题、单标题 20 字。 */
    private static final int MAX_OUTLINE_WIKIS = 20;
    private static final int MAX_OUTLINE_HEADINGS = 6;
    private static final int MAX_OUTLINE_HEADING_CHARS = 20;

    private final UserMemoryStore userMemoryStore;
    private final ObjectProvider<MemoryWikiManager> wikiManagers;
    private final MemoryCompactionService compactionService;
    private final MemorySettings settings;

    /** 现有用户级记忆的内容与预算刻度，供提示词判断「还剩多少余量」。 */
    public MemoryDistillationPrompt.UserMemorySnapshot userMemorySnapshot() {
        String content = userMemoryStore.read();
        return new MemoryDistillationPrompt.UserMemorySnapshot(
                content, compactionService.estimateTokens(content), userMemoryStore.maxTokens());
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
                    outline.add("- （其余篇目未列出，可用 search_wiki 检索）");
                    break;
                }
                outline.add("- " + name + "：" + headings(manager.findWikiDetail(name)));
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
        if (context.workspace() != null) {
            appendWorkMemory(context.workspace(), context.executionId(), payload.work());
            persistProjectWikis(context.workspace(), payload.projectWikis());
        }
        persistUserMemories(payload.userMemories());
    }

    private void appendWorkMemory(Workspace workspace, String executionId, MemoryDistillationPrompt.WorkEntry work) {
        if (work == null || !hasWorkContent(work)) {
            return;
        }
        try {
            Path projectRoot = Path.of(workspace.workDir()).toAbsolutePath().normalize();
            Path workDir = projectRoot.resolve(settings.getWork().getRelativeLocation()).normalize();
            if (!workDir.startsWith(projectRoot) || workDir.equals(projectRoot)) {
                log.warn("工作记忆目录不在项目内，已跳过: workDir={}", workDir);
                return;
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
        } catch (Exception error) {
            log.warn("写入工作记忆失败: executionId={}, reason={}", executionId, error.getMessage());
        }
    }

    private void persistProjectWikis(Workspace workspace, List<MemoryDistillationPrompt.ProjectWikiEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return;
        }
        int created = 0;
        for (MemoryDistillationPrompt.ProjectWikiEntry entry : entries) {
            if (entry == null || entry.wikiName() == null || entry.wikiName().isBlank()) {
                continue;
            }
            List<MemoryDistillationPrompt.DistilledItem> items = grounded(entry.entries(), "wiki " + entry.wikiName());
            if (items.isEmpty()) {
                continue;
            }
            try {
                MemoryWikiManager manager = wikiManagers.getObject();
                manager.loadWikis(workspace);
                String targetName = entry.wikiName().strip();
                boolean exists = manager.getWikis().contains(targetName);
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
                compactionService.compactWikiIfOverLimit(workspace, manager, outcome.wikiName());
            } catch (Exception error) {
                log.warn("旁路沉淀项目 wiki 失败: wikiName={}, reason={}", entry.wikiName(), error.getMessage());
            }
        }
    }

    private void persistUserMemories(List<MemoryDistillationPrompt.DistilledItem> items) {
        List<MemoryDistillationPrompt.DistilledItem> validItems = grounded(items, "用户长期记忆");
        if (validItems.isEmpty()) {
            return;
        }
        try {
            userMemoryStore.write(formatBullets(validItems), true);
            compactionService.compactUserMemoryIfOverLimit(userMemoryStore);
        } catch (IOException error) {
            log.warn("旁路沉淀用户长期记忆失败: reason={}", error.getMessage());
        }
    }

    /** 只保留正文与来源都齐全的条目，被丢掉的按组计数告警，便于发现模型在硬凑。 */
    private List<MemoryDistillationPrompt.DistilledItem> grounded(List<MemoryDistillationPrompt.DistilledItem> items,
                                                                 String scope) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        List<MemoryDistillationPrompt.DistilledItem> valid = new ArrayList<>();
        int dropped = 0;
        for (MemoryDistillationPrompt.DistilledItem item : items) {
            if (item != null && item.grounded()) {
                valid.add(new MemoryDistillationPrompt.DistilledItem(item.text().strip(), item.evidence().strip()));
            } else if (item != null) {
                dropped++;
            }
        }
        if (dropped > 0) {
            log.warn("旁路沉淀丢弃无来源条目: scope={}, dropped={}", scope, dropped);
        }
        return List.copyOf(valid);
    }

    private String headings(String body) {
        if (body == null || body.isBlank()) {
            return "（空）";
        }
        List<String> heads = body.lines()
                .filter(line -> line.startsWith("#"))
                .map(line -> line.replaceAll("^#+\\s*", "").strip())
                .filter(head -> !head.isEmpty())
                .limit(MAX_OUTLINE_HEADINGS)
                .map(head -> head.length() > MAX_OUTLINE_HEADING_CHARS
                        ? head.substring(0, MAX_OUTLINE_HEADING_CHARS) + "…" : head)
                .toList();
        return heads.isEmpty() ? "（无小节标题）" : String.join(" / ", heads);
    }

    private boolean hasWorkContent(MemoryDistillationPrompt.WorkEntry work) {
        return hasGrounded(work.facts()) || hasGrounded(work.corrections()) || hasGrounded(work.pending());
    }

    private boolean hasGrounded(List<MemoryDistillationPrompt.DistilledItem> items) {
        return items != null && items.stream().anyMatch(item -> item != null && item.grounded());
    }

    private String formatWorkSection(String executionId, MemoryDistillationPrompt.WorkEntry work) {
        StringBuilder sb = new StringBuilder();
        String title = work.title() == null || work.title().isBlank() ? "会话工作记录" : work.title().strip();
        sb.append("## ").append(title).append("（执行 ").append(executionId).append("）\n");
        appendSubList(sb, "客观事实", work.facts());
        appendSubList(sb, "用户纠偏", work.corrections());
        appendSubList(sb, "待办与阻塞", work.pending());
        return sb.toString().stripTrailing() + "\n";
    }

    private void appendSubList(StringBuilder sb, String label, List<MemoryDistillationPrompt.DistilledItem> items) {
        if (!hasGrounded(items)) return;
        sb.append("- ").append(label).append("：\n");
        for (MemoryDistillationPrompt.DistilledItem item : items) {
            if (item != null && item.grounded()) {
                sb.append("  - ").append(item.text().strip()).append('\n');
            }
        }
    }

    private String formatBullets(List<MemoryDistillationPrompt.DistilledItem> items) {
        StringBuilder sb = new StringBuilder();
        for (MemoryDistillationPrompt.DistilledItem item : items) {
            if (!sb.isEmpty()) sb.append('\n');
            sb.append("- ").append(item.text().strip());
        }
        return sb.toString();
    }

    private String stripExtension(String wikiName) {
        int slash = wikiName.lastIndexOf('/');
        String base = slash >= 0 ? wikiName.substring(slash + 1) : wikiName;
        return base.endsWith(".md") ? base.substring(0, base.length() - 3) : base;
    }
}
