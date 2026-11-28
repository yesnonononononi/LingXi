package com.summit.dp.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.session.application.convert.ToolBlockStatusResolver;
import com.summit.dp.session.application.convert.TurnViewAssembler;
import com.summit.dp.session.application.service.TurnViewService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.session.domain.model.SessionMessageType;
import com.summit.dp.session.domain.repo.MessageRepository;
import com.summit.dp.shared.vo.block.Block;
import com.summit.dp.shared.vo.block.TextBlock;
import com.summit.dp.toolcall.application.convert.ToolCallConverter;
import com.summit.dp.toolcall.domain.repo.ToolCallRepository;
import com.summit.dp.turn.application.port.TurnFileChangeQuery;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.turn.domain.model.ChatTurnStatus;
import com.summit.dp.turn.domain.repo.ChatTurnRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 内部收尾提醒轮不得抢走正文：轮次一旦锁定正文锚点，其后追加的续跑回复只能是过程文本。
 *
 * <p><b>为什么单列</b>：这是「wiki 沉淀提醒把结论挤进过程区」这个缺陷的回归用例。
 * 两条无工具请求的 AI 行同属一轮、轮次 {@code COMPLETED}，唯一差别是轮次有没有锚点 ——
 * 没有锚点时靠 responseId 数值推断（提醒轮的回复更大，抢走正文），有锚点时以锚点为准。
 * 把 {@code resolveConcludingResponseId} 的锚点分支删掉，本用例必红。</p>
 */
class TurnViewServiceBodyAnchorTest {

    private static final long SESSION_ID = 9200L;
    private static final long TURN_ID = 9800L;
    /** 提醒前那条：真正的结论。 */
    private static final String CONCLUSION_RESPONSE_ID = "601";
    /** 回应提醒的那条：responseId 更大。 */
    private static final String REMINDER_REPLY_RESPONSE_ID = "602";

    private final ObjectMapper json = new ObjectMapper();
    private final MessageRepository messageRepository = mock(MessageRepository.class);
    private final ChatTurnRepository chatTurnRepository = mock(ChatTurnRepository.class);
    private final ToolCallRepository toolCallRepository = mock(ToolCallRepository.class);
    private final TurnViewService service = new TurnViewService(
            messageRepository,
            chatTurnRepository,
            toolCallRepository,
            new TurnViewAssembler(json, new ToolBlockStatusResolver(new ToolCallConverter(json))),
            mock(TurnFileChangeQuery.class));

    @Test
    @DisplayName("已锚定：结论是正文，提醒轮的回复退化为过程文本")
    void anchoredTurnKeepsThePreReminderConclusionAsBody() {
        stubTwoAiRows();

        List<Block> blocks = service.assembleTurnView(session(), turn(CONCLUSION_RESPONSE_ID), 1L)
                .orElseThrow().blocks();

        assertTrue(bodyOf(blocks, CONCLUSION_RESPONSE_ID), "结论行必须是正文");
        assertFalse(bodyOf(blocks, REMINDER_REPLY_RESPONSE_ID), "提醒轮回复不得抢正文位");
        assertEquals(1, textBlocks(blocks).stream().filter(TextBlock::isBody).count(),
                "一轮里最多一个正文块");
    }

    @Test
    @DisplayName("未锚定：仍按 responseId 最大的响应判正文（老数据与无提醒轮次的既有口径）")
    void unanchoredTurnFallsBackToTheLargestResponseId() {
        stubTwoAiRows();

        List<Block> blocks = service.assembleTurnView(session(), turn(null), 1L).orElseThrow().blocks();

        assertTrue(bodyOf(blocks, REMINDER_REPLY_RESPONSE_ID), "未锚定时按既有规则取数值最大的响应");
        assertFalse(bodyOf(blocks, CONCLUSION_RESPONSE_ID));
    }

    // ── 构造助手 ──

    private void stubTwoAiRows() {
        when(messageRepository.findByTurnIds(anyLong(), anyCollection())).thenReturn(List.of(
                aiRow(CONCLUSION_RESPONSE_ID, "真正结论"),
                aiRow(REMINDER_REPLY_RESPONSE_ID, "已用 write_wiki 补充记录")));
        when(toolCallRepository.listByIds(anyCollection())).thenReturn(List.of());
    }

    private static List<TextBlock> textBlocks(List<Block> blocks) {
        return blocks.stream().filter(block -> block instanceof TextBlock)
                .map(block -> (TextBlock) block).toList();
    }

    private static boolean bodyOf(List<Block> blocks, String responseId) {
        return textBlocks(blocks).stream()
                .filter(block -> responseId.equals(block.getResponseId()))
                .findFirst().orElseThrow().isBody();
    }

    private Session session() {
        return Session.builder().id(SESSION_ID).rootSessionId(SESSION_ID).build();
    }

    /** 终态轮次，正文锚点按入参决定（{@code null} = 未锚定）。 */
    private static ChatTurn turn(String bodyAnchorResponseId) {
        return ChatTurn.builder()
                .id(TURN_ID)
                .sessionId(SESSION_ID)
                .status(ChatTurnStatus.COMPLETED)
                .bodyAnchorResponseId(bodyAnchorResponseId)
                .build();
    }

    private static SessionMessage aiRow(String responseId, String text) {
        return SessionMessage.builder()
                .id(Long.parseLong(responseId) * 10)
                .sessionId(SESSION_ID)
                .turnId(TURN_ID)
                .responseId(responseId)
                .type(SessionMessageType.AI)
                .text("{\"type\":\"AI\",\"thinking\":\"\",\"text\":\"" + text + "\"}")
                .createTime(Instant.now())
                .build();
    }
}
