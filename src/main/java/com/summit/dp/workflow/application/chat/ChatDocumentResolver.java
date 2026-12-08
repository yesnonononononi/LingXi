package com.summit.dp.workflow.application.chat;

import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.session.application.port.SessionAttachmentStore.AttachmentFile;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.utils.UploadRules;
import com.summit.dp.workflow.infrastructure.document.DocumentExtractorRegistry;
import com.summit.dp.workflow.infrastructure.document.PdfIndexCardFormatter;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * 将请求携带的文档/文本附件（{@code attachmentIds}）解析并拼入用户消息正文。
 *
 * <p>Office/纯文本附件在受理阶段提取正文，以 {@code [文档: 标题]} 代码围栏拼入用户消息，
 * 随后即可删除临时附件文件；PDF 附件只写入轻量索引卡，保留原件在会话目录中供模型通过
 * {@code read_document} 按页读取，避免整本全文或 Base64 原件在后续轮次中反复重放撑爆上下文预算。</p>
 *
 * <p>本类只负责三件事：正文预算怎么分、块怎么拼、哪些附件可以删。卡片长什么样由
 * {@link PdfIndexCardFormatter} 决定。</p>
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
     * 附件解析结果。
     *
     * @param text                  拼装后的用户消息正文
     * @param consumedAttachmentIds 本轮已完整内联正文、可安全删除的附件标识（PDF 不在列）
     */
    public record ResolvedDocuments(@Nullable String text, List<String> consumedAttachmentIds) {

        public ResolvedDocuments {
            consumedAttachmentIds = consumedAttachmentIds == null ? List.of() : List.copyOf(consumedAttachmentIds);
        }
    }

    /**
     * 解析并拼装用户消息正文，同时返回已内联消费、可清理的附件标识。
     *
     * <p><b>预算是自上而下扣的</b>：{@code remainingBudget} 先扣掉已拼好的正文、块间分隔符与
     * 本块的标题开销，再交给提取器，避免超长正文直到末尾校验才被笼统拒收。</p>
     *
     * @param sessionId     最终会话 id（已落库或已初始化）
     * @param rawInput      用户在输入框键入的原始文本（允许为 null 或空白）
     * @param attachmentIds 本轮引用的附件标识列表
     * @return 正文与可清理附件集合；超限、失效或不可解析时抛出 {@link ClientException}
     */
    public ResolvedDocuments resolve(long sessionId, @Nullable String rawInput, List<String> attachmentIds) {
        String baseText = rawInput == null ? "" : rawInput.trim();
        List<String> ids = attachmentIds == null ? List.of() : attachmentIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .toList();
        if (ids.isEmpty()) {
            chatInputRules.check(rawInput);
            return new ResolvedDocuments(rawInput, List.of());
        }

        UploadRules.ensureDocumentCount(ids.size());
        int maxChars = chatInputRules.maxChars();
        int usedChars = baseText.isEmpty() ? 0 : baseText.codePointCount(0, baseText.length());

        List<String> blocks = new ArrayList<>(ids.size());
        List<String> consumedIds = new ArrayList<>(ids.size());
        for (String attachmentId : ids) {
            AttachmentFile located = sessionAttachments.locate(sessionId, attachmentId)
                    .orElseThrow(() -> new ClientException("文档附件已失效，请重新上传"));

            String title = located.meta().name();
            int separator = usedChars > 0 ? SEPARATOR_CHARS : 0;
            int headerAllowance = title.codePointCount(0, title.length()) + BLOCK_OVERHEAD_CHARS;
            int remainingBudget = maxChars - usedChars - separator - headerAllowance;
            if (remainingBudget < 1) {
                throw new ClientException("文档「" + title + "」已超出正文剩余额度，请精简前文或减少文档数量");
            }

            // PDF 只给索引卡、原件必须留盘；其余格式整篇内联、正文落地后即可删附件。
            // 「能不能删」直接由这条判据决定，不另立一份格式清单。
            boolean pdf = UploadRules.isPdfExtension(located.meta().extension());
            String content = pdf
                    ? pdfIndexCards.format(located)
                    : extractInline(located, title, remainingBudget);
            if (!pdf) {
                consumedIds.add(attachmentId);
            }

            String block = formatBlock(title, content);
            usedChars += separator + block.codePointCount(0, block.length());
            if (usedChars > maxChars) {
                throw new ClientException("文档「" + title + "」解析后的内容超过 " + maxChars
                        + " 个字符上限，请精简或拆分后再发送");
            }
            blocks.add(block);
        }

        String docsSection = String.join("\n\n", blocks);
        String combined = baseText.isEmpty() ? docsSection : baseText + "\n\n" + docsSection;
        chatInputRules.check(combined);
        return new ResolvedDocuments(combined, consumedIds);
    }

    private String extractInline(AttachmentFile located, String title, int remainingBudget) {
        String extracted = extractorRegistry.extract(located.path(), located.meta().extension(), remainingBudget);
        if (extracted == null || extracted.isBlank()) {
            throw new ClientException("文档「" + title + "」未包含可提取的文本内容");
        }
        return extracted;
    }

    /** 按前端 {@code pastedDocument.ts} 同款围栏协议格式化，确保历史卡片正常反解。 */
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
