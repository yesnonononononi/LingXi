package com.summit.lx.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.session.application.convert.SessionMessageViewAssembler;
import com.summit.lx.session.domain.model.SessionMessage;
import com.summit.lx.session.domain.model.CodeReviewSchema;
import com.summit.lx.session.domain.model.ImageReviewSchema;
import com.summit.lx.session.domain.model.SessionMessageType;
import com.summit.lx.shared.vo.SessionMessageVO;
import com.summit.lx.shared.vo.CodeReviewSchemaVO;
import com.summit.lx.shared.vo.ChatInputSchemaVO;
import com.summit.lx.shared.vo.ImageReviewSchemaVO;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 纯转换单测：{@link SessionMessageViewAssembler} 只做内存解析、不触达持久化（评审 P1-③）。
 *
 * <p>「一次批量装载工具调用」的不变式由 {@link SessionMessageQueryServiceTest} 覆盖。</p>
 */
class SessionMessageViewAssemblerTest {

    private SessionMessageViewAssembler assembler;

    @BeforeEach
    void setup() {
        ObjectMapper mapper = new ObjectMapper();
        assembler = new SessionMessageViewAssembler(mapper, new ToolCallConverter(mapper));
    }

    @Test
    void textMessagesAndToolRowAreMappedByType() {
        SessionMessageVO user = assembler.toVO(plainMessage(1L, SessionMessageType.USER, "你好"));
        assertEquals("USER", user.getType());
        assertEquals("你好", user.getText());

        SessionMessageVO system = assembler.toVO(plainMessage(2L, SessionMessageType.SYSTEM, "系统提示"));
        assertEquals("SYSTEM", system.getType());
        assertEquals("系统提示", system.getText());

        SessionMessageVO tool = assembler.toVO(toolMessage(3L, "call_abc"));
        assertEquals("TOOL", tool.getType());
        assertEquals("call_abc", tool.getToolCallId(), "TOOL 行 content 即 call_id");
        assertNull(tool.getToolCall(), "纯转换不装载 toolCall（由查询服务批量回填）");
    }

    @Test
    void malformedAiPayloadFallsBackToRawTextInsteadOfThrowing() {
        SessionMessage broken = plainMessage(9L, SessionMessageType.AI, "not-a-json-payload");
        SessionMessageVO vo = assertDoesNotThrow(() -> assembler.toVO(broken));
        assertEquals("AI", vo.getType());
        assertEquals("not-a-json-payload", vo.getText(), "解析失败按原样降级，消息不丢");
    }

    @Test
    void turnIdIsCarriedStraightFromTheStoredRow() {
        // 归属是消息行自己的列：装配器原样透出，不做任何位置或时间戳推断。
        SessionMessage stored = SessionMessage.builder()
                .id(5L)
                .sessionId(7L)
                .turnId(9001L)
                .type(SessionMessageType.USER)
                .text("你好")
                .createTime(Instant.now())
                .build();

        SessionMessageVO vo = assembler.toVO(stored);

        assertEquals(9001L, vo.getTurnId());
    }

    @Test
    void legacyRowWithoutTurnIdKeepsNullOwnership() {
        // 旧数据归属未知必须原样保持 null：不能伪造一个归属，也不能报错。
        SessionMessageVO vo = assembler.toVO(plainMessage(6L, SessionMessageType.USER, "你好"));
        assertNull(vo.getTurnId());
    }

    @Test
    void userRowCarriesInputSchemaViewsWithAttachmentUrlsAndOneBasedIndexes() {
        ImageReviewSchema image = new ImageReviewSchema(
                new ImageReviewSchema.ImageRef(null, "a1b2c3", "panel.png"),
                List.of(new ImageReviewSchema.Item(new ImageReviewSchema.ImageRef(null, "c1c2c3", "crop.png"),
                                new ImageReviewSchema.NormalizedRect(0.1, 0.2, 0.3, 0.4), "图标缩小"),
                        new ImageReviewSchema.Item(new ImageReviewSchema.ImageRef(null, "d1d2d3", null),
                                new ImageReviewSchema.NormalizedRect(0.5, 0.5, 0.4, 0.4), "换个颜色")));
        CodeReviewSchema code = new CodeReviewSchema("D:/Code/LingXi/src/ChatCommand.java",
                List.of(new CodeReviewSchema.Item(18, 18, List.of("public record ChatCommand("), "补上 inputSchemas")));
        SessionMessage stored = SessionMessage.builder()
                .id(8L).sessionId(7L).type(SessionMessageType.USER).text("帮我改这两处")
                .inputSchemas(List.of(image, code)).createTime(Instant.now()).build();

        SessionMessageVO vo = assembler.toVO(stored);

        assertEquals(2, vo.getInputSchemas().size());
        ImageReviewSchemaVO imageVO = assertInstanceOf(ImageReviewSchemaVO.class, vo.getInputSchemas().getFirst());
        assertEquals("image_review", imageVO.type());
        assertEquals("a1b2c3", imageVO.primaryImage().attachmentId());
        assertEquals("/session/7/attachments/a1b2c3", imageVO.primaryImage().url(),
                "评论图下载地址复用会话附件接口，不另走一条通道");
        assertEquals(List.of(1, 2), imageVO.items().stream().map(ImageReviewSchemaVO.Item::index).toList(),
                "气泡里的评论序号从 1 起");
        assertEquals("/session/7/attachments/c1c2c3", imageVO.items().getFirst().cropImage().url());
        assertEquals("图标缩小", imageVO.items().getFirst().comment());

        CodeReviewSchemaVO codeVO = assertInstanceOf(CodeReviewSchemaVO.class, vo.getInputSchemas().getLast());
        assertEquals("code_review", codeVO.type());
        assertEquals("ChatCommand.java", codeVO.fileName(), "界面只展示文件名，不展示整条宿主机路径");
        assertEquals("D:/Code/LingXi/src/ChatCommand.java", codeVO.filePath());
    }

    @Test
    void nonUserRowAndLegacyRowCarryNoInputSchemaViews() {
        CodeReviewSchema code = new CodeReviewSchema("D:/Code/LingXi/src/ChatCommand.java",
                List.of(new CodeReviewSchema.Item(18, 18, List.of("public record ChatCommand("), "补上 inputSchemas")));
        SessionMessage ai = SessionMessage.builder()
                .id(10L).sessionId(7L).type(SessionMessageType.AI).text("回答")
                .inputSchemas(List.of(code)).createTime(Instant.now()).build();

        assertNoSchemas(assembler.toVO(ai), "Schema 属于用户提问，AI 与工具行没有这份语义");
        assertNoSchemas(assembler.toVO(plainMessage(11L, SessionMessageType.USER, "旧数据")),
                "旧数据（无 Schema）降级为空列表，前端走纯文本反解");
    }

    /** 非 USER 行不下发 Schema：前端按可选链降级，空列表与 null 等价。 */
    private static void assertNoSchemas(SessionMessageVO vo, String message) {
        List<ChatInputSchemaVO> schemas = vo.getInputSchemas();
        assertTrue(schemas == null || schemas.isEmpty(), message);
    }

    private static SessionMessage plainMessage(long id, SessionMessageType type, String text) {
        return SessionMessage.builder()
                .id(id)
                .sessionId(7L)
                .type(type)
                .text(text)
                .createTime(Instant.now())
                .build();
    }

    private static SessionMessage toolMessage(long id, String callId) {
        return plainMessage(id, SessionMessageType.TOOL, callId);
    }
}
