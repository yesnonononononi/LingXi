package com.summit.dp.workflow.application.turn;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.agent.Image;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopMessages;
import com.summit.dp.execution.ExecutionEventMetadata;
import com.summit.dp.turn.domain.repo.ChatTurnRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 正文锚点的写入前提：轮次身份、响应身份、可见内容三者齐备才写，其余一律跳过。
 *
 * <p>锚点只是展示判定的输入，任何前提不成立时都不得写入 —— 锚到一条没有正文的响应上，
 * 会让整轮连一个正文块都没有，比不锚更糟。</p>
 */
class TurnBodyAnchorRecorderTest {

    private static final long TURN_ID = 7700L;
    private static final String RESPONSE_ID = "501";

    private ChatTurnRepository chatTurnRepository;
    private TurnBodyAnchorRecorder recorder;

    @BeforeEach
    void setUp() {
        chatTurnRepository = mock(ChatTurnRepository.class);
        recorder = new TurnBodyAnchorRecorder(chatTurnRepository);
    }

    @Test
    @DisplayName("有轮次身份 + 有回复正文 → 按「轮次 + 该响应身份」锁定锚点")
    void locksAnchorOnTheResponseBeingConcluded() {
        recorder.lock(context(turnMetadata(TURN_ID), response(RESPONSE_ID, "结论正文", List.of())));

        verify(chatTurnRepository).lockBodyAnchor(TURN_ID, RESPONSE_ID);
    }

    @Test
    @DisplayName("纯图片回复也算正文：只要成块就锁")
    void locksAnchorForImageOnlyResponse() {
        recorder.lock(context(turnMetadata(TURN_ID), response(RESPONSE_ID, "  ", List.of(image()))));

        verify(chatTurnRepository).lockBodyAnchor(TURN_ID, RESPONSE_ID);
    }

    @Test
    @DisplayName("回复没有任何可见内容 → 不锁（锚空响应会让整轮没有正文）")
    void skipsWhenResponseHasNoVisibleContent() {
        recorder.lock(context(turnMetadata(TURN_ID), response(RESPONSE_ID, "   ", List.of())));

        verifyNoInteractions(chatTurnRepository);
    }

    @Test
    @DisplayName("没有模型响应 → 不锁")
    void skipsWhenThereIsNoResponse() {
        recorder.lock(context(turnMetadata(TURN_ID), null));

        verifyNoInteractions(chatTurnRepository);
    }

    @Test
    @DisplayName("旧检查点没有轮次身份 → 不锁")
    void skipsWhenTurnIdentityIsUnknown() {
        recorder.lock(context(ExecutionEventMetadata.of(1L, 1L, null, null, 1L),
                response(RESPONSE_ID, "结论正文", List.of())));

        verifyNoInteractions(chatTurnRepository);
    }

    // ── 构造助手 ──

    private static Map<String, Object> turnMetadata(Long turnId) {
        return ExecutionEventMetadata.of(1L, 1L, turnId, null, 1L);
    }

    private static Image image() {
        return Image.from(java.net.URI.create("file:///tmp/generated.png"));
    }

    private static ChatResponseEntity response(String responseId, String text, List<Image> images) {
        return ChatResponseEntity.builder()
                .responseId(responseId)
                .aiMessageEntity(AiMessageEntity.builder().text(text).images(images).build())
                .build();
    }

    private static LoopContext context(Map<String, Object> eventMetaData, ChatResponseEntity response) {
        AgentRequest request = AgentRequest.builder()
                .runtimeParameters(AgentRuntimeParameters.builder().eventMetaData(eventMetaData).build())
                .build();
        Execution execution = Execution.builder().id("9001").agentRequest(request)
                .messages(new ArrayList<>()).build();
        LoopMessages messages = LoopMessages.builder().execution(execution).response(response).build();
        return LoopContext.withCompactionCounter(messages, null, () -> 0, null, added -> { });
    }
}
