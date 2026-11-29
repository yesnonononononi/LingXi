package com.summit.dp.session;

import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.ToolMessageEntity;
import com.summit.dp.session.application.service.ToolCallPairing;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * tool_call 配对判据：齐全原样用，残缺从残缺的那条 AI 消息起整段丢弃。
 *
 * <p>这条判据决定「侧栏看到的上下文到哪为止」。来源会话正挂在等审批时，尾部必然是一条
 * 带调用但没有结果的 AI 消息 —— 那种上下文直接交给模型会带来首轮请求被拒。</p>
 */
class ToolCallPairingTest {

    private static AiMessageEntity aiWithCalls(String... callIds) {
        List<ToolCallRequest> calls = java.util.Arrays.stream(callIds)
                .map(id -> new ToolCallRequest(id, "grep", 0, "{}"))
                .toList();
        return AiMessageEntity.builder().text("调用工具").toolCalls(calls).build();
    }

    private static ToolMessageEntity toolResult(String callId) {
        return ToolMessageEntity.builder().id(callId).name("grep").toolOutput("ok").build();
    }

    @Test
    void completePairingKeepsTheWholeContext() {
        List<Message> messages = List.of(
                AiMessageEntity.builder().text("先看看代码").build(),
                aiWithCalls("call_1", "call_2"),
                toolResult("call_1"),
                toolResult("call_2"),
                AiMessageEntity.builder().text("看完了").build());

        assertEquals(-1, ToolCallPairing.firstUnpairedAiIndex(messages));
        assertSame(messages, ToolCallPairing.trimmedToPairing(messages), "齐全时必须原样返回同一份列表");
    }

    @Test
    void trailingRoundWithoutToolResultIsDropped() {
        List<Message> messages = List.of(
                AiMessageEntity.builder().text("先看看代码").build(),
                aiWithCalls("call_1"),
                toolResult("call_1"),
                aiWithCalls("call_2"));

        assertEquals(3, ToolCallPairing.firstUnpairedAiIndex(messages));
        assertEquals(3, ToolCallPairing.trimmedToPairing(messages).size(), "残缺的那条 AI 消息及其之后都要丢");
    }

    @Test
    void partiallyAnsweredBatchIsTreatedAsIncomplete() {
        List<Message> messages = List.of(
                AiMessageEntity.builder().text("先看看代码").build(),
                aiWithCalls("call_1", "call_2"),
                toolResult("call_1"),
                toolResult("call_2"),
                aiWithCalls("call_3", "call_4"),
                toolResult("call_3"));

        assertEquals(4, ToolCallPairing.firstUnpairedAiIndex(messages),
                "一批调用只回了一半也算残缺，不能只认最后一个");
    }

    @Test
    void newAiMessageBeforeThePendingCallsAreAnsweredBlamesTheEarlierOne() {
        List<Message> messages = List.of(
                aiWithCalls("call_1"),
                AiMessageEntity.builder().text("它自己接着说").build());

        assertEquals(0, ToolCallPairing.firstUnpairedAiIndex(messages));
        assertEquals(List.of(), ToolCallPairing.trimmedToPairing(messages));
    }

    @Test
    void emptyContextIsCompleteAndStaysEmpty() {
        assertEquals(-1, ToolCallPairing.firstUnpairedAiIndex(List.of()));
        assertEquals(-1, ToolCallPairing.firstUnpairedAiIndex(null));
        assertEquals(List.of(), ToolCallPairing.trimmedToPairing(null));
    }

    @Test
    void orphanToolMessageAloneDoesNotBreakTheContext() {
        List<Message> messages = List.of(
                AiMessageEntity.builder().text("没有调用的一轮").build(),
                toolResult("call_unknown"));

        assertEquals(-1, ToolCallPairing.firstUnpairedAiIndex(messages),
                "模型只关心自己发出的调用有没有回音，多一条无主结果不算残缺");
    }
}
