package com.summit.lx.git.infrastructure.parse;

import com.summit.lx.git.domain.model.GitLogEntry;

import java.util.ArrayList;
import java.util.List;

/**
 * 解析 {@code git log --format=<字段分隔>} 的提交历史输出。
 */
public final class GitLogParser {

    /** 每条提交一行，字段以 0x1f 分隔。 */
    public static final String FORMAT = "%H%x1f%h%x1f%s%x1f%an%x1f%ae%x1f%aI";

    private static final String SEPARATOR = "\u001f";

    private GitLogParser() {
    }

    /**
     * 解析提交历史。
     *
     * @param raw {@code git log --format=...} 的输出
     * @return 提交条目，顺序与 git 输出一致
     */
    public static List<GitLogEntry> parse(String raw) {
        List<GitLogEntry> items = new ArrayList<>();
        for (String line : raw.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            String[] fields = line.split(SEPARATOR, -1);
            if (fields.length != 6) {
                continue;
            }
            items.add(new GitLogEntry(fields[0], fields[1], fields[2], fields[3], fields[4], fields[5]));
        }
        return items;
    }
}
