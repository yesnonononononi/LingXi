package com.summit.lx.session;

import com.summit.lx.session.domain.model.CodeReviewSchema;
import com.summit.lx.session.domain.model.ImageReviewSchema;
import com.summit.lx.shared.exception.ClientException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 输入 Schema 自身的成立条件（设计第 5 章）：约束统一落在构造点，任何入口都过同一道关。
 *
 * <p>这些条件一旦放宽，坏数据就会变成「模型按错位的选区评论」或者「评论凭空少了一条」，
 * 所以每一条都钉死在构造处。</p>
 */
class ChatInputSchemaConstraintTest {

    private static ImageReviewSchema.ImageRef ref(String attachmentId) {
        return new ImageReviewSchema.ImageRef(null, attachmentId, "crop.png");
    }

    @Test
    @DisplayName("归一化选区：宽高必须大于 0，坐标必须在 [0,1]，选区不许越出图片（容差 0.001）")
    void normalizedRectRejectsDegenerateAndOutOfRangeSelections() {
        assertEquals("图片评论的选区宽高必须大于 0",
                assertThrows(ClientException.class,
                        () -> new ImageReviewSchema.NormalizedRect(0.1, 0.1, 0, 0.5)).getMessage());
        assertEquals("图片评论的选区宽高必须大于 0",
                assertThrows(ClientException.class,
                        () -> new ImageReviewSchema.NormalizedRect(0.1, 0.1, 0.5, 0)).getMessage());
        assertEquals("图片评论的选区超出图片范围",
                assertThrows(ClientException.class,
                        () -> new ImageReviewSchema.NormalizedRect(0.5, 0.1, 0.6, 0.5)).getMessage());
        assertEquals("图片评论的选区超出图片范围",
                assertThrows(ClientException.class,
                        () -> new ImageReviewSchema.NormalizedRect(0.1, 0.5, 0.5, 0.6)).getMessage());
        assertTrue(assertThrows(ClientException.class,
                        () -> new ImageReviewSchema.NormalizedRect(-0.1, 0.1, 0.5, 0.5))
                .getMessage().contains("选区坐标 x 必须在 0~1 之间"));
        assertTrue(assertThrows(ClientException.class,
                        () -> new ImageReviewSchema.NormalizedRect(0.1, 0.1, 0.5, 1.2))
                .getMessage().contains("选区坐标 h 必须在 0~1 之间"));

        // 边界按容差接受：前端浮点相加可能出现 1.0000000000000002。
        assertDoesNotThrow(() -> new ImageReviewSchema.NormalizedRect(0.1, 0.1, 0.9, 0.9));
        assertDoesNotThrow(() -> new ImageReviewSchema.NormalizedRect(0.5, 0.5, 0.5005, 0.5005));
    }

    @Test
    @DisplayName("图片评论：主图必填，且至少要有一条评论")
    void imageReviewRequiresPrimaryImageAndAtLeastOneItem() {
        ImageReviewSchema.Item item = new ImageReviewSchema.Item(ref("crop-1"),
                new ImageReviewSchema.NormalizedRect(0.1, 0.1, 0.2, 0.2), "太挤");

        assertEquals("图片评论缺少主图",
                assertThrows(ClientException.class, () -> new ImageReviewSchema(null, List.of(item))).getMessage());
        assertEquals("图片评论至少要有一条评论",
                assertThrows(ClientException.class,
                        () -> new ImageReviewSchema(ref("main-1"), List.of())).getMessage());
        assertEquals("图片评论至少要有一条评论",
                assertThrows(ClientException.class, () -> new ImageReviewSchema(ref("main-1"), null)).getMessage());
    }

    @Test
    @DisplayName("图片评论：空白评论与没有图片引用的引用都拒绝")
    void imageReviewRejectsBlankCommentAndDanglingImageRef() {
        ImageReviewSchema.NormalizedRect rect = new ImageReviewSchema.NormalizedRect(0.1, 0.1, 0.2, 0.2);

        assertEquals("图片评论内容不能为空",
                assertThrows(ClientException.class,
                        () -> new ImageReviewSchema.Item(ref("crop-1"), rect, "   ")).getMessage());
        assertEquals("图片评论缺少图片引用",
                assertThrows(ClientException.class,
                        () -> new ImageReviewSchema.ImageRef("  ", null, "crop.png")).getMessage());
        assertEquals("图片评论缺少局部裁剪图",
                assertThrows(ClientException.class,
                        () -> new ImageReviewSchema.Item(null, rect, "太挤")).getMessage());
    }

    @Test
    @DisplayName("代码行评论：携带原文时行数必须盖住整个行区间，空原文放过")
    void codeReviewCodeMustAlignWithLineSpan() {
        assertEquals("代码行评论的代码行数与行区间不符：第 18-20 行应收 3 行，实收 1 行",
                assertThrows(ClientException.class,
                        () -> new CodeReviewSchema.Item(18, 20, List.of("行内容"), "少两行")).getMessage());
        assertEquals("代码行评论的代码行数与行区间不符：第 18-18 行应收 1 行，实收 2 行",
                assertThrows(ClientException.class,
                        () -> new CodeReviewSchema.Item(18, 18, List.of("甲", "乙"), "多一行")).getMessage());

        assertDoesNotThrow(() -> new CodeReviewSchema.Item(18, 20, List.of("甲", "乙", "丙"), "对齐"));
        assertDoesNotThrow(() -> new CodeReviewSchema.Item(18, 20, List.of(), "只带评论、不带原文"),
                "空 code 表示未携带原文，不参与对位");
    }

    @Test
    @DisplayName("代码行评论：文件路径与评论必填，评论正文不许空白")
    void codeReviewRequiresPathItemsAndNonBlankComment() {
        CodeReviewSchema.Item item = new CodeReviewSchema.Item(18, 18, List.of("行内容"), "这里要补 inputSchemas");

        assertEquals("代码评论缺少文件路径",
                assertThrows(ClientException.class,
                        () -> new CodeReviewSchema("  ", List.of(item))).getMessage());
        assertEquals("代码评论至少要有一条评论",
                assertThrows(ClientException.class,
                        () -> new CodeReviewSchema("D:/Code/LingXi/a.java", List.of())).getMessage());
        assertEquals("评论内容不能为空",
                assertThrows(ClientException.class,
                        () -> new CodeReviewSchema.Item(18, 18, List.of("行内容"), "  ")).getMessage());
    }
}
