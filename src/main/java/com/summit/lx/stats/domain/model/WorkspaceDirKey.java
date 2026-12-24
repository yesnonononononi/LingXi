package com.summit.lx.stats.domain.model;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Locale;

/**
 * 工作区目录在统计口径里的两种形态：展示形态与分桶键。
 *
 * <p><b>为什么要分两种</b>：账本里的 {@code workspace_cwd} 抄自 {@code session.cwd}，
 * 工作区名映射来自 {@code workspaces.json} 的 {@code hostDir}，两处写法可能不同
 * （尾斜杠、{@code ..}、Windows 盘符大小写）。直接用原串比较，同一个目录会被拆成多条，
 * 并且反查不到工作区名；而把折叠后的键拿去展示，用户会看到一条被改成小写的路径。</p>
 */
public final class WorkspaceDirKey {

    private WorkspaceDirKey() {
    }

    /**
     * 展示形态：消掉尾斜杠与 {@code ..}，保留原大小写。
     *
     * @param dir 目录串；为 {@code null} 时返回 {@code null}
     * @return 归一后的目录，非法路径原样返回（坏数据不该让整个统计页打不开）
     */
    public static String display(String dir) {
        if (dir == null) {
            return null;
        }
        String trimmed = dir.trim();
        try {
            return Path.of(trimmed).normalize().toString();
        } catch (InvalidPathException malformed) {
            return trimmed;
        }
    }

    /**
     * 分桶键：展示形态再按平台语义折叠大小写。
     *
     * <p>Windows 上 {@code D:\Code} 与 {@code d:\code} 是同一个目录，只有折叠后才能落进同一个桶；
     * 盘符/路径分隔符由 {@link Path} 自己归一，不在这里另写一套规则。</p>
     *
     * @param dir 目录串；为 {@code null} 时返回 {@code null}
     * @return 分桶键
     */
    public static String bucketKey(String dir) {
        String normalized = display(dir);
        if (normalized == null) {
            return null;
        }
        return isWindows() ? normalized.toLowerCase(Locale.ROOT) : normalized;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }
}
