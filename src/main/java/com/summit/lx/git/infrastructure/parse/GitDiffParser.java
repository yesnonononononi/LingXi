package com.summit.lx.git.infrastructure.parse;

/**
 * 从补丁文本统计增删行数并识别二进制差异。
 */
public final class GitDiffParser {

    private static final String HUNK_HEADER = "@@";
    private static final String FILE_HEADER = "diff --git ";
    private static final String BINARY_SUMMARY_PREFIX = "Binary files ";
    private static final String BINARY_SUMMARY_SUFFIX = " differ";
    private static final String BINARY_PATCH_MARKER = "GIT binary patch";

    private GitDiffParser() {
    }

    /**
     * 统计补丁的新增与删除行数。
     *
     * <p>只数 hunk 内的行：文件头里的 {@code ---}/{@code +++} 不算，而被删改的内容本身以
     * {@code -}/{@code +} 开头（例如删掉一行 {@code --x}、新增一行 {@code ++i}）必须计入 ——
     * 因此按「是否已进 hunk」判定，而不是按前缀排除。</p>
     *
     * @param patch 补丁文本
     * @return 新增行数与删除行数
     */
    public static PatchStats count(String patch) {
        int additions = 0;
        int deletions = 0;
        boolean inHunk = false;
        for (String line : patch.split("\n")) {
            if (line.startsWith(FILE_HEADER)) {
                inHunk = false;
                continue;
            }
            if (line.startsWith(HUNK_HEADER)) {
                inHunk = true;
                continue;
            }
            if (!inHunk) {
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
     * <p>只认 git 自己写出的两种二进制标记行：文本差异里出现同样字样时，该行会带 {@code +/-}
     * 前缀，不会被误判。</p>
     *
     * @param patch 补丁文本
     * @return git 是否以二进制方式表达了这次差异
     */
    public static boolean isBinary(String patch) {
        for (String line : patch.split("\n")) {
            if (line.equals(BINARY_PATCH_MARKER)) {
                return true;
            }
            if (line.startsWith(BINARY_SUMMARY_PREFIX) && line.endsWith(BINARY_SUMMARY_SUFFIX)) {
                return true;
            }
        }
        return false;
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
