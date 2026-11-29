package com.summit.dp.workflow.application.linereview;

import java.nio.file.Path;
import java.util.List;

/**
 * 行评论 → 一条普通用户消息。
 *
 * <p>用产品自己的本地文件链接语法（{@code [文本](绝对路径:行号)}）而不是裸 {@code path:line}：
 * 用户与模型都能点开定位，且与对话里其它文件链接同一个解析入口。链接落点取区间起始行 ——
 * 链接语法只认单个行号，区间信息由括号里的文字表达。</p>
 *
 * <p>区间逐行带行号列出，而不是只给「当前内容：<一行>」：模型要能自己数清这段有几行、
 * 边界在哪。只贴一行时它只知道一行，「把这块删掉」就只能理解成「删这一行」。</p>
 *
 * <p>评审明细主动包裹在 {@code [文档: 标题]} 代码栅格内：模型仍能读到完整代码与每条评论，
 * 而前端 {@code parseMessageDocuments} 只认显式标记把这段折成紧凑的文档占位卡，气泡里只保留
 * 顶部指令句，点击卡片即可弹窗查阅全文。</p>
 *
 * <p>不带意图分类，头部只写中性的祈使句 —— 评论自己说明了要评审、要解释还是要改，
 * 预设「请评审」会让「帮我把这段改掉」这类评论被当成只读请求。</p>
 */
public final class LineReviewPrompt {

    private static final String HEADER = "请处理下面这些代码行评论：评论就是要求，逐条给出结论。";

    /** 单行代码在 prompt 里的展示上限：压缩过的单行 js 能有几万字符，不截断一条评论就能把 prompt 撑爆。 */
    private static final int MAX_CODE_CHARS = 200;

    private LineReviewPrompt() {
    }

    public static String render(ValidatedLineReview review) {
        String name = fileName(review.absolutePath());
        String link = review.absolutePath().replace('\\', '/').replace(" ", "%20");
        StringBuilder body = new StringBuilder();
        for (ValidatedLineReview.ResolvedComment comment : review.comments()) {
            body.append("- [").append(name).append(':').append(span(comment)).append("](")
                    .append(link).append(':').append(comment.start()).append(')')
                    .append(" 当前内容：\n");
            appendCode(body, comment);
            body.append("  评论：").append(comment.comment()).append('\n');
        }
        String content = stripTrailingNewline(body);
        String fence = resolveFence(content);
        String title = documentTitle(name, review.comments());
        return HEADER + "\n\n[文档: " + title + "]\n" + fence + "\n" + content + "\n" + fence;
    }

    private static String documentTitle(String name, List<ValidatedLineReview.ResolvedComment> comments) {
        if (comments.size() == 1) {
            return name + ':' + span(comments.get(0));
        }
        return name + " (" + comments.size() + " 条行评论)";
    }

    /** 扫描正文中连续反引号的最大长度，外层围栏至少比它多 1 个，避免评论 Markdown 等含 ``` 的文件时截断文档块。 */
    private static String resolveFence(String content) {
        int maxRun = 0;
        int currentRun = 0;
        for (int index = 0; index < content.length(); index++) {
            if (content.charAt(index) == '`') {
                currentRun++;
                if (currentRun > maxRun) {
                    maxRun = currentRun;
                }
            } else {
                currentRun = 0;
            }
        }
        return "`".repeat(Math.max(3, maxRun + 1));
    }

    private static String stripTrailingNewline(StringBuilder text) {
        if (text.length() > 0 && text.charAt(text.length() - 1) == '\n') {
            return text.substring(0, text.length() - 1);
        }
        return text.toString();
    }

    /** 单行写 {@code 12}，区间写 {@code 12-18}：让模型一眼看出这是一段还是单独一行。 */
    private static String span(ValidatedLineReview.ResolvedComment comment) {
        return comment.start() == comment.end()
                ? String.valueOf(comment.start())
                : comment.start() + "-" + comment.end();
    }

    private static void appendCode(StringBuilder prompt, ValidatedLineReview.ResolvedComment comment) {
        List<String> code = comment.code();
        for (int offset = 0; offset < code.size(); offset++) {
            prompt.append("    ").append(comment.start() + offset).append(" | ")
                    .append(shorten(code.get(offset))).append('\n');
        }
    }

    private static String fileName(String absolutePath) {
        Path name = Path.of(absolutePath).getFileName();
        return name == null ? absolutePath : name.toString();
    }

    private static String shorten(String code) {
        String trimmed = code.trim();
        return trimmed.length() <= MAX_CODE_CHARS ? trimmed : trimmed.substring(0, MAX_CODE_CHARS) + "…";
    }
}
