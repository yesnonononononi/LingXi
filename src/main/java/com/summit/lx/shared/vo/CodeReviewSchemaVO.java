package com.summit.lx.shared.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.summit.lx.session.domain.model.CodeReviewSchema;

import java.nio.file.Path;
import java.util.List;

/**
 * 代码行评论的下发视图。
 *
 * @param type     固定为 {@code code_review}
 * @param fileName 文件名（客户端只展示文件名，不展示整条宿主机路径）
 * @param filePath 文件绝对路径
 * @param items    逐条行评论
 */
public record CodeReviewSchemaVO(
        @JsonProperty("type") String type,
        @JsonProperty("fileName") String fileName,
        @JsonProperty("filePath") String filePath,
        @JsonProperty("items") List<Item> items
) implements ChatInputSchemaVO {

    public CodeReviewSchemaVO {
        items = items == null ? List.of() : List.copyOf(items);
    }

    /**
     * 按归档态 Schema 装配视图：类型标识与文件名由本类补齐。
     *
     * @param schema 代码行评论 Schema
     * @return 下发视图
     */
    public static CodeReviewSchemaVO from(CodeReviewSchema schema) {
        return new CodeReviewSchemaVO(schema.type(), fileName(schema.absolutePath()), schema.absolutePath(),
                schema.items().stream().map(Item::from).toList());
    }

    /** 绝对路径的末段；路径本身没有末段（如根目录）时原样回显。 */
    private static String fileName(String absolutePath) {
        Path name = Path.of(absolutePath).getFileName();
        return name == null ? absolutePath : name.toString();
    }

    /**
     * 一条行评论。
     *
     * @param start   起始行（1 起，含）
     * @param end     结束行（1 起，含）
     * @param code    该区间的各行原文
     * @param comment 评论正文
     */
    public record Item(
            @JsonProperty("start") int start,
            @JsonProperty("end") int end,
            @JsonProperty("code") List<String> code,
            @JsonProperty("comment") String comment
    ) {

        public Item {
            code = code == null ? List.of() : List.copyOf(code);
        }

        private static Item from(CodeReviewSchema.Item item) {
            return new Item(item.start(), item.end(), item.code(), item.comment());
        }
    }
}
