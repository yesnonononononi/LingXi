package com.summit.dp.session.application.service;

import com.summit.core.agent.Image;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.session.application.convert.SessionMessageViewAssembler;
import com.summit.dp.session.domain.model.ChatInputSchema;
import com.summit.dp.session.domain.model.MessageAttachment;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.session.domain.model.SessionMessageType;
import com.summit.dp.session.infrastructure.persistence.repository.SessionMessageRepositoryImpl;
import com.summit.dp.shared.vo.SessionMessageVO;
import com.summit.dp.shared.vo.ToolCallVO;
import com.summit.dp.toolcall.application.convert.ToolCallConverter;
import com.summit.dp.toolcall.domain.model.ToolCall;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 会话消息读路径查询服务：把「单条纯转换」与「按给定字典挂载工具调用」<b>显式串联在一个方法</b>内，
 * 杜绝只调转换、漏挂载导致卡片静默丢失（评审 P1-③，推荐改法 b）。
 *
 * <p><b>单页 {@code tool_call} 查询恒为 1 次（设计 §7.1）：</b>这一次查询由调用方
 * （{@link TurnViewService#loadToolCalls}）统一发起 —— 同一批权威工具调用既用来挂载消息 VO，
 * 也用来装配块，两个入口共用同一份字典。本类不再自己查库，否则同一批 CLOB 会被读两遍。
 * 缺行 / JSON 解析失败一律降级（{@code toolCall} 为 {@code null}），消息不丢、不抛异常。</p>
 *
 * <p>转换本身由 {@link SessionMessageViewAssembler}（纯内存、无仓储）承担；本类只做「编排」。</p>
 */
@Service
@RequiredArgsConstructor
public class SessionMessageQueryService {

    private final SessionMessageViewAssembler viewAssembler;
    private final ToolCallConverter toolCallConverter;
    private final SessionMessageRepositoryImpl sessionMessageRepositoryImpl;

    /**
     * 转换 + 用已装载的工具调用字典挂载。
     *
     * @param slice     本页存储态消息（可为 {@code null}）
     * @param toolCalls 已装载的工具调用字典（{@code toolCallId} → 权威工具调用；可为 {@code null}）
     * @return 本页视图 {@link SessionMessageVO} 列表 + 命中（成功挂载 {@code toolCall}）的 TOOL 行数
     */
    public SessionMessageQueryResult query(List<SessionMessage> slice, Map<String, ToolCall> toolCalls) {
        List<SessionMessageVO> records = new ArrayList<>();
        if (slice != null) {
            for (SessionMessage message : slice) {
                records.add(viewAssembler.toVO(message));
            }
        }
        int toolCallCount = attachToolCalls(records, toolCalls);
        return new SessionMessageQueryResult(records, toolCallCount);
    }

    /**
     * 按给定字典挂载工具调用（不再查库）。
     *
     * @return 命中（成功挂载 {@code toolCall}）的 TOOL 行数，用于 {@code SessionMessagePageVO.toolCallCount}
     */
    private int attachToolCalls(List<SessionMessageVO> records, Map<String, ToolCall> toolCalls) {
        if (records == null || records.isEmpty() || toolCalls == null || toolCalls.isEmpty()) {
            return 0;
        }
        Map<String, ToolCallVO> byId = new LinkedHashMap<>();
        for (ToolCall toolCall : toolCalls.values()) {
            if (toolCall != null && toolCall.getId() != null) {
                byId.putIfAbsent(toolCall.getId(), toolCallConverter.toVO(toolCall));
            }
        }
        int matched = 0;
        for (SessionMessageVO vo : records) {
            if (!isToolRow(vo)) {
                continue;
            }
            ToolCallVO toolCall = vo.getToolCallId() == null ? null : byId.get(vo.getToolCallId());
            if (toolCall != null) {
                vo.setToolCall(toolCall);
                matched++;
            }
        }
        return matched;
    }

    private static boolean isToolRow(SessionMessageVO vo) {
        return vo != null && SessionMessageType.TOOL.name().equals(vo.getType());
    }

    /**
     * 按 id 读一条用户消息：视图（校验归属用）与随消息保存的图片一并返回。
     *
     * <p>一次读库而不是两次：含图正文是 CLOB，重发为了校验再读一遍等于把几 MB 读两遍。</p>
     */
    public Result<UserMessageRead> findUserMessage(Long messageId) {
        SessionMessage stored = sessionMessageRepositoryImpl.findById(messageId).orElse(null);
        return Result.success(stored == null ? null
                : new UserMessageRead(viewAssembler.toVO(stored), viewAssembler.toUserImages(stored),
                viewAssembler.toUserAttachments(stored), viewAssembler.toUserInputSchemas(stored)));
    }

    /** 用户消息读取结果：视图 + 图片 + 文件附件元数据 + 结构化输入 Schema。 */
    public record UserMessageRead(SessionMessageVO message, List<Image> images, List<MessageAttachment> attachments,
                                  List<ChatInputSchema> inputSchemas) {

        public UserMessageRead {
            attachments = attachments == null ? List.of() : List.copyOf(attachments);
            inputSchemas = inputSchemas == null ? List.of() : List.copyOf(inputSchemas);
        }

        public UserMessageRead(SessionMessageVO message, List<Image> images) {
            this(message, images, List.of(), List.of());
        }

        /** 兼容不带输入 Schema 的旧构造点（旧数据与普通文本消息）。 */
        public UserMessageRead(SessionMessageVO message, List<Image> images, List<MessageAttachment> attachments) {
            this(message, images, attachments, List.of());
        }
    }

    /** 查询结果：本页消息 VO 列表 + 命中工具调用的行数。 */
    public record SessionMessageQueryResult(List<SessionMessageVO> records, int toolCallCount) {
    }
}
