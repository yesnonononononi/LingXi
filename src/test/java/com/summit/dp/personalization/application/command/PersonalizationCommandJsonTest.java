package com.summit.dp.personalization.application.command;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 个性化命令作为接口层入参时的反序列化契约。
 *
 * <p>该命令是 {@code @Builder} + {@code final id}，没有无参构造，Jackson 只能靠
 * {@code @Jacksonized} 生成的 builder 反序列化。少这个注解，保存个性化设置会在
 * 反序列化阶段直接失败，界面上却只看到「保存失败」。</p>
 */
class PersonalizationCommandJsonTest {

    @Test
    @DisplayName("前端载荷能反序列化进 builder，快捷指令不丢")
    void deserializesFromFrontendPayload() throws Exception {
        PersonalizationCommand command = new ObjectMapper().readValue(
                "{\"replyStyle\":\"humor\",\"title\":\"科比\",\"commonAgentName\":\"小王八\","
                        + "\"customInstruction\":\"毒舌但有用\",\"shortcuts\":{\"send\":\"Ctrl+Enter\"}}",
                PersonalizationCommand.class);

        assertEquals("humor", command.getReplyStyle());
        assertEquals("小王八", command.getCommonAgentName());
        assertEquals(Map.of("send", "Ctrl+Enter"), command.getShortcuts());
    }
}
