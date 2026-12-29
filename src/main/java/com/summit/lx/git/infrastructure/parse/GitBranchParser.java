package com.summit.lx.git.infrastructure.parse;

import com.summit.lx.git.domain.model.GitBranch;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析 {@code git branch --format=<tab 分隔字段>} 的输出。
 *
 * <p>{@code git branch --format} 不解释 {@code %x1f} 之类的转义，因此字段用真实制表符分隔
 * （分支名本身不含制表符）。远端仓库的符号引用 {@code origin/HEAD} 不属于分支，解析时剔除。</p>
 */
public final class GitBranchParser {

    /** 分支格式串：HEAD 标记、完整引用名、短名、提交、上游、上游进度。 */
    public static final String FORMAT = "%(HEAD)\t%(refname)\t%(refname:short)\t%(objectname)\t"
            + "%(upstream:short)\t%(upstream:track)";

    private static final Pattern AHEAD = Pattern.compile("ahead (\\d+)");
    private static final Pattern BEHIND = Pattern.compile("behind (\\d+)");

    private GitBranchParser() {
    }

    /**
     * 解析分支列表。
     *
     * @param raw {@code git branch --format=...} 的输出
     * @return 分支条目
     */
    public static List<GitBranch> parse(String raw) {
        List<GitBranch> items = new ArrayList<>();
        for (String line : raw.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            String[] fields = line.split("\t", -1);
            if (fields.length != 6 || !fields[1].startsWith("refs/")) {
                // 脱离头指针时 git 会插一条 `(HEAD detached at ...)` 伪条目，它没有 refs/ 引用名；
                // 混进来的提示行字段数不足。两者都不算分支。
                continue;
            }
            String ref = fields[1];
            if (ref.endsWith("/HEAD")) {
                continue;
            }
            items.add(new GitBranch(fields[2], ref.startsWith("refs/remotes/"), "*".equals(fields[0].trim()),
                    fields[3], fields[4].isEmpty() ? null : fields[4], count(AHEAD, fields[5]),
                    count(BEHIND, fields[5])));
        }
        return items;
    }

    private static int count(Pattern pattern, String track) {
        Matcher matcher = pattern.matcher(track);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
    }
}
