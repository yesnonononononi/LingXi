package com.summit.dp.workflow.application.chat;

import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.session.application.port.SessionAttachmentStore.AttachmentFile;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.utils.UploadRules;
import com.summit.dp.workflow.infrastructure.document.DocumentExtractorRegistry;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 将请求携带的文档/文本附件（{@code attachmentIds}）解析为纯文本并拼入用户消息正文。
 *
 * <p>与 {@link ChatImageResolver} 职责分离：图片走多模态 {@code Image} 内容，文档在框架侧没有
 * 通用内容类型，必须在受理阶段按格式注册表提取纯文本，以 {@code [文档: 标题]} 代码围栏拼进
 * 同一份 {@code TextContent}，使历史记录、重发、排队与前端卡片反解保持完全一致的契约。</p>
 */
@Component
@RequiredArgsConstructor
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
    private final ChatInputRules chatInputRules;

    /**
     * 解析并拼装用户消息正文。
     *
     * <p><b>预算是自上而下扣的</b>：{@code remainingBudget} 先扣掉已拼好的正文、块间分隔符与
     * 本块的标题开销，再交给提取器。少扣任何一项，误差都会随文档数累加，最后变成「提取通过了、
     * 拼装后才被拒」，用户看到的是「输入内容超过上限」而不是「哪份文档太长」。</p>
     *
     * @param sessionId     最终会话 id（已落库或已初始化）
     * @param rawInput      用户在输入框键入的原始文本（允许为 null 或空白）
     * @param attachmentIds 本轮引用的附件标识列表
     * @return 拼装后的完整正文；无附件时原样返回 {@code rawInput}（**可能为 {@code null}**，
     *         由调用方按「空消息」判空）；超限、失效或不可解析时抛出 {@link ClientException}
     */
    public @Nullable String compose(long sessionId, @Nullable String rawInput, List<String> attachmentIds) {
        String baseText = rawInput == null ? "" : rawInput.trim();
        List<String> ids = attachmentIds == null ? List.of() : attachmentIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .toList();
        if (ids.isEmpty()) {
            chatInputRules.check(rawInput);
            return rawInput;
        }

        UploadRules.ensureDocumentCount(ids.size());
        int maxChars = chatInputRules.maxChars();
        int usedChars = baseText.isEmpty() ? 0 : baseText.codePointCount(0, baseText.length());

        List<String> blocks = new ArrayList<>(ids.size());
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

            String extracted = extractorRegistry.extract(located.path(), located.meta().extension(), remainingBudget);
            if (extracted == null || extracted.isBlank()) {
                throw new ClientException("文档「" + title + "」未包含可提取的文本内容");
            }

            String block = formatBlock(title, extracted);
            usedChars += separator + block.codePointCount(0, block.length());
            if (usedChars > maxChars) {
                // 正文里本身含反引号时围栏会加长，提取阶段的固定开销估不出来，只能在这里收口。
                throw new ClientException("文档「" + title + "」解析后的内容超过 " + maxChars
                        + " 个字符上限，请精简或拆分后再发送");
            }
            blocks.add(block);
        }

        String docsSection = String.join("\n\n", blocks);
        String combined = baseText.isEmpty() ? docsSection : baseText + "\n\n" + docsSection;
        chatInputRules.check(combined);
        return combined;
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
