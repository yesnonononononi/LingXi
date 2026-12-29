package com.summit.lx.git.infrastructure.parse;

import com.summit.lx.git.domain.model.GitChange;
import com.summit.lx.git.domain.model.GitStatus;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 解析 {@code git status --porcelain=v2 --branch -uall} 的输出。
 *
 * <p>冲突条目（{@code u} 行）只标 {@code conflicted}：它既不在暂存区、也不属于普通的未暂存改动，
 * 交给前端单独提示。</p>
 */
public final class GitStatusParser {

    private static final String DETACHED = "(detached)";
    private static final String INITIAL = "(initial)";

    private GitStatusParser() {
    }

    /**
     * 解析状态输出。
     *
     * @param raw      {@code git status --porcelain=v2 --branch -uall} 的原始输出
     * @param repoRoot 仓库根目录
     * @return 状态快照
     */
    public static GitStatus parse(String raw, Path repoRoot) {
        String branch = null;
        String headOid = null;
        boolean detached = false;
        String upstream = null;
        int ahead = 0;
        int behind = 0;
        boolean hasConflicts = false;
        List<GitChange> entries = new ArrayList<>();

        for (String line : raw.split("\n")) {
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("# ")) {
                String[] header = line.substring(2).split(" ", 2);
                String value = header.length > 1 ? header[1].trim() : "";
                switch (header[0]) {
                    case "branch.oid" -> headOid = INITIAL.equals(value) ? null : value;
                    case "branch.head" -> {
                        if (DETACHED.equals(value)) {
                            detached = true;
                        } else {
                            branch = value;
                        }
                    }
                    case "branch.upstream" -> upstream = value;
                    case "branch.ab" -> {
                        String[] counts = value.split(" ");
                        for (String count : counts) {
                            if (count.startsWith("+")) {
                                ahead = Integer.parseInt(count.substring(1));
                            } else if (count.startsWith("-")) {
                                behind = Integer.parseInt(count.substring(1));
                            }
                        }
                    }
                    default -> {
                        // 其它头字段（stash 数量等）与本次解析无关。
                    }
                }
            } else if (line.startsWith("1 ")) {
                entries.add(ordinary(line.split(" ", 9)));
            } else if (line.startsWith("2 ")) {
                entries.add(renamed(line.split(" ", 10)));
            } else if (line.startsWith("u ")) {
                hasConflicts = true;
                entries.add(conflicted(line.split(" ", 11)));
            } else if (line.startsWith("? ")) {
                entries.add(new GitChange(line.substring(2), null, "?", "?", false, false, true, false));
            }
        }
        return new GitStatus(true, posix(repoRoot), branch, headOid, detached, upstream, ahead, behind,
                hasConflicts, entries);
    }

    /** {@code 1 <XY> <sub> <mH> <mI> <mW> <hH> <hI> <path>} */
    private static GitChange ordinary(String[] fields) {
        String xy = fields[1];
        return change(fields[8], null, xy.charAt(0), xy.charAt(1), false);
    }

    /** {@code 2 <XY> <sub> ... <X><score> <path>\t<origPath>} */
    private static GitChange renamed(String[] fields) {
        String xy = fields[1];
        String[] paths = fields[9].split("\t", 2);
        return change(paths[0], paths.length > 1 ? paths[1] : null, xy.charAt(0), xy.charAt(1), false);
    }

    /** {@code u <XY> <sub> <m1> <m2> <m3> <mW> <h1> <h2> <h3> <path>} */
    private static GitChange conflicted(String[] fields) {
        String xy = fields[1];
        return new GitChange(fields[10], null, String.valueOf(xy.charAt(0)), String.valueOf(xy.charAt(1)),
                false, false, false, true);
    }

    private static GitChange change(String path, String originalPath, char index, char worktree, boolean conflicted) {
        return new GitChange(path, originalPath, String.valueOf(index), String.valueOf(worktree),
                index != '.', worktree != '.', false, conflicted);
    }

    private static String posix(Path path) {
        return path.toString().replace('\\', '/');
    }
}
