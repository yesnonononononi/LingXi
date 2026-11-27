package com.summit.dp.workflow.infrastructure.memory;

import com.summit.dp.shared.utils.TokenEstimatorTestSupport;
import com.summit.dp.workspace.application.convert.LingXiWorkspaceSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class UserMemoryLoaderTest {

    @TempDir
    Path tempDir;

    @Test
    void loadsUserMemoryAcrossProjectsEvenWithoutWorkspace() throws Exception {
        Path memoryFile = tempDir.resolve("user/memory.md");
        Files.createDirectories(memoryFile.getParent());
        Files.writeString(memoryFile, "- 优先用中文回答\n- 不要跑全量测试\n", StandardCharsets.UTF_8);

        UserMemoryLoader loader = loader(memoryFile, 3000);

        List<String> withoutWorkspace = loader.load(null);
        List<String> withWorkspace = loader.load(new LingXiWorkspaceSpec("local", tempDir.toString(), Map.of()));
        assertEquals(1, withoutWorkspace.size());
        assertEquals(withoutWorkspace, withWorkspace);
        assertTrue(withoutWorkspace.get(0).contains("### 用户长期记忆（memory.md）"));
        assertTrue(withoutWorkspace.get(0).contains("优先用中文回答"));
    }

    @Test
    void missingOrEmptyFileReturnsEmptyList() throws Exception {
        Path missing = tempDir.resolve("missing/memory.md");
        assertTrue(loader(missing, 3000).load(null).isEmpty());

        Files.createDirectories(missing.getParent());
        Files.writeString(missing, "   \n", StandardCharsets.UTF_8);
        assertTrue(loader(missing, 3000).load(null).isEmpty());
    }

    @Test
    void overLimitMemoryIsTruncatedByLinesWithoutDynamicTokenNumbers() throws Exception {
        Path memoryFile = tempDir.resolve("user/memory.md");
        Files.createDirectories(memoryFile.getParent());
        Files.writeString(memoryFile,
                "第一条规则：保持简洁\n第二条规则：按行截断不要切断\n第三条规则：这一行会超出预算被截掉\n",
                StandardCharsets.UTF_8);

        List<String> loaded = loader(memoryFile, 32).load(null);
        assertEquals(1, loaded.size());
        String body = loaded.get(0);
        assertTrue(body.contains("第一条规则：保持简洁"), body);
        assertFalse(body.contains("第三条规则"), body);
        assertTrue(body.contains("【已截断】用户长期记忆超过 32 token 上限"), body);
        assertTrue(body.contains("24 token 以内（低水位目标）"), body);
        assertFalse(body.contains("totalTokens"), body);
    }

    private UserMemoryLoader loader(Path memoryFile, int maxTokens) {
        MemorySettings settings = new MemorySettings();
        settings.getUser().setLocation(memoryFile.toString());
        settings.getUser().setMaxTokens(maxTokens);
        UserMemoryStore store = new UserMemoryStore(settings);
        return new UserMemoryLoader(store, TokenEstimatorTestSupport.charCount());
    }
}
