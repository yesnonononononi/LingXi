package com.summit.lx.git.infrastructure.parse;

import java.util.ArrayList;
import java.util.List;

/**
 * 解析 {@code git diff --name-status -z <baseRef>} 的输出，提取相对基线引用的变更文件列表。
 *
 * <p>采用 {@code -z}（NUL 分隔）避免文件名含空格或制表符时产生歧义：
 * 普通条目为 {@code <status>\0<path>\0}；改名/复制条目（{@code R...} / {@code C...}）为
 * {@code <status>\0<oldPath>\0<newPath>\0}。</p>
 */
public final class GitNameStatusParser {

    private GitNameStatusParser() {
    }

    /**
     * 解析 NUL 分隔的 {@code --name-status -z} 输出。
     *
     * @param raw 原始输出
     * @return 变更条目列表
     */
    public static List<Entry> parseZ(String raw) {
        List<Entry> entries = new ArrayList<>();
        if (raw == null || raw.isEmpty()) {
            return entries;
        }
        String[] tokens = raw.split("\0", -1);
        int index = 0;
        while (index < tokens.length) {
            String statusToken = tokens[index++];
            if (statusToken.isEmpty()) {
                continue;
            }
            char code = statusToken.charAt(0);
            if (code == 'R' || code == 'C') {
                if (index + 1 >= tokens.length) {
                    break;
                }
                String oldPath = tokens[index++];
                String newPath = tokens[index++];
                if (!newPath.isEmpty()) {
                    entries.add(new Entry(String.valueOf(code), normalize(newPath),
                            oldPath.isEmpty() ? null : normalize(oldPath)));
                }
            } else {
                if (index >= tokens.length) {
                    break;
                }
                String path = tokens[index++];
                if (!path.isEmpty()) {
                    entries.add(new Entry(String.valueOf(code), normalize(path), null));
                }
            }
        }
        return entries;
    }

    private static String normalize(String path) {
        return path.replace('\\', '/');
    }

    /**
     * 单条 name-status 记录。
     *
     * @param status       单字符状态（{@code A}/{@code M}/{@code D}/{@code R}/{@code C} 等）
     * @param path         当前 POSIX 相对路径
     * @param originalPath 改名或复制前的路径，其余情形为 {@code null}
     */
    public record Entry(String status, String path, String originalPath) {
    }
}
