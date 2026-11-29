package com.summit.dp.workflow.application.linereview;

import java.nio.file.Path;

/**
 * 行评论 → 一条普通用户消息。
 *
 * <p>用产品自己的本地文件链接语法（{@code [文本](绝对路径:行号)}）而不是裸 {@code path:line}：
 * 用户与模型都能点开定位，且与对话里其它文件链接同一个解析入口。</p>
 *
 * <p>不带意图分类，头部只写中性的祈使句 —— 评论自己说明了要评审、要解释还是要改，
 * 预设「请评审」会让「帮我把这行改掉」这类评论被当成只读请求。</p>
 */
public final class LineReviewPrompt {

    /** 单行代码在 prompt 里的展示上限：压缩过的单行 js 能有几万字符，不截断一条评论就能把 prompt 撑爆。 */
    private static final int MAX_CODE_CHARS = 200;

    private LineReviewPrompt() {
    }

    public static String render(ValidatedLineReview review) {
        String name = fileName(review.absolutePath());
        String link = review.absolutePath().replace('\\', '/').replace(" ", "%20");
        StringBuilder prompt = new StringBuilder("请处理下面这些代码行评论：评论就是要求，逐条给出结论。\n\n");
        for (ValidatedLineReview.ResolvedComment comment : review.comments()) {
            prompt.append("- [").append(name).append(':').append(comment.line()).append("](")
                    .append(link).append(':').append(comment.line()).append(')')
                    .append(" 当前内容：「").append(shorten(comment.code())).append("」\n")
                    .append("  评论：").append(comment.comment()).append('\n');
        }
        return prompt.toString();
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
