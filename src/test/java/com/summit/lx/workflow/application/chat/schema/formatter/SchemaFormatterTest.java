package com.summit.lx.workflow.application.chat.schema.formatter;

import com.summit.core.agent.Image;
import com.summit.lx.session.InMemorySessionAttachmentStore;
import com.summit.lx.session.InMemorySessionDraftImageStore;
import com.summit.lx.session.domain.model.CodeReviewSchema;
import com.summit.lx.session.domain.model.ImageReviewSchema;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.utils.UploadRules;
import com.summit.lx.workflow.application.chat.ChatInputRules;
import com.summit.lx.workflow.application.chat.schema.SchemaImageArchiver;
import com.summit.lx.workflow.application.linereview.LineReviewPrompt;
import com.summit.lx.workflow.application.linereview.ValidatedLineReview;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 输入 Schema 格式化策略的契约（设计第 6 章）。
 *
 * <p>钉住的是<b>序号即事实</b>：文本里「第 N 张图片」与 {@code modelImages} 下标必须严格对齐，
 * 且序号起点由「已有图片数 + 1」决定 —— 错一位模型就会按另一张图执行评论。</p>
 */
class SchemaFormatterTest {

    private static final long SESSION = 700L;

    private final InMemorySessionAttachmentStore attachments = new InMemorySessionAttachmentStore();
    private final InMemorySessionDraftImageStore drafts = new InMemorySessionDraftImageStore();
    private final SchemaImageArchiver archiver = new SchemaImageArchiver(attachments, drafts);
    private final ChatInputSchemaFormatter formatter = new ChatInputSchemaFormatter(
            List.of(new CodeReviewFormatterStrategy(), new ImageReviewFormatterStrategy(archiver)),
            new ChatInputRules(200_000));

    private String archive(String name, byte[] bytes) {
        return attachments.store(SESSION, UploadRules.requireSupportedImage("image/png"), name, bytes).id();
    }

    private static ImageReviewSchema.Item item(String attachmentId, String cropName, double x,
                                               ImageReviewSchema.NormalizedRect rect, String comment) {
        return new ImageReviewSchema.Item(
                new ImageReviewSchema.ImageRef(null, attachmentId, cropName), rect, comment);
    }

    @Test
    @DisplayName("已有图片非零时：序号起点接在既有图片之后，且与 modelImages 的下标一一对齐")
    void imageReviewNumberingStartsAfterExistingImages() {
        byte[] primaryBytes = {1};
        byte[] firstCropBytes = {2};
        byte[] secondCropBytes = {3};
        String primary = archive("main.png", primaryBytes);
        String firstCrop = archive("crop-a.png", firstCropBytes);
        String secondCrop = archive("crop-b.png", secondCropBytes);
        ImageReviewSchema schema = new ImageReviewSchema(new ImageReviewSchema.ImageRef(null, primary, "main.png"),
                List.of(item(firstCrop, "crop-a.png", 0.1, new ImageReviewSchema.NormalizedRect(0.1, 0.1, 0.2, 0.2),
                                "图标缩小"),
                        item(secondCrop, "crop-b.png", 0.4, new ImageReviewSchema.NormalizedRect(0.5, 0.5, 0.3, 0.3),
                                "换个颜色")));

        // 已有 2 张普通图片 → 主图是第 3 张，两条裁剪依次是第 4、5 张。
        ChatInputSchemaFormatter.FormattedResult result =
                formatter.format(SESSION, "这些地方改一下", 2, List.of(schema));

        List<Image> images = result.extraImages();
        assertEquals(3, images.size(), "主图 1 张 + 两条裁剪各 1 张");
        assertEquals(Base64.getEncoder().encodeToString(primaryBytes), images.get(0).getBase64Data(), "主图在前");
        assertEquals(Base64.getEncoder().encodeToString(firstCropBytes), images.get(1).getBase64Data(), "裁剪 01");
        assertEquals(Base64.getEncoder().encodeToString(secondCropBytes), images.get(2).getBase64Data(), "裁剪 02");

        String text = result.finalModelText();
        assertTrue(text.contains("第 3 张图片"), text);
        assertTrue(text.contains("第 4 张图片"), text);
        assertTrue(text.contains("第 5 张图片"), text);
        assertTrue(text.indexOf("第 3 张图片") < text.indexOf("第 4 张图片"), "序号必须按图片顺序递增");
        assertTrue(text.indexOf("第 4 张图片") < text.indexOf("第 5 张图片"), "序号必须按图片顺序递增");
        assertTrue(text.startsWith("这些地方改一下"), "用户自由输入仍在最前面");

        ImageReviewSchema persisted = (ImageReviewSchema) result.persistedSchemas().getFirst();
        assertNull(persisted.primaryImage().draftImageId(), "落库态只留会话附件引用");
        assertEquals(primary, persisted.primaryImage().attachmentId());
        assertEquals(List.of(firstCrop, secondCrop),
                persisted.items().stream().map(item -> item.cropImage().attachmentId()).toList());
        assertTrue(persisted.items().stream().allMatch(item -> item.cropImage().draftImageId() == null));
        assertEquals(1, result.persistedSchemas().size());
    }

    @Test
    @DisplayName("失效图片一律拒绝，不静默丢图（丢一张就会让后面的序号整体错位）")
    void expiredCommentImageIsRejected() {
        String primary = archive("main.png", new byte[]{1});
        ImageReviewSchema ghostCrop = new ImageReviewSchema(
                new ImageReviewSchema.ImageRef(null, primary, "main.png"),
                List.of(item("ffffffffffffffff", null, 0, new ImageReviewSchema.NormalizedRect(0, 0, 0.5, 0.5),
                        "看不清")));
        ClientException missingAttachment = assertThrows(ClientException.class,
                () -> formatter.format(SESSION, "", 0, List.of(ghostCrop)));
        assertEquals("图片已失效，请重新上传", missingAttachment.getMessage());

        ImageReviewSchema ghostDraft = new ImageReviewSchema(
                new ImageReviewSchema.ImageRef("no-such-draft", null, "main.png"),
                List.of(item(primary, "crop.png", 0, new ImageReviewSchema.NormalizedRect(0, 0, 0.5, 0.5),
                        "看不清")));
        ClientException missingDraft = assertThrows(ClientException.class,
                () -> formatter.format(SESSION, "", 0, List.of(ghostDraft)));
        assertEquals("图片已失效，请重新上传", missingDraft.getMessage());
    }

    @Test
    @DisplayName("代码行评论复用行评论提示词：措辞只有一份，两个入口不许各说一套")
    void codeReviewRendersExactlyLikeLineReviewPrompt() {
        String path = "D:/Code/LingXi/src/ChatCommand.java";
        CodeReviewSchema schema = new CodeReviewSchema(path,
                List.of(new CodeReviewSchema.Item(18, 19,
                        List.of("public record ChatCommand(", "        String input,"), "这里补上 inputSchemas")));

        ChatInputSchemaFormatter.FormattedResult result = formatter.format(SESSION, "", 0, List.of(schema));

        String expected = LineReviewPrompt.render(new ValidatedLineReview(SESSION, path,
                List.of(new ValidatedLineReview.ResolvedComment(18, 19,
                        List.of("public record ChatCommand(", "        String input,"), "这里补上 inputSchemas"))));
        assertEquals(expected, result.finalModelText());
        assertTrue(result.extraImages().isEmpty(), "行评论不带图");
        assertEquals(List.of(schema), result.persistedSchemas(), "行评论原样落库");
    }
}
