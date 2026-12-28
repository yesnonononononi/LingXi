package com.summit.lx.workflow.infrastructure.memory;

import com.summit.lx.shared.model.ModelHeaderTemplates;
import com.summit.lx.shared.utils.TokenEstimatorTestSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 精简结果的保留语义：精简后仍超限也必须写回精简结果，只有产物不合格才保留原文。
 *
 * <p>估算器用「1 字符 = 1 token」的确定性实现，直接按字符数构造超限边界。</p>
 */
class MemoryCompactionServiceTest {

    @TempDir
    Path temporary;

    @Test
    void compactTargetIsTheLowWatermarkOfUpperLimit() {
        MemorySettings settings = new MemorySettings();
        assertEquals(2250, settings.compactTargetTokens(3000));
        assertEquals(24, settings.compactTargetTokens(32));
        assertEquals(15, settings.compactTargetTokens(20));
        assertEquals(0, settings.compactTargetTokens(0));
    }

    @Test
    void userMemoryKeepsCompactedResultEvenWhenStillOverLimit() throws IOException {
        MemorySettings settings = settings("memory.md", 30);
        Path file = temporary.resolve("user/memory.md");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "甲".repeat(48), StandardCharsets.UTF_8);

        CompactModelClient client = mock(CompactModelClient.class);
        when(client.chat(any(), anyString(), anyString(), any())).thenReturn(Optional.of("乙".repeat(35)));
        MemoryCompactionService service = service(client, settings);

        MemoryCompactionService.CompactionOutcome outcome =
                service.compactUserMemoryIfOverLimit(new UserMemoryStore(settings),
                ModelHeaderTemplates.HeaderContext.EMPTY);

        assertTrue(outcome.attempted());
        assertTrue(outcome.compacted());
        assertEquals(35, outcome.finalTokens());
        assertEquals("乙".repeat(35), Files.readString(file, StandardCharsets.UTF_8));
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(client, times(1)).chat(any(), prompt.capture(), anyString(), any());
        assertTrue(prompt.getValue().contains("high-watermark limit of 30 tokens"), prompt.getValue());
        assertTrue(prompt.getValue().contains("under 22 tokens (low-watermark target)"), prompt.getValue());
    }

    @Test
    void userMemoryKeepsOriginalWhenCompactedResultIsNotShorter() throws IOException {
        MemorySettings settings = settings("memory.md", 30);
        Path file = temporary.resolve("user/memory.md");
        Files.createDirectories(file.getParent());
        String original = "甲".repeat(100);
        Files.writeString(file, original, StandardCharsets.UTF_8);

        CompactModelClient client = mock(CompactModelClient.class);
        when(client.chat(any(), anyString(), anyString(), any())).thenReturn(Optional.of("乙".repeat(120)));
        MemoryCompactionService service = service(client, settings);

        MemoryCompactionService.CompactionOutcome outcome =
                service.compactUserMemoryIfOverLimit(new UserMemoryStore(settings),
                ModelHeaderTemplates.HeaderContext.EMPTY);

        assertTrue(outcome.attempted());
        assertEquals(false, outcome.compacted());
        assertEquals(original, Files.readString(file, StandardCharsets.UTF_8));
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
}
