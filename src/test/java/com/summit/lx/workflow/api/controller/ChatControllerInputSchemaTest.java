package com.summit.lx.workflow.api.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.session.domain.model.ChatInputSchema;
import com.summit.lx.session.domain.model.CodeReviewSchema;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.workflow.application.chat.ChatAcceptanceVO;
import com.summit.lx.workflow.application.chat.ChatCommand;
import com.summit.lx.workflow.application.chat.ChatInputRules;
import com.summit.lx.workflow.application.chat.ChatService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 表单 {@code inputSchemas} 的接口契约（设计第 4 章、第 10 章验收清单第 7 条）。
 *
 * <p>多态的 {@code List<ChatInputSchema>} 无法靠 {@code @ModelAttribute} 直接绑定，控制器以原文
 * 字符串收进来再解析：这里钉住「合法 JSON 进命令 / 非法 JSON 报格式不合法 / Schema 违规原话透出 /
 * 空串视为不带」四条边界，避免用户只看到一句无从下手的通用报错。</p>
 */
class ChatControllerInputSchemaTest {

    private static final String CODE_REVIEW_JSON = "[{\"type\":\"code_review\","
            + "\"absolutePath\":\"D:/Code/LingXi/src/ChatCommand.java\","
            + "\"items\":[{\"start\":18,\"end\":18,\"code\":[\"public record ChatCommand(\"],"
            + "\"comment\":\"补上 inputSchemas\"}]}]";

    private final ChatService service = mock(ChatService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ChatController(service, null, null,
            new ChatInputRules(200_000), new ObjectMapper())).build();

    private void stubAccepted() {
        when(service.acceptCommand(any())).thenReturn(Result.success(
                ChatAcceptanceVO.builder().sessionId(42L).turnId(43L).build()));
    }

    @Test
    @DisplayName("合法 JSON 解析进命令：多态 type 还原成对应的 Schema")
    void legalJsonReachesTheCommand() throws Exception {
        stubAccepted();

        mvc.perform(multipart("/a/completion/commands")
                        .param("input", "帮我改一下").param("sessionId", "42")
                        .param("inputSchemas", CODE_REVIEW_JSON))
                .andExpect(status().isOk());

        ArgumentCaptor<ChatCommand> command = ArgumentCaptor.forClass(ChatCommand.class);
        verify(service).acceptCommand(command.capture());
        List<ChatInputSchema> schemas = command.getValue().inputSchemas();
        assertEquals(1, schemas.size());
        CodeReviewSchema schema = assertInstanceOf(CodeReviewSchema.class, schemas.getFirst());
        assertEquals("D:/Code/LingXi/src/ChatCommand.java", schema.absolutePath());
        assertEquals("补上 inputSchemas", schema.items().getFirst().comment());
    }

    @Test
    @DisplayName("空串与缺省都视为不带 Schema")
    void blankInputSchemasMeansNoSchema() throws Exception {
        stubAccepted();

        mvc.perform(multipart("/a/completion/commands")
                        .param("input", "随便问一句").param("sessionId", "42")
                        .param("inputSchemas", "  "))
                .andExpect(status().isOk());

        ArgumentCaptor<ChatCommand> command = ArgumentCaptor.forClass(ChatCommand.class);
        verify(service).acceptCommand(command.capture());
        assertTrue(command.getValue().inputSchemas().isEmpty());
    }

    @Test
    @DisplayName("不是合法 JSON 或未知 Schema 类型：统一报「inputSchemas 格式不合法」")
    void malformedJsonIsRejectedWithFormatMessage() {
        assertEquals("inputSchemas 格式不合法", clientMessage(() ->
                mvc.perform(multipart("/a/completion/commands")
                        .param("input", "x").param("sessionId", "42").param("inputSchemas", "not-json"))));
        assertEquals("inputSchemas 格式不合法", clientMessage(() ->
                mvc.perform(multipart("/a/completion/commands")
                        .param("input", "x").param("sessionId", "42")
                        .param("inputSchemas", "[{\"type\":\"unknown_schema\"}]"))));
    }

    @Test
    @DisplayName("Schema 自身约束不满足：业务原话必须原样透出，不能被通用格式报错吞掉")
    void schemaConstraintMessagePassesThrough() {
        String emptyItems = "[{\"type\":\"code_review\","
                + "\"absolutePath\":\"D:/Code/LingXi/src/ChatCommand.java\",\"items\":[]}]";
        assertEquals("代码评论至少要有一条评论", clientMessage(() ->
                mvc.perform(multipart("/a/completion/commands")
                        .param("input", "x").param("sessionId", "42").param("inputSchemas", emptyItems))));
    }

    /** 从异常链里取业务异常原话：standalone 装配没有全局异常处理器，异常会包在 Servlet 异常里抛出。 */
    private static String clientMessage(Executable action) {
        Throwable thrown = assertThrows(Throwable.class, action);
        for (Throwable cursor = thrown; cursor != null; cursor = cursor.getCause()) {
            if (cursor instanceof ClientException client) {
                return client.getMessage();
            }
        }
        return fail("异常链里没有 ClientException: " + thrown);
    }
}
