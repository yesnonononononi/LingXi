package com.summit.dp.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.session.application.convert.ToolBlockEventFacts;
import com.summit.dp.session.application.convert.ToolBlockStatusResolver;
import com.summit.dp.session.application.convert.TurnViewAssembler;
import com.summit.dp.session.application.service.TurnViewService;
import com.summit.dp.session.domain.model.ChatInputSchema;
import com.summit.dp.session.domain.model.CodeReviewSchema;
import com.summit.dp.session.domain.model.ImageReviewSchema;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.session.domain.model.SessionMessageType;
import com.summit.dp.session.domain.repo.MessageRepository;
import com.summit.dp.shared.vo.ChatInputSchemaVO;
import com.summit.dp.shared.vo.CodeReviewSchemaVO;
import com.summit.dp.shared.vo.ImageReviewSchemaVO;
import com.summit.dp.shared.vo.block.TurnViewVO;
import com.summit.dp.toolcall.application.convert.ToolCallConverter;
import com.summit.dp.toolcall.domain.repo.ToolCallRepository;
import com.summit.dp.turn.application.port.TurnFileChangeQuery;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.turn.domain.repo.ChatTurnRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 轮次投影必须带上用户提问的结构化输入 Schema（{@code TurnViewVO.userInputSchemas}）。
 *
 * <p>刷新或切回历史会话后，前端只认轮次视图这一条口径：视图里没有 Schema，图片截取评论就完全不渲染；
 * 代码行评论改成空正文 + Schema 之后，历史里的行评论也会变成空消息。</p>
 */
class TurnViewUserInputSchemasTest {

    private static final long SESSION_ID = 9101L;
    private static final long TURN_ID = 9700L;

    private final ObjectMapper json = new ObjectMapper();
    private final MessageRepository messageRepository = mock(MessageRepository.class);
    private final ChatTurnRepository chatTurnRepository = mock(ChatTurnRepository.class);
    private final ToolCallRepository toolCallRepository = mock(ToolCallRepository.class);
    private final TurnViewAssembler assembler =
            new TurnViewAssembler(json, new ToolBlockStatusResolver(new ToolCallConverter(json)));
    private final TurnViewService service = new TurnViewService(messageRepository, chatTurnRepository,
            toolCallRepository, assembler, mock(TurnFileChangeQuery.class));

    private static ImageReviewSchema imageReview() {
        return new ImageReviewSchema(new ImageReviewSchema.ImageRef(null, "a1b2c3", "panel.png"),
                List.of(new ImageReviewSchema.Item(new ImageReviewSchema.ImageRef(null, "d5e6f7", "crop.png"),
                        new ImageReviewSchema.NormalizedRect(0.1, 0.2, 0.3, 0.4), "图标缩小")));
    }

    private static CodeReviewSchema codeReview() {
        return new CodeReviewSchema("D:/Code/LingXi/src/ChatCommand.java",
                List.of(new CodeReviewSchema.Item(18, 18, List.of("public record ChatCommand("), "补上 inputSchemas")));
    }

    @Test
    @DisplayName("整轮装载路径：轮次视图把已归档 Schema 下发，图片引用带会话附件标识与读取地址")
    void turnViewCarriesArchivedSchemasWithAttachmentUrls() {
        when(messageRepository.findByTurnIds(SESSION_ID, List.of(TURN_ID)))
                .thenReturn(List.of(userRow(11L, List.of(imageReview(), codeReview()))));
        when(toolCallRepository.listByIds(anyCollection())).thenReturn(List.of());

        TurnViewVO view = service.assembleTurnView(session(), turn(TURN_ID), 3L).orElseThrow();

        List<ChatInputSchemaVO> schemas = view.userInputSchemas();
        assertEquals(2, schemas.size());
        ImageReviewSchemaVO image = assertInstanceOf(ImageReviewSchemaVO.class, schemas.getFirst());
        assertEquals("image_review", image.type());
        assertEquals("a1b2c3", image.primaryImage().attachmentId());
        assertEquals("/session/" + SESSION_ID + "/attachments/a1b2c3", image.primaryImage().url(),
                "评论图的读取地址复用会话附件接口");
        assertEquals(1, image.items().getFirst().index(), "气泡里的评论序号从 1 起");
        assertEquals("/session/" + SESSION_ID + "/attachments/d5e6f7", image.items().getFirst().cropImage().url());
        CodeReviewSchemaVO code = assertInstanceOf(CodeReviewSchemaVO.class, schemas.getLast());
        assertEquals("ChatCommand.java", code.fileName());
        assertEquals("D:/Code/LingXi/src/ChatCommand.java", code.filePath());
    }

