package com.summit.dp.workflow.infrastructure.tools.file.record;

import com.github.difflib.UnifiedDiffUtils;
import com.github.difflib.patch.Patch;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * 把 unified diff 依次重放回基线，重建文件内容。
 *
 * <p><b>为什么需要它</b>：记录只存差异（见 {@link FileRecord}），要算「本轮这个文件总共改了什么」
 * 就必须先把各次修改叠回去得到末态，再与基线做一次完整差异。逐次把 {@code +N/−M} 相加是错的：
 * 同一行被改两次会被记成两次增删。</p>
 *
 * <p><b>为什么直接复用 java-diff-utils</b>：差异也是它生成的（{@code UnifiedDiffUtils.generateUnifiedDiff}），
 * 解析与应用的格式口径天然一致；自己写解析器只会在「\ No newline at end of file」「空 hunk」这些
 * 边角上与生成侧悄悄漂移。</p>
 *
 * <p><b>行口径与生成侧同源</b>：一律走 {@link ContentLines}，末尾换行不是一行内容。
 * 旧记录（生成侧修好之前登记的）把末尾换行算成了一条哨兵行，hunk 的行数比真实行数多一，
 * 按现行口径应用会在文件末越界，所以这类记录退回旧口径重放一次 —— 历史记录的差异仍能重建。</p>
 *
 * <p><b>为什么这里不打日志</b>：失败原因只有一句 {@code reason}，没有文件名与轮次就定位不到
 * 是哪条记录断的。定位由调用方补齐（{@code TurnFileEditSummaryService} 知道全部标识），
 * 这里保持成一个纯函数。</p>
 */
public final class UnifiedDiffReplayer {

    private UnifiedDiffReplayer() {
    }

    /**
     * 按顺序把多份 unified diff 叠回基线。
     *
     * @param baseline 基线全文；{@code null} 表示本轮开始时文件不存在，按空文件处理
     * @param diffs    同一文件的各次修改差异，必须按写入顺序给出
     * @return 重放后的全文；任何一份差异与实际内容对不上时返回 {@link Optional#empty()}，
     *         由调用方决定降级口径 —— 绝不返回一个「看起来对」的半成品
     */
    public static Optional<String> replay(String baseline, List<String> diffs) {
        String base = baseline == null ? "" : baseline;
        Optional<List<String>> applied = apply(ContentLines.split(base), diffs);
        if (applied.isPresent()) {
            List<String> lines = applied.get();
            // 末行是真实空行时必须补末尾换行，否则再经 ContentLines.split 会把这一行吞掉。
            boolean trailing = ContentLines.endsWithLineBreak(base)
                    || (!lines.isEmpty() && lines.getLast().isEmpty());
            return Optional.of(ContentLines.join(lines, trailing));
        }
        return apply(legacyLines(base), diffs).map(lines -> String.join("\n", lines));
    }

    /** 逐份应用差异；任一 hunk 与行列表对不上即放弃。 */
    private static Optional<List<String>> apply(List<String> lines, List<String> diffs) {
        List<String> working = lines;
        try {
            for (String diff : diffs) {
                if (diff == null || diff.isBlank()) {
                    continue;
                }
                Patch<String> patch = UnifiedDiffUtils.parseUnifiedDiff(
                        new ArrayList<>(Arrays.asList(diff.split("\\R", -1))));
                working = new ArrayList<>(patch.applyTo(working));
            }
        } catch (Exception e) {
            return Optional.empty();
        }
        return Optional.of(working);
    }

    /**
     * 修复前的行切分口径：末尾空段照留，空内容也算一条空行。
     *
     * <p>只用于重放旧记录 —— 那时差异是按这个口径生成的，hunk 的行数里含着一条末尾哨兵行。</p>
     */
    private static List<String> legacyLines(String content) {
        return new ArrayList<>(Arrays.asList(content.split("\\R", -1)));
    }
}
