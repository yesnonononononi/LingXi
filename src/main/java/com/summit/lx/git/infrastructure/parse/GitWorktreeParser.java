package com.summit.lx.git.infrastructure.parse;

import com.summit.lx.git.domain.model.GitWorktree;

import java.util.ArrayList;
import java.util.List;

/**
 * 解析 {@code git worktree list --porcelain} 的输出。
 *
 * <p>输出按空行分块，第一块即主工作树。</p>
 */
public final class GitWorktreeParser {

    private GitWorktreeParser() {
    }

    /**
     * 解析工作树列表。
     *
     * @param raw {@code git worktree list --porcelain} 的输出
     * @return 工作树条目，主工作树在最前
     */
    public static List<GitWorktree> parse(String raw) {
        List<GitWorktree> items = new ArrayList<>();
        Block block = new Block();
        for (String line : raw.split("\n")) {
            if (line.isBlank()) {
                block.addTo(items);
                block = new Block();
                continue;
            }
            block.read(line);
        }
        block.addTo(items);
        return items;
    }

    /** 单块累积器：逐行读取一个工作树的属性，结束时落成条目。 */
    private static final class Block {

        private String path;
        private String head;
        private String branch;
        private boolean detached;
        private boolean bare;
        private boolean locked;
        private boolean prunable;
        private String lockReason;
        private String pruneReason;

        private void read(String line) {
            if (line.startsWith("worktree ")) {
                path = line.substring("worktree ".length());
            } else if (line.startsWith("HEAD ")) {
                head = line.substring("HEAD ".length());
            } else if (line.startsWith("branch ")) {
                branch = shortRef(line.substring("branch ".length()));
            } else if (line.equals("detached")) {
                detached = true;
            } else if (line.equals("bare")) {
                bare = true;
            } else if (line.startsWith("locked")) {
                locked = true;
                lockReason = reason(line);
            } else if (line.startsWith("prunable")) {
                prunable = true;
                pruneReason = reason(line);
            }
        }

        private void addTo(List<GitWorktree> items) {
            if (path != null) {
                items.add(new GitWorktree(path, head, branch, detached, bare, items.isEmpty(),
                        locked, lockReason, prunable, pruneReason));
            }
        }

        /** 关键字后面可选的说明文字。 */
        private static String reason(String line) {
            int space = line.indexOf(' ');
            return space < 0 ? null : line.substring(space + 1);
        }

        private static String shortRef(String ref) {
            return ref.startsWith("refs/heads/") ? ref.substring("refs/heads/".length()) : ref;
        }
    }
}
