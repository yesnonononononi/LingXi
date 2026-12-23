package com.summit.lx.session.application.convert;

import cn.hutool.core.util.IdUtil;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.ToolMessageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.lx.session.domain.model.ChatInputSchema;
import com.summit.lx.session.domain.model.MessageAttachment;
import com.summit.lx.session.domain.model.SessionMessage;
import com.summit.lx.session.domain.model.SessionMessageType;
import com.summit.lx.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** 序列化必须在写入前完成，后续上下文压缩不能改变已接纳历史。 */
@Component
@RequiredArgsConstructor
public class TranscriptRecordAssembler {
    private final ObjectMapper json;

    public List<SessionMessage> build(Long sessionId, Long turnId, List<? extends Message> source, String responseId) {
        return build(sessionId, turnId, source, responseId, UserMessagePayload.empty());
    }

    /**
     * 构造待落库消息行。
     *
     * @param payload 只落 USER 行的结构化载荷（文件附件元数据与输入 Schema）
     */
    public List<SessionMessage> build(Long sessionId, Long turnId, List<? extends Message> source,
                                      String responseId, UserMessagePayload payload) {
        List<SessionMessage> records = new ArrayList<>();
        UserMessagePayload userPayload = payload == null ? UserMessagePayload.empty() : payload;
        for (Message message : source) {
            SessionMessageType type = toMessageType(message);
            String content;
            if (message instanceof ToolMessageEntity tool) content = String.valueOf(tool.getId());
            else {
                try { content = json.writeValueAsString(message); }
                catch (JsonProcessingException error) { throw new ClientException("记录会话消息失败，请重试"); }
            }
            records.add(SessionMessage.builder().id(IdUtil.getSnowflakeNextId()).sessionId(sessionId)
                    .turnId(turnId).type(type).text(content)
                    .attachments(type == SessionMessageType.USER ? userPayload.attachments() : List.of())
                    .inputSchemas(type == SessionMessageType.USER ? userPayload.inputSchemas() : List.of())
                    .createTime(Instant.now())
                    // 身份只挂在 AI 行：一轮里多个工具行共享同一个 responseId，重复值会撞唯一索引。
                    // 幂等本来就以「轮」为单位判定，不需要工具行各存一份。
                    .responseId(type == SessionMessageType.AI ? responseId : null).build());
        }
        return records;
    }

    private static SessionMessageType toMessageType(Message message) {
        if (message instanceof UserMessageEntity) return SessionMessageType.USER;
        if (message instanceof AiMessageEntity) return SessionMessageType.AI;
        if (message instanceof ToolMessageEntity) return SessionMessageType.TOOL;
        return SessionMessageType.SYSTEM;
    }

    /**
     * 只落 USER 行的结构化载荷：文件附件元数据与结构化输入 Schema。
     *
     * <p>两者都只写 USER 行，也都与正文的模型指令解耦 —— 合成一个载荷，落库时不会出现
     * 「只带了附件、把 Schema 丢了」这类参数漏传。</p>
     *
     * @param attachments  用户消息携带的文件附件元数据
     * @param inputSchemas 用户消息携带的结构化输入 Schema
     */
    public record UserMessagePayload(List<MessageAttachment> attachments, List<ChatInputSchema> inputSchemas) {

        public UserMessagePayload {
            attachments = attachments == null ? List.of() : List.copyOf(attachments);
            inputSchemas = inputSchemas == null ? List.of() : List.copyOf(inputSchemas);
        }

        /** 普通用户消息：没有附件也没有 Schema。 */
        public static UserMessagePayload empty() {
            return new UserMessagePayload(List.of(), List.of());
        }
    }
}
