package com.summit.lx.git.infrastructure.parse;

import com.summit.lx.git.domain.model.GitCommitDetail;
import com.summit.lx.git.domain.model.GitCommitFile;
import com.summit.lx.shared.exception.ClientException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 解析单次提交的元信息与变更文件清单。
 *
 * <p>元信息取 {@code git show --no-patch --format=...}；文件清单分别取 {@code --numstat -z}
 * （行数）与 {@code --name-status -z}（变更类型）。两者在合并提交下的文件集合并不一致，
 * 因此按路径合并而不是按下标对齐：清单以行数侧为准，没有对应类型的文件 {@code status} 留空。</p>
 *
 * <p>numstat 对二进制文件的行数写作 {@code -}，这里归为 0。</p>
 */
public final class GitCommitDetailParser {

    /** 元信息格式：哈希、短哈希、标题、作者、邮箱、时间、父提交、正文。 */
    public static final String HEADER_FORMAT = "%H%x1f%h%x1f%s%x1f%an%x1f%ae%x1f%aI%x1f%P%x1f%b";

    private static final String SEPARATOR = "\u001f";
    /** 元信息里正文字段的位置。 */
    private static final int BODY_INDEX = 7;
    private static final int HEADER_FIELDS = BODY_INDEX + 1;
    /** 二进制文件在 numstat 里的行数标记。 */
    private static final String BINARY_COUNT = "-";
    /** 变更类型：一个大写字母，改名/复制会带相似度数字。 */
    private static final Pattern STATUS = Pattern.compile("[ACDMRTUXB]\\d*");

    private GitCommitDetailParser() {
    }

    /**
     * 合并三份输出为提交详情。
     *
     * @param headerRaw     元信息输出
     * @param numstatRaw    {@code git diff --numstat -z} 输出
     * @param nameStatusRaw {@code git diff --name-status -z} 输出
     * @return 提交详情
     */
    public static GitCommitDetail parse(String headerRaw, String numstatRaw, String nameStatusRaw) {
        String[] header = headerRaw.split(SEPARATOR, HEADER_FIELDS);
        if (header.length != HEADER_FIELDS) {
            throw new ClientException("无法解析提交信息: " + headerRaw.strip());
        }
        Map<String, Numstat> stats = parseNumstat(numstatRaw);
        Map<String, String> types = parseNameStatus(nameStatusRaw);
        List<GitCommitFile> files = new ArrayList<>(stats.size());
        stats.forEach((path, lines) ->
                files.add(new GitCommitFile(path, types.get(path), lines.additions(), lines.deletions())));
        return new GitCommitDetail(header[0], header[1], header[2], header[BODY_INDEX].strip(),
                header[3], header[4], header[5], parents(header[6]), files);
    }

    /** 父提交列表：{@code %P} 以空格分隔，根提交为空串。 */
    private static List<String> parents(String raw) {
        return raw.isBlank() ? List.of() : List.of(raw.strip().split(" "));
    }

    /** {@code --numstat -z}：{@code 增<tab>删<tab>路径}，改名时路径为空并以 NUL 续上旧、新路径。 */
    private static Map<String, Numstat> parseNumstat(String raw) {
        Map<String, Numstat> items = new LinkedHashMap<>();
        String[] tokens = raw.split("\u0000");
        for (int index = 0; index < tokens.length; index++) {
            int firstTab = tokens[index].indexOf('\t');
            int secondTab = firstTab < 0 ? -1 : tokens[index].indexOf('\t', firstTab + 1);
            if (secondTab < 0) {
                continue;
            }
            String additions = tokens[index].substring(0, firstTab).strip();
            String deletions = tokens[index].substring(firstTab + 1, secondTab).strip();
            if (!isCount(additions) || !isCount(deletions)) {
                continue;
            }
            String path = tokens[index].substring(secondTab + 1);
            if (path.isEmpty() && index + 2 < tokens.length) {
                path = tokens[index + 2];
                index += 2;
            }
            items.put(path, new Numstat(lines(additions), lines(deletions)));
        }
        return items;
    }

    /** {@code --name-status -z}：{@code 状态}，改名/复制再接旧路径与新路径。 */
    private static Map<String, String> parseNameStatus(String raw) {
        Map<String, String> items = new LinkedHashMap<>();
        String[] tokens = raw.split("\u0000");
        for (int index = 0; index < tokens.length; index++) {
            String status = tokens[index];
            if (!STATUS.matcher(status).matches()) {
                continue;
            }
            boolean renameOrCopy = status.startsWith("R") || status.startsWith("C");
            int pathIndex = index + (renameOrCopy ? 2 : 1);
            if (pathIndex >= tokens.length) {
                break;
            }
            items.put(tokens[pathIndex], status.substring(0, 1));
            index = pathIndex;
        }
        return items;
    }

    /** 行数字段是否为可解析的计数（二进制记作 {@code -}）。 */
    private static boolean isCount(String raw) {
        return BINARY_COUNT.equals(raw) || !raw.isEmpty() && raw.chars().allMatch(Character::isDigit);
    }

    private static int lines(String raw) {
        return BINARY_COUNT.equals(raw) ? 0 : Integer.parseInt(raw);
    }

    /** 文件行数统计。 */
    private record Numstat(int additions, int deletions) {
    }
}
