package com.summit.dp.session.domain.model;

import com.summit.dp.shared.exception.ClientException;

import java.util.List;

/**
 * 图片截取评论 Schema：一张主图 + 若干条「归一化选区 + 评论」的局部裁剪。
 *
 * <p>Schema 只保存业务事实：主图引用、每条评论的裁剪图引用、选区坐标与正文。渲染动作由
 * {@code ImageReviewFormatterStrategy} 承担，本类型只守住「这些事实自身必须成立」这一类约束。</p>
 *
 * @param primaryImage 主图引用（必填）
 * @param items        裁剪评论，至少一条
 */
public record ImageReviewSchema(ImageRef primaryImage, List<Item> items) implements ChatInputSchema {

    /** 归一化坐标的右/下边界容差：前端用浮点算边界，0.1 + 0.9 可能落成 1.0000000000000002。 */
    private static final double EDGE_TOLERANCE = 0.001;

    public ImageReviewSchema {
        if (primaryImage == null) {
            throw new ClientException("图片评论缺少主图");
        }
        items = items == null ? List.of() : List.copyOf(items);
        if (items.isEmpty()) {
            throw new ClientException("图片评论至少要有一条评论");
        }
    }

    @Override
    public String type() {
        return "image_review";
    }

    /**
     * 图片引用：提交态传 {@code draftImageId}（草稿目录），归档 / 落库 / 重发态只保留
     * {@code attachmentId}（会话持久附件）。两者必居其一，{@code name} 仅用于展示。
     *
     * @param draftImageId  草稿图片标识
     * @param attachmentId  会话附件标识
     * @param name          展示名，可为空
     */
    public record ImageRef(String draftImageId, String attachmentId, String name) {

        public ImageRef {
            draftImageId = blankToNull(draftImageId);
            attachmentId = blankToNull(attachmentId);
            name = blankToNull(name);
            if (draftImageId == null && attachmentId == null) {
                throw new ClientException("图片评论缺少图片引用");
            }
        }

        private static String blankToNull(String value) {
            return value == null || value.isBlank() ? null : value.trim();
        }
    }

    /**
     * 归一化选区坐标 {@code [0, 1]}：只用于气泡主图叠加标号框，不进入模型 Prompt。
     *
     * @param x 左上角横向占比
     * @param y 左上角纵向占比
     * @param w 选区宽度占比（必须大于 0）
     * @param h 选区高度占比（必须大于 0）
     */
    public record NormalizedRect(double x, double y, double w, double h) {

        public NormalizedRect {
            requireUnitRange(x, "x");
            requireUnitRange(y, "y");
            requireUnitRange(w, "w");
            requireUnitRange(h, "h");
            if (w <= 0 || h <= 0) {
                throw new ClientException("图片评论的选区宽高必须大于 0");
            }
            if (x + w > 1 + EDGE_TOLERANCE || y + h > 1 + EDGE_TOLERANCE) {
                throw new ClientException("图片评论的选区超出图片范围");
            }
        }

        private static void requireUnitRange(double value, String component) {
            if (!(value >= 0 && value <= 1)) {
                throw new ClientException("图片评论的选区坐标 " + component + " 必须在 0~1 之间");
            }
        }
    }

    /**
     * 一条局部裁剪评论。
     *
     * @param cropImage 裁剪图引用（必填）
     * @param rect      归一化选区（必填）
     * @param comment   评论正文（去两端空白后非空）
     */
    public record Item(ImageRef cropImage, NormalizedRect rect, String comment) {

        public Item {
            if (cropImage == null) {
                throw new ClientException("图片评论缺少局部裁剪图");
            }
            if (rect == null) {
                throw new ClientException("图片评论缺少选区范围");
            }
            comment = comment == null ? "" : comment.trim();
            if (comment.isEmpty()) {
                throw new ClientException("图片评论内容不能为空");
            }
        }
    }
}
