package com.summit.dp.workflow.application.chat.schema.formatter;

import com.summit.core.agent.Image;
import com.summit.dp.session.domain.model.ImageReviewSchema;
import com.summit.dp.workflow.application.chat.schema.SchemaImageArchiver;
import com.summit.dp.workflow.application.image.ModelImageEncoder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 图片截取评论的格式化策略：归档主图与裁剪图，产出「主图在前、裁剪图按序跟后」的图片序列
 * 与逐条编号的模型文本。
 *
 * <p><b>序号即事实</b>：文本里的「第 N 张图片」与 {@code modelImages} 下标严格对齐 ——
 * 主图是第 {@code base} 张，第 i 条裁剪评论的裁剪图是第 {@code base + i + 1} 张，
 * 其中 {@code base} 由编排器给出（已有图片数 + 1）。错一位模型就会看错图。</p>
 *
 * <p>失效图片一律拒绝而不是静默丢图：少一张图仍能跑通，但模型会按错位的序号评论。</p>
 */
@Component
@RequiredArgsConstructor
public class ImageReviewFormatterStrategy implements InputSchemaFormatterStrategy<ImageReviewSchema> {

    private static final String HEADER = "请结合以下主图片与局部裁剪评论逐条处理：";

    private final SchemaImageArchiver archiver;

    @Override
    public Class<ImageReviewSchema> schemaType() {
        return ImageReviewSchema.class;
    }

    @Override
    public FormattedSchemaSegment format(ImageReviewSchema schema, FormatContext ctx) {
        int base = ctx.imageStartIndex();
        SchemaImageArchiver.ArchivedImage primary = archiver.resolve(ctx.sessionId(), schema.primaryImage());
        List<Image> images = new ArrayList<>(schema.items().size() + 1);
        images.add(toImage(primary));

        StringBuilder text = new StringBuilder(HEADER).append("\n\n")
                .append("主图片（对应第 ").append(base).append(" 张图片）");
        List<ImageReviewSchema.Item> persistedItems = new ArrayList<>(schema.items().size());
        for (int index = 0; index < schema.items().size(); index++) {
            ImageReviewSchema.Item item = schema.items().get(index);
            SchemaImageArchiver.ArchivedImage crop = archiver.resolve(ctx.sessionId(), item.cropImage());
            images.add(toImage(crop));
            text.append('\n')
                    .append(String.format(Locale.ROOT, "%02d", index + 1)).append(' ').append(item.comment())
                    .append("（对应局部裁剪图：第 ").append(base + index + 1).append(" 张图片）");
            persistedItems.add(new ImageReviewSchema.Item(crop.ref(), item.rect(), item.comment()));
        }
        ImageReviewSchema persisted = new ImageReviewSchema(primary.ref(), persistedItems);
        return new FormattedSchemaSegment(text.toString(), images, persisted);
    }

    private static Image toImage(SchemaImageArchiver.ArchivedImage archived) {
        return ModelImageEncoder.encode(archived.bytes(), archived.mime());
    }
}
