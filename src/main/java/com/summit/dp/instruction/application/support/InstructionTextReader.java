package com.summit.dp.instruction.application.support;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.session.domain.model.SessionMessageType;
import com.summit.dp.shared.vo.block.ToolSurface;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 从落库消息行里取出「用户说了什么」「Agent 最后说了什么」。
 *
 * <p><b>行里的 {@code text} 是序列化后的整个消息实体（JSON），必须反序列化再取 {@code text()}</b>
 * —— 直接把 JSON 串喂给模型是错的。这份口径原先散在预测服务里，现在收成一处：
 * 度量与预测必须读同一份事实，各写一套必然漂移。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InstructionTextReader {

    private final ObjectMapper json;

    /** 该轮最后一条非空用户文本；没有则返回 null。 */
    public String lastUserText(List<SessionMessage> messages) {
        for (int index = messages.size() - 1; index >= 0; index--) {
            SessionMessage message = messages.get(index);
            if (message.getType() != SessionMessageType.USER) {
                continue;
            }
            UserMessageEntity user = parse(message.getText(), UserMessageEntity.class);
            if (user != null && user.text() != null && !user.text().isBlank()) {
                return user.text();
            }
        }
        return null;
    }

    /**
     * 该轮最后一条「没有真实工具请求」的 AI 正文。
     *
     * <p>工具循环里每次模型响应都会落一行 AI，带 toolCalls 的那些是中间态，
     * 拿它们当正文会把工具调用参数喂给预测模型；循环控制信号（{@code execution_finish}）
     * 只表达本轮收尾，按正文取（判据见 {@link ToolSurface}）。</p>
     */
    public String finalAgentText(List<SessionMessage> messages) {
        for (int index = messages.size() - 1; index >= 0; index--) {
            SessionMessage message = messages.get(index);
            if (message.getType() != SessionMessageType.AI) {
                continue;
            }
            AiMessageEntity ai = parse(message.getText(), AiMessageEntity.class);
            if (ai == null || !ToolSurface.renderable(ai.getToolCalls()).isEmpty()) {
                continue;
            }
            if (ai.text() != null && !ai.text().isBlank()) {
                return ai.text();
            }
        }
        return null;
    }

    /** 单条用户消息载荷 → 纯文本；载荷脏或为空返回 null（度量跳过该行，不影响其余样本）。 */
    public String userTextOf(String payload) {
        UserMessageEntity user = parse(payload, UserMessageEntity.class);
        return user == null ? null : user.text();
    }

    /** 历史行可能是脏载荷；解析失败只跳过该行，不让整次预测或度量失败。 */
    private <T> T parse(String content, Class<T> type) {
        if (content == null || content.isBlank()) {
            return null;
        }
        try {
            return json.readValue(content, type);
        } catch (JsonProcessingException error) {
            log.warn("指令预测跳过无法解析的消息行: type={}", type.getSimpleName());
            return null;
        }
    }
}
