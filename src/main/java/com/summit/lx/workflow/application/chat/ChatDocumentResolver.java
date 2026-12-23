package com.summit.lx.workflow.application.chat;

import com.summit.lx.session.application.port.SessionAttachmentStore;
import com.summit.lx.session.application.port.SessionAttachmentStore.AttachmentFile;
import com.summit.lx.session.domain.model.MessageAttachment;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.utils.UploadRules;
import com.summit.lx.workflow.infrastructure.document.DocumentExtractorRegistry;
import com.summit.lx.workflow.infrastructure.document.PdfIndexCardFormatter;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * 将请求携带的文档/文本附件（{@code attachmentIds}）解析为「模型通道文本 + 展示通道附件清单」。
 *
 * <p>模型通道保持原有协议：Office/纯文本附件提取正文、PDF 附件写入轻量索引卡，均以
 * {@code [文档: 标题]} 代码围栏拼入 {@code modelText}；`@` 引用工作区文件时标题取
 * 元数据里的工作区相对路径（无则回退文件名），模型因此不用再搜一遍才能定位。
 * 展示通道只保留用户输入的干净文本
 * （{@code displayText}）与结构化文件元信息（{@code attachments}），彻底避免把
 * {@code attachmentId} 与工具调用说明书泄漏到用户气泡、待发送队列或编辑重发弹窗。</p>
 *
 * <p>所有文件附件原件均随会话保留在磁盘，供用户点击卡片通过系统默认程序打开，以及重发复用。</p>
 */
@Builder
public class ChatDocumentResolver {

    /** 块与块、以及正文与首个块之间的空行分隔符长度（{@code "\n\n"}）。 */
    private static final int SEPARATOR_CHARS = 2;
    /**
     * 单个文档块除标题与正文外的固定开销：{@code "[文档: "}（5）+ {@code "]\n"}（2）
     * + 围栏与其前后换行（3 + 1 + 1 + 3）。围栏按最小的 3 个反引号计；
     * 正文里本身含反引号时围栏会加长，多出来的部分由累加后的越界判定兜住。
     */
    private static final int BLOCK_OVERHEAD_CHARS = 15;

    private final SessionAttachmentStore sessionAttachments;
    private final DocumentExtractorRegistry extractorRegistry;
    private final PdfIndexCardFormatter pdfIndexCards;
    private final ChatInputRules chatInputRules;

    /**
     * 附件双通道解析结果。
     *
     * @param modelText   拼装后发给模型的完整消息正文（含提取内容 / PDF 索引卡）
     * @param displayText 面向用户展示的干净输入文本（不含附件块与模型指令）
     * @param attachments 结构化文件附件元数据清单（供落库、卡片渲染与点击打开）
     */
    public record ResolvedDocuments(
            @Nullable String modelText,
            @Nullable String displayText,
            List<MessageAttachment> attachments
    ) {

        public ResolvedDocuments {
            attachments = attachments == null ? List.of() : List.copyOf(attachments);
        }
    }

    /**
     * 解析并组装双通道产物。
     *
     * <p><b>预算是自上而下扣的</b>：{@code remainingBudget} 先扣掉已拼好的正文、块间分隔符与
     * 本块的标题开销，再交给提取器，避免超长正文直到末尾校验才被笼统拒收。</p>
     *
     * @param sessionId     最终会话 id（已落库或已初始化）
     * @param rawInput      用户在输入框键入的原始文本（允许为 null 或空白）
     * @param attachmentIds 本轮引用的附件标识列表
     * @return 模型正文、展示正文与附件元信息；超限、失效或不可解析时抛出 {@link ClientException}
     */
    public ResolvedDocuments resolve(long sessionId, @Nullable String rawInput, List<String> attachmentIds) {
        String baseText = rawInput == null ? "" : rawInput.trim();
        List<String> ids = attachmentIds == null ? List.of() : attachmentIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            chatInputRules.check(rawInput);
            return new ResolvedDocuments(rawInput, rawInput, List.of());
        }

        UploadRules.ensureDocumentCount(ids.size());
        int maxChars = chatInputRules.maxChars();
        int usedChars = baseText.isEmpty() ? 0 : baseText.codePointCount(0, baseText.length());

        List<String> blocks = new ArrayList<>(ids.size());
        List<MessageAttachment> resolvedAttachments = new ArrayList<>(ids.size());
        for (String attachmentId : ids) {
            AttachmentFile located = sessionAttachments.locate(sessionId, attachmentId)
                    .orElseThrow(() -> new ClientException("文档附件已失效，请重新上传"));

            String title = located.meta().name();
            String label = blockLabel(located, title);
            int separator = usedChars > 0 ? SEPARATOR_CHARS : 0;
            int headerAllowance = label.codePointCount(0, label.length()) + BLOCK_OVERHEAD_CHARS;
            int remainingBudget = maxChars - usedChars - separator - headerAllowance;
            if (remainingBudget < 1) {
                throw new ClientException("文档「" + title + "」已超出正文剩余额度，请精简前文或减少文档数量");
            }

            boolean pdf = UploadRules.isPdfExtension(located.meta().extension());
            String content;
            Integer pageCount = null;
            if (pdf) {
                PdfIndexCardFormatter.FormattedPdfCard card = pdfIndexCards.formatCard(located);
                content = card.cardText();
                pageCount = card.totalPages();
            } else {
                content = extractInline(located, title, remainingBudget);
            }

            String block = formatBlock(label, content);
            usedChars += separator + block.codePointCount(0, block.length());
            if (usedChars > maxChars) {
                throw new ClientException("文档「" + title + "」解析后的内容超过 " + maxChars
                        + " 个字符上限，请精简或拆分后再发送");
            }
            blocks.add(block);
            resolvedAttachments.add(MessageAttachment.fromStored(located.meta(), pageCount));
        }

        String docsSection = String.join("\n\n", blocks);
        String combinedModelText = baseText.isEmpty() ? docsSection : baseText + "\n\n" + docsSection;
        chatInputRules.check(combinedModelText);
        return new ResolvedDocuments(combinedModelText, baseText, resolvedAttachments);
    }

    private String extractInline(AttachmentFile located, String title, int remainingBudget) {
        String extracted = extractorRegistry.extract(located.path(), located.meta().extension(), remainingBudget);
        if (extracted == null || extracted.isBlank()) {
            throw new ClientException("文档「" + title + "」未包含可提取的文本内容");
        }
        return extracted;
    }

    /** 块标题：有工作区相对来源路径就用它，否则回退文件名。 */
    private static String blockLabel(AttachmentFile located, String name) {
        String sourcePath = located.meta().sourcePath();
        return sourcePath == null || sourcePath.isBlank() ? name : sourcePath;
    }

    private static String formatBlock(String title, String content) {
        String fence = fenceFor(content);
        return "[文档: " + title + "]\n" + fence + "\n" + content + "\n" + fence;
    }

    private static String fenceFor(String content) {
        int maxRun = 0;
        int currentRun = 0;
        for (int i = 0; i < content.length(); i++) {
            if (content.charAt(i) == '`') {
                currentRun++;
                if (currentRun > maxRun) {
                    maxRun = currentRun;
                }
            } else {
                currentRun = 0;
            }
        }
        return "`".repeat(Math.max(3, maxRun + 1));
    }
}
