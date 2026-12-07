package com.summit.dp.workflow.application.chat;

import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.session.application.port.SessionAttachmentStore.AttachmentFile;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.utils.UploadRules;
import com.summit.dp.workflow.infrastructure.document.DocumentExtractorRegistry;
import lombok.RequiredArgsConstructor;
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

    private final SessionAttachmentStore sessionAttachments;
    private final DocumentExtractorRegistry extractorRegistry;
    private final ChatInputRules chatInputRules;

    /**
     * 解析并拼装用户消息正文。
     *
     * @param sessionId     最终会话 id（已落库或已初始化）
     * @param rawInput      用户在输入框键入的原始文本（允许为 null 或空白）
     * @param attachmentIds 本轮引用的附件标识列表
     * @return 拼装后的完整正文；超限、失效或不可解析时抛出 {@link ClientException}
     */
    public String compose(long sessionId, String rawInput, List<String> attachmentIds) {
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
            int headerAllowance = title.codePointCount(0, title.length()) + 24;
            int remainingBudget = Math.max(1, maxChars - usedChars - headerAllowance);

            String extracted = extractorRegistry.extract(located.path(), located.meta().extension(), remainingBudget);
            if (extracted == null || extracted.isBlank()) {
                throw new ClientException("文档「" + title + "」未包含可提取的文本内容");
            }

            String block = formatBlock(title, extracted);
            usedChars += block.codePointCount(0, block.length()) + 2;
            if (usedChars > maxChars) {
                throw new ClientException("文档解析后的内容超过 " + maxChars + " 个字符上限，请精简或拆分后再发送");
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