    @Test
    @DisplayName("旧消息（列升级前落库、没有 Schema）降级为空列表，不留 null")
    void legacyUserRowWithoutSchemasYieldsEmptyList() {
        when(messageRepository.findByTurnIds(SESSION_ID, List.of(TURN_ID)))
                .thenReturn(List.of(userRow(11L, List.of())));
        when(toolCallRepository.listByIds(anyCollection())).thenReturn(List.of());

        TurnViewVO view = service.assembleTurnView(session(), turn(TURN_ID), 1L).orElseThrow();

        assertNotNull(view.userInputSchemas(), "无 Schema 也必须是空列表，不能是 null");
        assertTrue(view.userInputSchemas().isEmpty());
    }

    @Test
    @DisplayName("单块增量路径：用户行来自窄查询，同样带出 Schema（不退回空列表）")
    void singleBlockViewAlsoCarriesUserSchemas() {
        when(messageRepository.findUserMessages(SESSION_ID, TURN_ID))
                .thenReturn(List.of(userRow(11L, List.of(codeReview()))));
        when(toolCallRepository.findForBlockUpsert("call_x")).thenReturn(Optional.empty());
        ToolBlockEventFacts facts = new ToolBlockEventFacts("call_x", "9007199254740992", 0, "read_file", "{}");

        TurnViewVO view = service.assembleToolBlockView(session(), turn(TURN_ID), 5L, facts).orElseThrow();

        assertEquals(1, view.userInputSchemas().size());
        CodeReviewSchemaVO code = assertInstanceOf(CodeReviewSchemaVO.class, view.userInputSchemas().getFirst());
        assertEquals("ChatCommand.java", code.fileName());
    }

    @Test
    @DisplayName("装配器只读已装进来的消息：取本轮最早那条 USER 行的 Schema，没有 USER 行即空")
    void assemblerResolvesSchemasFromEarliestUserRowWithoutQuerying() {
        SessionMessage original = userRow(11L, List.of(codeReview()));
        SessionMessage later = userRow(12L, List.of(imageReview()));

        List<ChatInputSchemaVO> resolved = assembler.resolveUserInputSchemas(TURN_ID, List.of(later, original));

        assertEquals(1, resolved.size());
        assertInstanceOf(CodeReviewSchemaVO.class, resolved.getFirst(), "提问的 Schema 取本轮最早那条 USER 行");
        assertTrue(assembler.resolveUserInputSchemas(TURN_ID, List.of()).isEmpty());
    }

    private Session session() {
        return Session.builder().id(SESSION_ID).rootSessionId(SESSION_ID).build();
    }

    private static ChatTurn turn(long turnId) {
        return ChatTurn.builder().id(turnId).sessionId(SESSION_ID).build();
    }

    private static SessionMessage userRow(long rowId, List<ChatInputSchema> schemas) {
        return SessionMessage.builder()
                .id(rowId).sessionId(SESSION_ID).turnId(TURN_ID)
                .type(SessionMessageType.USER)
                .text("{\"text\":\"帮我改这两处\"}")
                .inputSchemas(schemas)
                .createTime(Instant.now())
                .build();
    }
}
