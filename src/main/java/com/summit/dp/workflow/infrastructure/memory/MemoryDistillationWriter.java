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
import java.util.List;

/**
 * 旁路记忆沉淀落盘器：将结构化 JSON 结果分别写入工作记忆、项目 wiki 与用户长期记忆，
 * 并在用户记忆 / 项目 wiki 写入超限时触发最多 1 次精简。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryDistillationWriter {

    private final UserMemoryStore userMemoryStore;
    private final ObjectProvider<MemoryWikiManager> wikiManagers;
    private final MemoryCompactionService compactionService;
    private final MemorySettings settings;

    public String readUserMemory() {
        return userMemoryStore.read();
    }

    public List<String> listProjectWikis(Workspace workspace) {
        if (workspace == null) {
            return List.of();
        }
        try {
            MemoryWikiManager manager = wikiManagers.getObject();
            manager.loadWikis(workspace);
            return manager.getWikis();
        } catch (Exception error) {
            log.warn("加载项目 wiki 列表失败，按空目录继续: workDir={}, reason={}",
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
        for (MemoryDistillationPrompt.ProjectWikiEntry entry : entries) {
            if (entry == null || entry.wikiName() == null || entry.wikiName().isBlank()
                    || entry.entries() == null || entry.entries().isEmpty()) {
                continue;
            }
            List<String> validItems = entry.entries().stream()
                    .filter(item -> item != null && !item.isBlank())
                    .map(String::strip)
                    .toList();
            if (validItems.isEmpty()) {
                continue;
            }
            try {
                MemoryWikiManager manager = wikiManagers.getObject();
                manager.loadWikis(workspace);
                String targetName = entry.wikiName().strip();
                boolean exists = manager.getWikis().contains(targetName);
                String bulletBlock = formatBullets(validItems);
                String content = exists
                        ? "\n\n## 自动沉淀（" + LocalDate.now(ZoneId.systemDefault()) + "）\n" + bulletBlock
                        : "# " + stripExtension(targetName) + "\n\n" + bulletBlock;
                MemoryWikiManager.WriteMode mode = exists
                        ? MemoryWikiManager.WriteMode.APPEND
                        : MemoryWikiManager.WriteMode.CREATE;
                MemoryWikiManager.WriteOutcome outcome = manager.writeWiki(workspace, targetName, mode, content);
                compactionService.compactWikiIfOverLimit(workspace, manager, outcome.wikiName());
            } catch (Exception error) {
                log.warn("旁路沉淀项目 wiki 失败: wikiName={}, reason={}", entry.wikiName(), error.getMessage());
            }
        }
    }

    private void persistUserMemories(List<String> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        List<String> validItems = items.stream()
                .filter(item -> item != null && !item.isBlank())
                .map(String::strip)
                .toList();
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

    private boolean hasWorkContent(MemoryDistillationPrompt.WorkEntry work) {
        return hasNonBlank(work.facts()) || hasNonBlank(work.corrections()) || hasNonBlank(work.pending());
    }

    private boolean hasNonBlank(List<String> items) {
        return items != null && items.stream().anyMatch(item -> item != null && !item.isBlank());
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

    private void appendSubList(StringBuilder sb, String label, List<String> items) {
        if (!hasNonBlank(items)) return;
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
