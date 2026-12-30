package com.summit.lx.git.infrastructure.parse;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 解析 {@code git diff --numstat -z} 的输出，提取每个文件的增删行数。
 *
 * <p>采用 {@code -z}（NUL 分隔）而非换行分隔，避免文件名含空格、制表符或 {@code =>} 时产生歧义：
 * 普通条目为 {@code <add>\t<del>\t<path>\0}；改名/复制条目为
 * {@code <add>\t<del>\t\0<oldPath>\0<newPath>\0}，二进制文件增删列为 {@code -}（记为 0）。</p>
 */
public final class GitNumstatParser {

    private GitNumstatParser() {
    }

    /**
     * 解析 NUL 分隔的 {@code git diff --numstat -z} 输出。
     *
     * @param raw 原始输出
     * @return POSIX 相对路径 → 增删行数（改名条目以新路径为键）
     */
    public static Map<String, GitDiffParser.PatchStats> parseZ(String raw) {
        Map<String, GitDiffParser.PatchStats> result = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) {
            return result;
        }
        String[] tokens = raw.split("\0", -1);
        int index = 0;
        while (index < tokens.length) {
            String token = tokens[index++];
            if (token.isEmpty()) {
                continue;
            }
            int firstTab = token.indexOf('\t');
            int secondTab = firstTab < 0 ? -1 : token.indexOf('\t', firstTab + 1);
            if (firstTab < 0 || secondTab < 0) {
                continue;
            }
            int additions = parseCount(token.substring(0, firstTab));
            int deletions = parseCount(token.substring(firstTab + 1, secondTab));
            String pathPart = token.substring(secondTab + 1);

            String targetPath;
            if (pathPart.isEmpty()) {
                // 改名/复制条目：空路径段后面紧跟 oldPath 与 newPath 两个 NUL 分隔段。
                if (index + 1 >= tokens.length) {
                    break;
                }
                index++; // 跳过 oldPath
                targetPath = tokens[index++];
            } else {
                targetPath = pathPart;
            }
            if (!targetPath.isEmpty()) {
                result.put(targetPath.replace('\\', '/'), new GitDiffParser.PatchStats(additions, deletions));
            }
        }
        return result;
    }

    private static int parseCount(String value) {
        if (value == null || value.isEmpty() || "-".equals(value)) {
            return 0;
        }
        try {
            return Math.max(0, Integer.parseInt(value.trim()));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
}
