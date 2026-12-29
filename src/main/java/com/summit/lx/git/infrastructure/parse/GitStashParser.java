package com.summit.lx.git.infrastructure.parse;

import com.summit.lx.git.domain.model.GitStash;

import java.util.ArrayList;
import java.util.List;

/**
 * 解析 {@code git stash list --format=%gd%x1f%s%x1f%H} 的输出。
 */
public final class GitStashParser {

    /** 每条 stash 一行：引用、描述、提交哈希。 */
    public static final String FORMAT = "%gd%x1f%s%x1f%H";

    private static final String SEPARATOR = "\u001f";

    private GitStashParser() {
    }

    /**
     * 解析 stash 列表。
     *
     * @param raw {@code git stash list --format=...} 的输出
     * @return stash 条目
     */
    public static List<GitStash> parse(String raw) {
        List<GitStash> items = new ArrayList<>();
        for (String line : raw.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            String[] fields = line.split(SEPARATOR, -1);
            if (fields.length != 3) {
                continue;
            }
            items.add(new GitStash(fields[0], fields[1].isEmpty() ? null : fields[1], fields[2]));
        }
        return items;
    }
}
