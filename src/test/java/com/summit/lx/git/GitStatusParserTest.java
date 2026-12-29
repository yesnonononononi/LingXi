package com.summit.lx.git;

import com.summit.lx.git.domain.model.GitChange;
import com.summit.lx.git.domain.model.GitStatus;
import com.summit.lx.git.infrastructure.parse.GitStatusParser;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * porcelain v2 状态输出解析：分支头、普通改动、改名、未跟踪与冲突。
 */
class GitStatusParserTest {

    @Test
    void parsesBranchHeaderAndEveryEntryKind() {
        String raw = """
                # branch.oid 340625c1e0000000000000000000000000000000
                # branch.head main
                # branch.upstream origin/main
                # branch.ab +2 -1
                1 .M N... 100644 100644 100644 aaa aaa src/Main.java
                1 M. N... 100644 100644 100644 bbb bbb src/Staged.java
                2 R. N... 100644 100644 100644 ccc ccc R100 src/new name.java\tsrc/old name.java
                ? src/Untracked.java
                u UU N... 100644 100644 100644 100644 ddd ddd fff src/Conflict.java
                """;

        GitStatus status = GitStatusParser.parse(raw, Path.of("D:/repo"));

        assertTrue(status.isRepo());
        assertEquals("main", status.branch());
        assertEquals("340625c1e0000000000000000000000000000000", status.headOid());
        assertEquals("origin/main", status.upstream());
        assertEquals(2, status.ahead());
        assertEquals(1, status.behind());
        assertTrue(status.hasConflicts());
        assertEquals(5, status.entries().size());

        GitChange unstaged = status.entries().get(0);
        assertEquals("src/Main.java", unstaged.path());
        assertFalse(unstaged.staged());
        assertTrue(unstaged.unstaged());

        GitChange staged = status.entries().get(1);
        assertEquals("src/Staged.java", staged.path());
        assertTrue(staged.staged());
        assertFalse(staged.unstaged());

        GitChange renamed = status.entries().get(2);
        assertEquals("src/new name.java", renamed.path());
        assertEquals("src/old name.java", renamed.originalPath());
        assertTrue(renamed.staged());

        GitChange untracked = status.entries().get(3);
        assertEquals("src/Untracked.java", untracked.path());
        assertTrue(untracked.untracked());
        assertFalse(untracked.staged());

        assertTrue(status.entries().get(4).conflicted());
    }

    @Test
    void initialCommitHasNoHeadAndDetachedHeadHasNoBranch() {
        GitStatus initial = GitStatusParser.parse("# branch.oid (initial)\n# branch.head main\n", Path.of("D:/repo"));
        assertNull(initial.headOid());
        assertEquals("main", initial.branch());

        GitStatus detached = GitStatusParser.parse("# branch.oid abc123\n# branch.head (detached)\n", Path.of("D:/repo"));
        assertTrue(detached.detached());
        assertNull(detached.branch());
        assertEquals("abc123", detached.headOid());
    }
}
