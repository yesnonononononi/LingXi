package com.summit.dp.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.session.application.convert.ToolBlockStatusResolver;
import com.summit.dp.session.application.convert.TurnViewAssembler;
import com.summit.dp.session.application.service.TurnViewService;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.session.domain.model.SessionMessageType;
import com.summit.dp.session.domain.repo.MessageRepository;
import com.summit.dp.shared.vo.block.TurnViewVO;
import com.summit.dp.toolcall.application.convert.ToolCallConverter;
import com.summit.dp.toolcall.domain.repo.ToolCallRepository;
import com.summit.dp.turn.application.port.TurnFileChangeQuery;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.turn.domain.model.TurnAcceptSnapshot;
import com.summit.dp.turn.domain.model.TurnModelSnapshot;
import com.summit.dp.turn.domain.repo.ChatTurnRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 轮次视图必须把「发送意图 / 目标」带出去。
 *
 * <p>前端在气泡上标 `/plan` 全靠这两格：视图里没有，界面就只能靠猜 —— 而那就是造假。
 * 本用例走的是历史分页与实时快照共用的那条装配路径。</p>
 */
class TurnViewSubmitModeTest {

    private static final long SESSION_ID = 9300L;
    private static final long TURN_ID = 9900L;
    private static final long GOAL_ID = 88L;

    private final MessageRepository messageRepository = mock(MessageRepository.class);
    private final ChatTurnRepository chatTurnRepository = mock(ChatTurnRepository.class);
    private final ToolCallRepository toolCallRepository = mock(ToolCallRepository.class);
    private final TurnFileChangeQuery fileChanges = mock(TurnFileChangeQuery.class);
    private final TurnViewService service = new TurnViewService(
            messageRepository,
            chatTurnRepository,
            toolCallRepository,
            new TurnViewAssembler(new ObjectMapper(), new ToolBlockStatusResolver(new ToolCallConverter(new ObjectMapper()))),
            fileChanges);

    @Test
    @DisplayName("计划模式 + 目标：视图同帧带出 submitMode 与 goalId")
    void viewCarriesSubmitModeAndGoal() {
        stubMessages();
        ChatTurn turn = ChatTurn.accept(TURN_ID, SESSION_ID, null,
                new TurnAcceptSnapshot(TurnModelSnapshot.of("deepseek-chat", "deepseek", null),
                        SubmitMode.PLAN, GOAL_ID));
        turn.markRunning(Instant.now());

        TurnViewVO view = service.assembleTurnView(null, turn, 1L).orElseThrow();

        assertEquals("PLAN", view.submitMode(), "视图不带发送意图，界面就没法在气泡上标 /plan");
        assertEquals(GOAL_ID, view.goalId());
    }

    @Test
    @DisplayName("普通提问：submitMode=AUTO、goalId=null，界面据此不渲染任何标签")
    void plainTurnCarriesNothingToMark() {
        stubMessages();
        ChatTurn turn = ChatTurn.accept(TURN_ID, SESSION_ID, null, TurnAcceptSnapshot.plain(null));

        TurnViewVO view = service.assembleTurnView(null, turn, 1L).orElseThrow();

        assertEquals("AUTO", view.submitMode());
        assertNull(view.goalId());
    }

    private void stubMessages() {
        SessionMessage ai = SessionMessage.builder()
                .id(11L).sessionId(SESSION_ID).turnId(TURN_ID)
                .responseId("11")
                .type(SessionMessageType.AI).text("{\"type\":\"AI\",\"thinking\":\"想一下\",\"text\":\"正文\"}")
                .build();
        when(messageRepository.findByTurnIds(anyLong(), anyCollection())).thenReturn(List.of(ai));
        when(toolCallRepository.listByIds(anyCollection())).thenReturn(List.of());
    }
}
