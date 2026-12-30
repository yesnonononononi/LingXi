package com.summit.lx.git;

import com.summit.lx.git.infrastructure.parse.GitNameStatusParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code git diff --name-status -z} 解析测试：增删改、改名与含空格路径。
 */
class GitNameStatusParserTest {

    @Test
    void parsesOrdinaryAndRenamedEntries() {
        String raw = "M\0src/Main.java\0"
                + "A\0docs/new guide.md\0"
                + "D\0src/Old.java\0"
                + "R100\0src/before name.ts\0src/after name.ts\0";

        List<GitNameStatusParser.Entry> entries = GitNameStatusParser.parseZ(raw);

        assertEquals(4, entries.size());
        assertEquals(new GitNameStatusParser.Entry("M", "src/Main.java", null), entries.get(0));
        assertEquals(new GitNameStatusParser.Entry("A", "docs/new guide.md", null), entries.get(1));
        assertEquals(new GitNameStatusParser.Entry("D", "src/Old.java", null), entries.get(2));
        assertEquals("R", entries.get(3).status());
        assertEquals("src/after name.ts", entries.get(3).path());
        assertEquals("src/before name.ts", entries.get(3).originalPath());
        assertNull(entries.get(0).originalPath());
    }

    @Test
    void emptyInputReturnsEmptyList() {
        assertTrue(GitNameStatusParser.parseZ("").isEmpty());
        assertTrue(GitNameStatusParser.parseZ(null).isEmpty());
    }
}
