package com.summit.lx.model;

import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.api.ChatRequestEntity;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.SystemMessageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.model.ModelGateway;
import com.summit.core.model.ModelProtocol;
import com.summit.core.model.command.ModelChatCommand;
import com.summit.lx.model.application.service.SingleTurnChat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单轮文本调用点：无工具消息组装、配置原样透传与失败口径。
 *
 * <p>路由、重试与用量结算已下沉到框架 {@link ModelGateway}，业务侧只剩「把话组装成
 * {@link ModelChatCommand}」这一件事，因此本类只锁这三条契约：命令内容、配置透传、异常出口。</p>
 */
class SingleTurnChatTest {

    private static final String SYSTEM_PROMPT = "系统提示";
    private static final String CONTENT = "用户内容";
    /** 旁路调用随请求下发的动态请求头（由旁路模型的动态模板按会话上下文渲染而来）。 */
    private static final Map<String, String> REQUEST_HEADERS = Map.of("X-Session", "sess-1");

    private final ModelGateway gateway = mock(ModelGateway.class);
    private final SingleTurnChat chat = new SingleTurnChat(gateway);
    private final ChatResponseEntity reply = ChatResponseEntity.builder()
            .aiMessageEntity(AiMessageEntity.builder().text("模型输出").build()).build();

    private final TextModelConfig config = TextModelConfig.builder()
            .protocol(ModelProtocol.OPENAI).modelName("text-model")
            .baseUrl("https://example.invalid/v1").apiKey("test-key").build();

    @BeforeEach
    void stubGateway() throws Exception {
        when(gateway.invoke(any(), eq(ModelChatCommand.class), any())).thenReturn(reply);
    }

    @Test
    @SuppressWarnings("unchecked")
    void chatSendsOnlySystemAndUserMessagesWithoutTools() throws Exception {
        ChatResponseEntity response = chat.call(config, REQUEST_HEADERS, SYSTEM_PROMPT, CONTENT);

        assertSame(reply, response, "网关返回的响应必须原样交给调用方");
        ArgumentCaptor<Supplier<ModelChatCommand>> commands = ArgumentCaptor.forClass(Supplier.class);
        verify(gateway).invoke(any(), eq(ModelChatCommand.class), commands.capture());
        ModelChatCommand command = commands.getValue().get();
        ChatRequestEntity request = command.chatRequest();
        assertFalse(command.streaming(), "旁路调用不需要流式");
        assertEquals(List.of(), request.getTools());
        assertEquals(REQUEST_HEADERS, request.headersOrEmpty(), "动态请求头必须随请求一起交给网关");
        assertEquals(REQUEST_HEADERS, command.requestHeaders(), "命令侧请求头与请求实体同源");
        assertEquals(2, request.getMessages().size());
        assertInstanceOf(SystemMessageEntity.class, request.getMessages().getFirst());
        assertInstanceOf(UserMessageEntity.class, request.getMessages().getLast());
        assertEquals(SYSTEM_PROMPT, request.getMessages().getFirst().text());
        assertEquals(CONTENT, request.getMessages().getLast().text());
    }

    @Test
    void theCallerConfigurationReachesTheGatewayUnchanged() throws Exception {
        chat.call(config, REQUEST_HEADERS, SYSTEM_PROMPT, CONTENT);

        ArgumentCaptor<TextModelConfig> selected = ArgumentCaptor.forClass(TextModelConfig.class);
        verify(gateway).invoke(selected.capture(), eq(ModelChatCommand.class), any());
        assertSame(config, selected.getValue(), "配置必须原样透传：调用方已经按自己的用途改过预算与超时");
        assertEquals(ModelProtocol.OPENAI, selected.getValue().getProtocol());
        assertEquals("text-model", selected.getValue().getModelName());
    }

    @Test
    void runtimeFailureIsPropagatedUnchanged() throws Exception {
        IllegalStateException failure = new IllegalStateException("provider-secret");
        when(gateway.invoke(any(), eq(ModelChatCommand.class), any())).thenThrow(failure);

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> chat.call(config, REQUEST_HEADERS, SYSTEM_PROMPT, CONTENT));
        assertSame(failure, thrown, "运行期异常不能被包装：上层按原类型判定失败原因");
    }

    @Test
    void checkedFailureBecomesIllegalStateWithChineseMessage() throws Exception {
        when(gateway.invoke(any(), eq(ModelChatCommand.class), any())).thenThrow(new IOException("socket closed"));

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> chat.call(config, REQUEST_HEADERS, SYSTEM_PROMPT, CONTENT));
        assertEquals("单轮文本调用失败", thrown.getMessage());
        assertInstanceOf(IOException.class, thrown.getCause());
    }

    @Test
    void blankContentIsSentAsIsInsteadOfBeingSwallowed() throws Exception {
        // 输入校验在调用方：这里只保证空串不会被静默替换成别的内容。
        chat.call(config, REQUEST_HEADERS, SYSTEM_PROMPT, "  ");

        ArgumentCaptor<Supplier<ModelChatCommand>> commands = ArgumentCaptor.forClass(Supplier.class);
        verify(gateway).invoke(any(), eq(ModelChatCommand.class), commands.capture());
        ModelChatCommand command = commands.getValue().get();
        assertTrue(command.chatRequest().getMessages().getLast().text().isBlank());
    }
}
