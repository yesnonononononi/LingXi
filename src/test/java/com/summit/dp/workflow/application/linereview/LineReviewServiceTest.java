package com.summit.dp.workflow.application.linereview;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.session.domain.model.ChatInputSchema;
import com.summit.dp.session.domain.model.CodeReviewSchema;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.workflow.api.request.LineReviewRequest;
import com.summit.dp.workflow.application.chat.ChatAcceptanceVO;
import com.summit.dp.workflow.application.chat.ChatCommand;
import com.summit.dp.workflow.application.chat.ChatService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 行评论送审入口的 Schema 契约（设计 4.3、验收清单第 10 条「已切至 CodeReviewSchema 路径」）。
 *
 * <p>守两件事：正文不再在这里预渲染（措辞演进不该落成一份历史副本，长度上限也只在
 * {@code RequestPreparer} 格式化之后判一次）；校验产物原样映射成 {@link CodeReviewSchema}，
 * 字段一个都不许丢 —— 丢了行号或代码原文，模型就会按另一段代码改。</p>
 */
class LineReviewServiceTest {

    private static final long SESSION_ID = 33L;

    private final LineReviewValidator validator = mock(LineReviewValidator.class);
    private final ChatService chatService = mock(ChatService.class);
    private final LineReviewService service = new LineReviewService(validator, chatService);

    @Test
    @DisplayName("送审只送语义事实：正文留空，校验产物原样映射为单条 CodeReviewSchema")
    void reviewSubmitsCodeReviewSchemaInsteadOfPreRenderedText() {
        ValidatedLineReview review = new ValidatedLineReview(SESSION_ID, "D:/Code/LingXi/src/ChatCommand.java",
                List.of(new ValidatedLineReview.ResolvedComment(18, 19,
                        List.of("public record ChatCommand(", "        String input,"), "这里补上 inputSchemas")));
        when(validator.validate(any())).thenReturn(review);
        when(chatService.acceptCommand(any())).thenReturn(Result.success(
                ChatAcceptanceVO.builder().sessionId(SESSION_ID).turnId(44L).build()));

        service.review(new LineReviewRequest(SESSION_ID, "src/ChatCommand.java", List.of()));

        ArgumentCaptor<ChatCommand> submitted = ArgumentCaptor.forClass(ChatCommand.class);
        verify(chatService).acceptCommand(submitted.capture());
        ChatCommand command = submitted.getValue();

        assertEquals("", command.input(), "正文不在这里拼：渲染由 CodeReviewFormatterStrategy 统一承担");
        List<ChatInputSchema> schemas = command.inputSchemas();
        assertEquals(1, schemas.size());
        CodeReviewSchema schema = (CodeReviewSchema) schemas.getFirst();
        assertEquals(review.absolutePath(), schema.absolutePath());
        assertEquals(1, schema.items().size());
        assertEquals(18, schema.items().getFirst().start());
        assertEquals(19, schema.items().getFirst().end());
        assertEquals(review.comments().getFirst().code(), schema.items().getFirst().code(),
                "代码原文必须逐行搬过去（模型看到的是磁盘真值）");
        assertEquals("这里补上 inputSchemas", schema.items().getFirst().comment());

        assertEquals(SESSION_ID, command.sessionId());
        assertEquals(SubmitMode.AUTO, command.submitMode());
        assertTrue(command.draftImageIds().isEmpty(), "行评论不带草稿图");
        assertTrue(command.attachmentIds().isEmpty(), "行评论不带附件");
        assertNotNull(command.commandId(), "幂等键必须自带");
    }
}
