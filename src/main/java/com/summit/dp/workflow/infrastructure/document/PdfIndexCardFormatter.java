package com.summit.dp.workflow.infrastructure.document;

import com.summit.dp.session.application.port.SessionAttachmentStore.AttachmentFile;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * 把 PDF 附件排版成用户消息里的轻量索引卡。
 *
 * <p>PDF 不随用户消息展开正文：整本全文会直接顶穿上下文预算，原件字节更不该在后续每一轮
 * 反复重放。索引卡只交代「这是什么、多少页、有哪些书签、用哪个工具怎么读」，真正的正文由模型
 * 通过 {@code read_document} 按页索取。</p>
 *
 * <p>卡片上的读取协议（工具名、参数语义、两种 mode 的适用场景）只写在这一处：模型看到的就是这段
 * 文案，改了工具参数却漏改这里，等于给模型发一份过期的说明书。</p>
 */
@Component
public class PdfIndexCardFormatter {

    private final PdfDocumentReader reader;

    public PdfIndexCardFormatter(PdfDocumentReader reader) {
        this.reader = reader;
    }

    /**
     * 格式化后的 PDF 索引卡结果：含拼入模型上下文的卡片正文与总页数。
     *
     * @param cardText   面向模型的索引卡文本
     * @param totalPages PDF 总页数
     */
    public record FormattedPdfCard(String cardText, int totalPages) {
    }

    /**
     * 排版索引卡（仅文本）。
     *
     * @param attachment 已定位的 PDF 附件
     * @return 拼进模型用户消息正文的卡片文本
     */
    public String format(AttachmentFile attachment) {
        return formatCard(attachment).cardText();
    }

    /**
     * 排版索引卡并带回总页数，避免调用方重复解析 PDF 头信息。
     *
     * @param attachment 已定位的 PDF 附件
     * @return 卡片文本与总页数
     */
    public FormattedPdfCard formatCard(AttachmentFile attachment) {
        PdfDocumentReader.PdfMetadata metadata = reader.inspect(attachment.path());
        String attachmentId = attachment.meta().id();
        StringBuilder sb = new StringBuilder();
        sb.append("PDF 文档（未展开正文，附件已保留在会话中）\n");
        sb.append("attachmentId: ").append(attachmentId).append('\n');
        sb.append("总页数: ").append(metadata.totalPages()).append(" 页\n");
        sb.append("文件大小: ").append(readableSize(attachment.meta().size())).append('\n');
        sb.append("读取方式: 请调用 read_document 工具分页读取，参数传 attachmentId=\"")
                .append(attachmentId)
                .append("\", startPage=1, 可选 endPage；默认 mode=\"text\" 提取文本，遇到扫描件或图表页可传 mode=\"images\" 看图。");
        if (!metadata.outline().isEmpty()) {
            sb.append("\n书签目录:");
            for (PdfDocumentReader.OutlineEntry entry : metadata.outline()) {
                sb.append('\n');
                sb.append("  ".repeat(Math.max(0, entry.level() - 1)));
                sb.append("- ");
                if (entry.page() != null) {
                    sb.append("[第 ").append(entry.page()).append(" 页] ");
                }
                sb.append(entry.title());
            }
        }
        return new FormattedPdfCard(sb.toString(), metadata.totalPages());
    }

    /** 文件大小只用于让用户认出是哪份文件，取一位小数即可。 */
    private static String readableSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        return String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0));
    }
}
