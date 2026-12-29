package com.summit.lx.git.infrastructure.parse;

import com.summit.lx.git.domain.model.GitCommitDetail;
import com.summit.lx.git.domain.model.GitCommitFile;

import java.util.ArrayList;
import java.util.List;

/**
 * 解析单次提交的元信息与变更文件清单。
 *
 * <p>元信息取 {@code git show --no-patch --format=...}，文件清单分别取 {@code --numstat -z}
 * （行数）与 {@code --name-status -z}（变更类型）。两条命令列的是同一个提交，文件顺序一致，
 * 因此按位置合并；长度不一致时多余的条目按无状态处理。</p>
 */
public final class GitCommitDetailParser {

    /** 元信息格式：哈希、短哈希、标题、作者、邮箱、时间、父提交、正文。 */
    public static final String HEADER_FORMAT = "%H%x1f%h%x1f%s%x1f%an%x1f%ae%x1f%aI%x1f%P%x1f%b";

    private static final String SEPARATOR = "\u001f";
    /** 元信息里正文字段的位置。 */
    private static final int BODY_INDEX = 7;

    private GitCommitDetailParser() {
    }

    /**
     * 合并三份输出为提交详情。
     *
     * @param headerRaw     元信息输出
     * @param numstatRaw    {@code --numstat -z} 输出
     * @param nameStatusRaw {@code --name-status -z} 输出
     * @return 提交详情
     */
    public static GitCommitDetail parse(String headerRaw, String numstatRaw, String nameStatusRaw) {
        String[] header = headerRaw.split(SEPARATOR, BODY_INDEX + 1);
        List<Numstat> numstat = parseNumstat(numstatRaw);
        List<Status> nameStatus = parseNameStatus(nameStatusRaw);
        List<GitCommitFile> files = new ArrayList<>(numstat.size());
        for (int index = 0; index < numstat.size(); index++) {
            Numstat lines = numstat.get(index);
            Status status = index < nameStatus.size() && nameStatus.get(index).path().equals(lines.path())
                    ? nameStatus.get(index) : null;
            files.add(new GitCommitFile(lines.path(), status == null ? null : status.type(),
                    lines.additions(), lines.deletions()));
        }
        return new GitCommitDetail(header[0], header[1], header[2], header[BODY_INDEX].strip(),
                header[3], header[4], header[5], parents(header[6]), files);
    }

    /** 父提交列表：{@code %P} 以空格分隔，根提交为空串。 */
    private static List<String> parents(String raw) {
        return raw.isBlank() ? List.of() : List.of(raw.strip().split(" "));
    }

    /** {@code --numstat -z}：{@code 增<tab>删<tab>路径}，改名时路径为空并以 NUL 续上旧、新路径。 */
    private static List<Numstat> parseNumstat(String raw) {
        List<Numstat> items = new ArrayList<>();
        String[] tokens = raw.split("\u0000");
        for (int index = 0; index < tokens.length; index++) {
            String token = tokens[index];
            if (token.isEmpty()) {
                continue;
            }
            int firstTab = token.indexOf('\t');
            int secondTab = token.indexOf('\t', firstTab + 1);
            int additions = Integer.parseInt(token.substring(0, firstTab));
            int deletions = Integer.parseInt(token.substring(firstTab + 1, secondTab));
            String path = token.substring(secondTab + 1);
            if (path.isEmpty() && index + 2 < tokens.length) {
                path = tokens[index + 2];
                index += 2;
            }
            items.add(new Numstat(path, additions, deletions));
        }
        return items;
    }

    /** {@code --name-status -z}：{@code 状态}，改名/复制再接旧路径与新路径。 */
    private static List<Status> parseNameStatus(String raw) {
        List<Status> items = new ArrayList<>();
        String[] tokens = raw.split("\u0000");
        for (int index = 0; index < tokens.length; index++) {
            String status = tokens[index];
            if (status.isEmpty()) {
                continue;
            }
            boolean renameOrCopy = status.startsWith("R") || status.startsWith("C");
            String path = renameOrCopy ? tokens[index + 2] : tokens[index + 1];
            items.add(new Status(status.substring(0, 1), path));
            index += renameOrCopy ? 2 : 1;
        }
        return items;
    }

    /** 文件行数统计。 */
    private record Numstat(String path, int additions, int deletions) {
    }

    /** 文件变更类型与路径。 */
    private record Status(String type, String path) {
    }
}
