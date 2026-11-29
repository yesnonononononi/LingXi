package com.summit.dp.workflow.application.linereview;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * prompt 格式守卫：前端 {@code utils/userMessageParts.ts} 按这套格式把每条评论折成
 * `[文件:起-止]` 占位标签，改渲染格式必须同步改前端解析。
 */
class LineReviewPromptTest {

    @Test
    void rendersRangeCommentAsPlainBlock() {
        ValidatedLineReview review = new ValidatedLineReview(
                10L,
                "D:\\Code\\LingXi\\docker-compose.yml",
                List.of(new ValidatedLineReview.ResolvedComment(
                        3, 4,
                        List.of("  # milvus:", "  #   image: milvusdb/milvus:v2.4.6"),
                        "这两行删掉"
                ))
        );

        assertEquals("""
                请处理下面这些代码行评论：评论就是要求，逐条给出结论。

                - [docker-compose.yml:3-4](D:/Code/LingXi/docker-compose.yml:3) 当前内容：
                    3 | # milvus:
                    4 | #   image: milvusdb/milvus:v2.4.6
                  评论：这两行删掉
                """, LineReviewPrompt.render(review));
    }

    @Test
    void rendersSingleLineSpanWithoutHyphen() {
        ValidatedLineReview review = new ValidatedLineReview(
                10L,
                "/repo/Demo.java",
                List.of(new ValidatedLineReview.ResolvedComment(7, 7, List.of("class Demo {}"), "改个名"))
        );

        String rendered = LineReviewPrompt.render(review);
        assertTrue(rendered.contains("- [Demo.java:7](/repo/Demo.java:7) 当前内容：\n"));
        assertTrue(rendered.contains("    7 | class Demo {}\n"));
    }

    @Test
    void keepsMultipleCommentsInOrder() {
        ValidatedLineReview review = new ValidatedLineReview(
                10L,
                "/repo/Demo.java",
                List.of(
                        new ValidatedLineReview.ResolvedComment(1, 2, List.of("a", "b"), "第一条"),
                        new ValidatedLineReview.ResolvedComment(5, 5, List.of("c"), "第二条")
                )
        );

        String rendered = LineReviewPrompt.render(review);
        int first = rendered.indexOf("第一条");
        int second = rendered.indexOf("第二条");
        assertTrue(first > 0 && second > first, "多条评论必须按顺序列出");
        assertTrue(rendered.contains("- [Demo.java:1-2](/repo/Demo.java:1) 当前内容：\n"));
        assertTrue(rendered.contains("- [Demo.java:5](/repo/Demo.java:5) 当前内容：\n"));
    }
}
