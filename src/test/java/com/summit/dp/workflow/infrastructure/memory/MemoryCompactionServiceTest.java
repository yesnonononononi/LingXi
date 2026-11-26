package com.summit.dp.workflow.infrastructure.memory;

import com.summit.core.runtime.workspace.LocalWorkspaceBridge;
import com.summit.core.runtime.workspace.ShellType;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.dp.shared.utils.TokenEstimatorTestSupport;
import com.summit.dp.workflow.infrastructure.tools.memory.MemoryWikiIndexCache;
import com.summit.dp.workflow.infrastructure.tools.memory.MemoryWikiManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 精简结果的保留语义：精简后仍超限也必须写回精简结果，只有产物不合格才保留原文。
 *
 * <p>估算器用「1 字符 = 1 token」的确定性实现，直接按字符数构造超限边界。</p>
 */
class MemoryCompactionServiceTest {

    @TempDir
    Path temporary;

    @Test
    void userMemoryKeepsCompactedResultEvenWhenStillOverLimit() throws IOException {
        MemorySettings settings = settings("memory.md", 30);
        Path file = temporary.resolve("user/memory.md");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "甲".repeat(48), StandardCharsets.UTF_8);

        CompactModelClient client = mock(CompactModelClient.class);
        when(client.chat(anyString(), anyString())).thenReturn(Optional.of("乙".repeat(35)));
        MemoryCompactionService service = service(client, settings);

        MemoryCompactionService.CompactionOutcome outcome =
                service.compactUserMemoryIfOverLimit(new UserMemoryStore(settings));

        assertTrue(outcome.attempted());
        assertTrue(outcome.compacted());
        assertEquals(35, outcome.finalTokens());
        assertEquals("乙".repeat(35), Files.readString(file, StandardCharsets.UTF_8));
        verify(client, times(1)).chat(anyString(), anyString());
    }

    @Test
    void userMemoryKeepsOriginalWhenCompactedResultIsNotShorter() throws IOException {
        MemorySettings settings = settings("memory.md", 30);
        Path file = temporary.resolve("user/memory.md");
        Files.createDirectories(file.getParent());
        String original = "甲".repeat(100);
        Files.writeString(file, original, StandardCharsets.UTF_8);

        CompactModelClient client = mock(CompactModelClient.class);
        when(client.chat(anyString(), anyString())).thenReturn(Optional.of("乙".repeat(120)));
        MemoryCompactionService service = service(client, settings);

        MemoryCompactionService.CompactionOutcome outcome =
                service.compactUserMemoryIfOverLimit(new UserMemoryStore(settings));

        assertTrue(outcome.attempted());
        assertEquals(false, outcome.compacted());
        assertEquals(original, Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void wikiKeepsCompactedResultAndBacksUpOriginalWhenStillOverLimit() throws IOException {
        MemorySettings settings = settings("memory.md", 30);
        Workspace workspace = workspace(temporary);
        MemoryWikiManager manager = new MemoryWikiManager(".lingxi/memory/wiki", new MemoryWikiIndexCache(), 30);
        Path wiki = temporary.resolve(".lingxi/memory/wiki/记忆系统.md");
        Files.createDirectories(wiki.getParent());
        String original = "甲".repeat(48);
        Files.writeString(wiki, original, StandardCharsets.UTF_8);
        manager.loadWikis(workspace);

        CompactModelClient client = mock(CompactModelClient.class);
        when(client.chat(anyString(), anyString())).thenReturn(Optional.of("乙".repeat(35)));
        MemoryCompactionService service = service(client, settings);

        MemoryCompactionService.CompactionOutcome outcome =
                service.compactWikiIfOverLimit(workspace, manager, "记忆系统.md");

        assertTrue(outcome.attempted());
        assertTrue(outcome.compacted());
        assertEquals(35, outcome.finalTokens());
        assertEquals("乙".repeat(35), Files.readString(wiki, StandardCharsets.UTF_8));
        String backup = Files.readString(temporary.resolve(".lingxi/memory/.backup/记忆系统.md.bak"),
                StandardCharsets.UTF_8);
        assertEquals(original, backup);
        verify(client, times(1)).chat(anyString(), anyString());
    }

    private MemoryCompactionService service(CompactModelClient client, MemorySettings settings) {
        return new MemoryCompactionService(client, TokenEstimatorTestSupport.charCount(), settings);
    }

    private MemorySettings settings(String fileName, int maxTokens) {
        MemorySettings settings = new MemorySettings();
        settings.getUser().setLocation(temporary.resolve("user").resolve(fileName).toString());
        settings.getUser().setMaxTokens(maxTokens);
        return settings;
    }

    private Workspace workspace(Path root) {
        Workspace workspace = mock(Workspace.class);
        when(workspace.workDir()).thenReturn(root.toString());
        when(workspace.resolve(anyString())).thenAnswer(invocation -> root.resolve((String) invocation.getArgument(0)));
        when(workspace.bridge()).thenReturn(new LocalWorkspaceBridge(ShellType.POWERSHELL));
        return workspace;
    }
}
