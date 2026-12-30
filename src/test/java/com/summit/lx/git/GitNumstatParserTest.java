package com.summit.lx.git;

import com.summit.lx.git.infrastructure.parse.GitDiffParser;
import com.summit.lx.git.infrastructure.parse.GitNumstatParser;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code git diff --numstat -z} 解析测试：普通文件、二进制、含空格路径与改名条目。
 */
class GitNumstatParserTest {

    @Test
    void parsesOrdinaryBinarySpacesAndRenamedEntries() {
        String raw = "182\t41\tfrontend/src/components/chat/ChatInputBranchMenu.vue\0"
                + "-\t-\tassets/logo with space.png\0"
                + "12\t3\t\0src/old name.ts\0src/new name.ts\0";

        Map<String, GitDiffParser.PatchStats> stats = GitNumstatParser.parseZ(raw);

        assertEquals(3, stats.size());
        assertEquals(new GitDiffParser.PatchStats(182, 41),
                stats.get("frontend/src/components/chat/ChatInputBranchMenu.vue"));
        assertEquals(new GitDiffParser.PatchStats(0, 0), stats.get("assets/logo with space.png"));
        assertEquals(new GitDiffParser.PatchStats(12, 3), stats.get("src/new name.ts"));
    }

    @Test
    void emptyInputReturnsEmptyMap() {
        assertTrue(GitNumstatParser.parseZ("").isEmpty());
        assertTrue(GitNumstatParser.parseZ(null).isEmpty());
    }
}
