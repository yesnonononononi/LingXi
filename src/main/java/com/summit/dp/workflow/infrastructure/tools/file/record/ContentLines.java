package com.summit.dp.workflow.infrastructure.tools.file.record;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 全文与行列表的唯一换算口径：差异生成与差异重放必须共用，否则往返会差一个换行。
 *
 * <p>口径只有一条：末尾换行只表示最后一行结束，不额外产生一条空行。{@code split("\R", -1)}
 * 会把末尾换行切成一个空段，它落进 unified diff 就是一条内容为空的上下文行 —— 前端按真实行
 * 合并全文时对不上这一行，整个 hunk 的行号会退化成空；它落进行数统计则会让「新建一个以换行
 * 结尾的文件」多算一条新增行。空内容切 0 行，同样不是「一条空行」。</p>
 */
public final class ContentLines {

    private ContentLines() {
    }

    /** 全文 → 行；{@code null} 与空串都是 0 行。 */
    public static List<String> split(String content) {
        if (content == null || content.isEmpty()) {
            return new ArrayList<>();
        }
        List<String> lines = new ArrayList<>(Arrays.asList(content.split("\\R", -1)));
        if (lines.getLast().isEmpty()) {
            lines.removeLast();
        }
        return lines;
    }

    /**
     * 行 → 全文；末尾换行只能按调用方给的形态补回。
     *
     * <p>差异本身不记录「文件末换行」，所以重放沿用基线原本的形态：改写末行不会改变文件末换行，
     * 而真正的「只加一个末尾换行」在行级差异里没有可表达的内容，两种口径都不该凭空造一行。</p>
     *
     * @param trailingLineBreak 原文是否以换行结尾；结果为空串时忽略，空文件没有换行可言
     */
    public static String join(List<String> lines, boolean trailingLineBreak) {
        if (lines.isEmpty()) {
            return "";
        }
        return String.join("\n", lines) + (trailingLineBreak ? "\n" : "");
    }

    /** 是否以换行结尾：文件里实际出现的只有 CR / LF 两种。 */
    public static boolean endsWithLineBreak(String content) {
        return content != null && (content.endsWith("\n") || content.endsWith("\r"));
    }
}
