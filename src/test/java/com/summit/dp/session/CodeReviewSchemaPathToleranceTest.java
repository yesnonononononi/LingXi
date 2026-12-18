package com.summit.dp.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.session.application.convert.SessionMessageViewAssembler;
import com.summit.dp.session.domain.model.CodeReviewSchema;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.session.domain.model.SessionMessageType;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.CodeReviewSchemaVO;
import com.summit.dp.shared.vo.SessionMessageVO;
import com.summit.dp.toolcall.application.convert.ToolCallConverter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 代码行评论的 {@code absolutePath} 落库后可下发的不变式（设计 8.4 下发契约）。
 *
 * <p>{@code inputSchemas} 走 HTTP 请求体进入，{@link CodeReviewSchema} 目前只守住「路径非空白」，
 * 因此任何含 Windows 非法字符的串都能落库。历史读取拼 {@code fileName} 时会用
 * {@link java.nio.file.Path#of} 解析它：解不动就抛 {@link java.nio.file.InvalidPathException}，
 * 一条消息即可让整页历史读不出来 —— 与「坏数据只降级这一条」的既有口径相反。</p>
 *
 * <p>本用例只钉结论，不限手段：不允许「写时放行、读时炸」—— 坏路径要么在构造点单点拒绝，
 * 要么下发时容错。</p>
 */
class CodeReviewSchemaPathToleranceTest {

    /** 含非法冒号：Windows 上 {@code Path.of} 必然抛 InvalidPathException。 */
    private static final String MALFORMED_PATH = "C::\\src\\main\\java\\ChatCommand.java";

    private SessionMessageViewAssembler assembler;

    @BeforeEach
    void setup() {
        ObjectMapper mapper = new ObjectMapper();
        assembler = new SessionMessageViewAssembler(mapper, new ToolCallConverter(mapper));
    }

    @Test
    @DisplayName("可落库的代码评论路径必须可下发：不得在历史读取时抛异常")
    void storedCodeReviewPathMustBeDeliverableOnHistoryRead() {
        CodeReviewSchema schema;
        try {
            schema = new CodeReviewSchema(MALFORMED_PATH,
                    List.of(new CodeReviewSchema.Item(18, 18, List.of("public record ChatCommand("),
                            "补上 inputSchemas")));
        } catch (ClientException rejectedAtConstruction) {
            // 构造点单点拒绝：坏路径进不了库，历史读取自然安全。
            assertNotNull(rejectedAtConstruction.getMessage());
            return;
        }

        SessionMessage stored = SessionMessage.builder()
                .id(21L).sessionId(7L).type(SessionMessageType.USER).text("帮我改一下")
                .inputSchemas(List.of(schema)).createTime(Instant.now()).build();

        SessionMessageVO vo = assertDoesNotThrow(() -> assembler.toVO(stored),
                "路径能落库就必须能下发：历史列表不得因一条消息抛 InvalidPathException");
        assertNotNull(vo.getInputSchemas().getFirst());
    }

    @Test
    @DisplayName("对照：正常路径的 fileName 仍取路径末段，容错不得退化成原样回显")
    void normalPathStillYieldsFileName() {
        CodeReviewSchema schema = new CodeReviewSchema("D:/Code/LingXi/src/ChatCommand.java",
                List.of(new CodeReviewSchema.Item(18, 18, List.of("public record ChatCommand("),
                        "补上 inputSchemas")));
        SessionMessage stored = SessionMessage.builder()
                .id(22L).sessionId(7L).type(SessionMessageType.USER).text("帮我改一下")
                .inputSchemas(List.of(schema)).createTime(Instant.now()).build();

        SessionMessageVO vo = assembler.toVO(stored);

        assertEquals(1, vo.getInputSchemas().size());
        CodeReviewSchemaVO codeVO = assertInstanceOf(CodeReviewSchemaVO.class, vo.getInputSchemas().getFirst());
        assertEquals("ChatCommand.java", codeVO.fileName());
    }
}
