package com.summit.lx.session.application.service;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.session.application.convert.SessionMessageViewAssembler;
import com.summit.lx.session.domain.model.ChatInputSchema;
import com.summit.lx.session.domain.model.MessageAttachment;
import com.summit.lx.session.domain.model.SessionMessage;
import com.summit.lx.session.domain.repo.MessageRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.vo.SessionMessageVO;
import com.summit.lx.shared.vo.SessionUserMessageItemVO;
import com.summit.lx.shared.vo.SessionUserMessagePageVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 会话内完整用户消息历史分页查询服务。
 *
 * <p>直接基于 {@code session_message} 的 {@code (session_id, type, id)} 复合索引按雪花主键游标分页：
 * 保留原始大小写、时间、图片/附件与结构化输入摘要，根会话、侧栏会话与子会话均适用。</p>
 */
@Service
@RequiredArgsConstructor
public class SessionUserHistoryService {

    private static final int DEFAULT_PAGE_SIZE = 30;
    private static final int MAX_PAGE_SIZE = 100;
    /** 单条历史预览正文最大字符数，避免单条超长粘贴拖大整页载荷。 */
    private static final int MAX_PREVIEW_CHARS = 500;
    /** 单条历史最多回传的附件名数量。 */
    private static final int MAX_ATTACHMENT_NAMES = 3;

    private final SessionAggregateService sessionAggregateService;
    private final MessageRepository messageRepository;
    private final SessionMessageViewAssembler viewAssembler;

    /**
     * 按雪花主键游标倒序分页拉取会话内全部用户消息（最新在前）。
     *
     * @param sessionId 会话 ID
     * @param cursor    上一页最老一条消息的 messageId；为空表示从最新一条开始
     * @param size      单页条数（默认 30，最大 100）
     */
    public Result<SessionUserMessagePageVO> page(Long sessionId, String cursor, Integer size) {
        if (sessionId == null) {
            throw new ClientException("会话ID不能为空");
        }
        sessionAggregateService.requireOwned(sessionId);

        Long cursorId = parseCursor(cursor);
        int pageSize = size == null || size < 1 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);

        long total = messageRepository.countUserMessagesBySessionId(sessionId);
        List<SessionMessage> fetched = messageRepository.findLatestUserMessages(sessionId, cursorId, pageSize + 1);
        boolean hasMore = fetched.size() > pageSize;
        List<SessionMessage> pageRows = hasMore ? fetched.subList(0, pageSize) : fetched;

        List<SessionUserMessageItemVO> records = new ArrayList<>(pageRows.size());
        for (SessionMessage row : pageRows) {
            records.add(toItemVO(row));
        }

        String nextCursor = hasMore && !pageRows.isEmpty()
                ? String.valueOf(pageRows.getLast().getId())
                : null;

        return Result.success(SessionUserMessagePageVO.builder()
                .records(records)
                .nextCursor(nextCursor)
                .hasMore(hasMore)
                .total(total)
                .build());
    }

    private SessionUserMessageItemVO toItemVO(SessionMessage message) {
        SessionMessageVO view = viewAssembler.toVO(message);
        String rawText = view.getText() == null ? "" : view.getText().trim();
        boolean truncated = rawText.length() > MAX_PREVIEW_CHARS;
        String preview = truncated ? safeSubstring(rawText, MAX_PREVIEW_CHARS) : rawText;

        int inlineImageCount = view.getImageUrls() == null ? 0 : view.getImageUrls().size();
        List<MessageAttachment> attachments = message.getAttachments() == null ? List.of() : message.getAttachments();
        int attachmentImageCount = 0;
        int documentCount = 0;
        List<String> attachmentNames = new ArrayList<>();
        for (MessageAttachment attachment : attachments) {
            if (attachment.isImage()) {
                attachmentImageCount++;
            } else {
                documentCount++;
                if (attachmentNames.size() < MAX_ATTACHMENT_NAMES) {
                    attachmentNames.add(attachment.name());
                }
            }
        }

        Set<String> schemaKinds = new LinkedHashSet<>();
        if (message.getInputSchemas() != null) {
            for (ChatInputSchema schema : message.getInputSchemas()) {
                if (schema != null && schema.type() != null && !schema.type().isBlank()) {
                    schemaKinds.add(schema.type());
                }
            }
        }

        return SessionUserMessageItemVO.builder()
                .messageId(message.getId())
                .turnId(message.getTurnId())
                .text(preview)
                .truncated(truncated)
                .imageCount(inlineImageCount + attachmentImageCount)
                .attachmentCount(documentCount)
                .attachmentNames(List.copyOf(attachmentNames))
                .schemaKinds(List.copyOf(schemaKinds))
                .isSupplement(message.getResumeRequestId() != null && !message.getResumeRequestId().isBlank())
                .createTime(message.getCreateTime())
                .build();
    }

    private static Long parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(cursor.trim());
        } catch (NumberFormatException e) {
            throw new ClientException("游标格式不正确: " + cursor);
        }
    }

    private static String safeSubstring(String text, int maxLen) {
        int end = maxLen;
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }
}
