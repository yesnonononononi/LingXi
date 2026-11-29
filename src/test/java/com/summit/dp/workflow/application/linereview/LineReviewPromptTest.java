package com.summit.dp.workflow.application.linereview;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 行评论 prompt 渲染：明细封装为显式 [文档: ...] 块并按正文反引号动态升档围栏。 */
class LineReviewPromptTest {

    @Test
    void rendersRangeReviewInsideDocumentBlock() {
        ValidatedLineReview review = new ValidatedLineReview(
                10L,
                "D:\\Code\\LingXi\\docker-compose.yml",
                List.of(new ValidatedLineReview.ResolvedComment(
                        3, 4,
                        List.of("  # milvus:", "  #   image: milvusdb/milvus:v2.4.6"),
                        "这两行删掉"
                ))
        );

        String rendered = LineReviewPrompt.render(review);

        assertEquals("""
                请处理下面这些代码行评论：评论就是要求，逐条给出结论。

                [文档: docker-compose.yml:3-4]
                ```
                - [docker-compose.yml:3-4](D:/Code/LingXi/docker-compose.yml:3) 当前内容：
                    3 | # milvus:
                    4 | #   image: milvusdb/milvus:v2.4.6
                  评论：这两行删掉
                ```""", rendered);
    }

    @Test
    void rendersSingleLineTitleWithoutHyphen() {
        ValidatedLineReview review = new ValidatedLineReview(
                10L,
                "/repo/Demo.java",
                List.of(new ValidatedLineReview.ResolvedComment(
                        7, 7,
                        List.of("class Demo {}"),
                        "改个名"
                ))
        );

        String rendered = LineReviewPrompt.render(review);
        assertTrue(rendered.contains("\n\n[文档: Demo.java:7]\n```\n"));
        assertTrue(rendered.contains("- [Demo.java:7](/repo/Demo.java:7) 当前内容：\n"));
    }

    @Test
    void rendersMultiCommentSummaryTitleInOrder() {
        ValidatedLineReview review = new ValidatedLineReview(
                10L,
                "/repo/Demo.java",
                List.of(
                        new ValidatedLineReview.ResolvedComment(1, 2, List.of("a", "b"), "第一条"),
                        new ValidatedLineReview.ResolvedComment(5, 5, List.of("c"), "第二条")
                )
        );

        String rendered = LineReviewPrompt.render(review);
        assertTrue(rendered.contains("\n\n[文档: Demo.java (2 条行评论)]\n```\n"));
        int first = rendered.indexOf("第一条");
        int second = rendered.indexOf("第二条");
        assertTrue(first > 0 && second > first, "多条评论必须按顺序收进同一文档块");
    }

    @Test
    void upgradesFenceWhenCodeContainsTripleBackticks() {
        ValidatedLineReview review = new ValidatedLineReview(
                10L,
                "/repo/README.md",
                List.of(new ValidatedLineReview.ResolvedComment(
                        1, 3,
                        List.of("```ts", "const x = 1;", "```"),
                        "补个类型"
                ))
        );

        String rendered = LineReviewPrompt.render(review);
        assertTrue(rendered.contains("\n\n[文档: README.md:1-3]\n````\n"));
        assertTrue(rendered.endsWith("\n````"), "外层围栏必须升档为四个反引号避免被内部三反引号截断");
    }
}
