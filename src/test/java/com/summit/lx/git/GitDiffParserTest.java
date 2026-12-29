package com.summit.lx.git;

import com.summit.lx.git.infrastructure.parse.GitDiffParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 补丁行数统计与二进制识别：hunk 内的 {@code ++}/{@code --} 内容要计入，文本里出现二进制字样不算二进制。
 */
class GitDiffParserTest {

    @Test
    void countsContentLinesThatLookLikeFileHeaders() {
        String patch = """
                diff --git a/src/Demo.java b/src/Demo.java
                index 1111111..2222222 100644
                --- a/src/Demo.java
                +++ b/src/Demo.java
                @@ -1,3 +1,3 @@
                -    --i;
                +    ++i;
                 keep
                """;

        GitDiffParser.PatchStats stats = GitDiffParser.count(patch);

        assertEquals(1, stats.additions());
        assertEquals(1, stats.deletions());
    }

    @Test
    void binaryIsOnlyRecognisedFromGitMarkerLines() {
        String textPatch = """
                diff --git a/src/Probe.java b/src/Probe.java
                --- a/src/Probe.java
                +++ b/src/Probe.java
                @@ -1 +1 @@
                -    private static final String MARK = "Binary files a/x and b/x differ";
                +    private static final String MARK = "GIT binary patch";
                """;

        assertFalse(GitDiffParser.isBinary(textPatch), "文本差异里的同名字样不能当二进制");
        assertTrue(GitDiffParser.isBinary(
                "diff --git a/logo.png b/logo.png\nBinary files a/logo.png and b/logo.png differ\n"));
        assertTrue(GitDiffParser.isBinary("diff --git a/logo.png b/logo.png\nGIT binary patch\n"));
    }
}
