package com.summit.lx.git;

import com.summit.lx.git.domain.model.GitCommitDetail;
import com.summit.lx.git.domain.model.GitCommitFile;
import com.summit.lx.git.infrastructure.parse.GitCommitDetailParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 提交详情解析：二进制行数记法与 numstat / name-status 数量不一致时的按路径合并。
 */
class GitCommitDetailParserTest {

    private static final String HEADER = String.join("\u001f",
            "c5164ec3195dd2600516145c9c7fb17025d018da", "c5164ec", "rename and add", "Probe",
            "probe@example.com", "2026-12-29T19:20:09+08:00", "1e2b1e5acfe60614e6e7c18f7b62831c7841fd3e", "");

    @Test
    void binaryNumstatCountsAreZero() {
        String numstat = "12\t4\tsrc/Main.java\u0000-\t-\tlogo.png\u0000";
        String nameStatus = "M\u0000src/Main.java\u0000A\u0000logo.png\u0000";

        GitCommitDetail detail = GitCommitDetailParser.parse(HEADER, numstat, nameStatus);

        assertEquals(2, detail.files().size());
        GitCommitFile text = detail.files().get(0);
        assertEquals(12, text.additions());
        assertEquals(4, text.deletions());
        assertEquals("M", text.status());
        GitCommitFile binary = detail.files().get(1);
        assertEquals("logo.png", binary.path());
        assertEquals(0, binary.additions());
        assertEquals(0, binary.deletions());
        assertEquals("A", binary.status());
    }

    @Test
    void filesAreMergedByPathWhenNameStatusCoversFewerEntries() {
        String numstat = "1\t1\ta.txt\u00001\t0\tb.txt\u0000";
        String nameStatus = "M\u0000a.txt\u0000";

        GitCommitDetail detail = GitCommitDetailParser.parse(HEADER, numstat, nameStatus);

        assertEquals("a.txt", detail.files().get(0).path());
        assertEquals("M", detail.files().get(0).status());
        assertEquals("b.txt", detail.files().get(1).path());
        assertNull(detail.files().get(1).status(), "缺类型的文件不能借用别的文件的状态");
    }
}
