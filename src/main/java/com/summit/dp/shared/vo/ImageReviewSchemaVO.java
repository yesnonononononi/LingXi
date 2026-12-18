package com.summit.dp.shared.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.summit.dp.session.domain.model.ImageReviewSchema;

import java.util.ArrayList;
import java.util.List;

/**
 * 图片截取评论的下发视图：主图 + 编号裁剪评论。
 *
 * <p>图片 URL 复用现有会话附件读取接口（{@code GET /session/{sessionId}/attachments/{attachmentId}}），
 * 前端不必为评论图另走一条下载通道。</p>
 *
 * @param type         固定为 {@code image_review}
 * @param primaryImage 主图引用
 * @param items        裁剪评论，{@code index} 从 1 起
 */
public record ImageReviewSchemaVO(
        @JsonProperty("type") String type,
        @JsonProperty("primaryImage") ImageRef primaryImage,
        @JsonProperty("items") List<Item> items
) implements ChatInputSchemaVO {

    public ImageReviewSchemaVO {
        items = items == null ? List.of() : List.copyOf(items);
    }

    /**
     * 按归档态 Schema 装配视图：类型标识、下载 URL 与评论序号由本类补齐。
     *
     * @param schema    图片截取评论 Schema（归档态，引用已带会话附件标识）
     * @param sessionId 消息所属会话
     * @return 下发视图
     */
    public static ImageReviewSchemaVO from(ImageReviewSchema schema, long sessionId) {
        List<Item> items = new ArrayList<>(schema.items().size());
        for (int index = 0; index < schema.items().size(); index++) {
            ImageReviewSchema.Item item = schema.items().get(index);
            items.add(new Item(index + 1,
                    ImageRef.from(item.cropImage(), sessionId),
                    new NormalizedRect(item.rect().x(), item.rect().y(), item.rect().w(), item.rect().h()),
                    item.comment()));
        }
        return new ImageReviewSchemaVO(schema.type(),
                ImageRef.from(schema.primaryImage(), sessionId), items);
    }

    /**
     * 一张评论图片的引用。
     *
     * @param attachmentId 会话附件标识
     * @param name         展示名，可为空
     * @param url          读取地址；引用仍只带草稿标识时为空
     */
    public record ImageRef(
            @JsonProperty("attachmentId") String attachmentId,
            @JsonProperty("name") String name,
            @JsonProperty("url") String url
    ) {

        /**
         * 归档态引用 → 视图：URL 只由会话附件标识拼出。
         *
         * @param ref       归档态图片引用
         * @param sessionId 消息所属会话
         * @return 视图引用
         */
        static ImageRef from(ImageReviewSchema.ImageRef ref, long sessionId) {
            String attachmentId = ref.attachmentId();
            return new ImageRef(attachmentId, ref.name(),
                    attachmentId == null ? null : "/session/" + sessionId + "/attachments/" + attachmentId);
        }
    }

    /**
     * 归一化选区（只用于气泡主图叠加标号框，不进入模型 Prompt）。
     *
     * @param x 左上角横向占比
     * @param y 左上角纵向占比
     * @param w 选区宽度占比
     * @param h 选区高度占比
     */
    public record NormalizedRect(
            @JsonProperty("x") double x,
            @JsonProperty("y") double y,
            @JsonProperty("w") double w,
            @JsonProperty("h") double h
    ) {
    }

    /**
     * 一条裁剪评论。
     *
     * @param index     评论序号（1 起，与气泡里的编号一致）
     * @param cropImage 裁剪图引用
     * @param rect      归一化选区
     * @param comment   评论正文
     */
    public record Item(
            @JsonProperty("index") int index,
            @JsonProperty("cropImage") ImageRef cropImage,
            @JsonProperty("rect") NormalizedRect rect,
            @JsonProperty("comment") String comment
    ) {
    }
}
