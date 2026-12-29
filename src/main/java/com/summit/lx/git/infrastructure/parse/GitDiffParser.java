package com.summit.lx.git.infrastructure.parse;

/**
 * 从补丁文本统计增删行数并识别二进制差异。
 */
public final class GitDiffParser {

    private GitDiffParser() {
    }

    /**
     * 统计补丁的新增与删除行数。
     *
     * <p>只看差异行：以 {@code +}/{@code -} 开头且不是 {@code +++}/{@code ---} 文件头的行。</p>
     *
     * @param patch 补丁文本
     * @return 新增行数与删除行数
     */
    public static PatchStats count(String patch) {
        int additions = 0;
        int deletions = 0;
        for (String line : patch.split("\n")) {
            if (line.startsWith("+++") || line.startsWith("---")) {
                continue;
            }
            if (line.startsWith("+")) {
                additions++;
            } else if (line.startsWith("-")) {
                deletions++;
            }
        }
        return new PatchStats(additions, deletions);
    }

    /**
     * 判断补丁是否为二进制差异。
     *
     * @param patch 补丁文本
     * @return git 是否以二进制方式表达了这次差异
     */
    public static boolean isBinary(String patch) {
        return patch.contains("GIT binary patch") || patch.contains("Binary files ");
    }

    /**
     * 补丁的行数统计。
     *
     * @param additions 新增行数
     * @param deletions 删除行数
     */
    public record PatchStats(int additions, int deletions) {
    }
}
