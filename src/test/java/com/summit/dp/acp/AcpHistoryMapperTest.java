package com.summit.dp.acp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.acp.application.AcpHistoryMapper;
import com.summit.dp.acp.application.AcpToolCallProjection;
import com.summit.dp.acp.contract.AcpEvent;
import com.summit.dp.acp.contract.AcpHistoryPage;
import com.summit.dp.shared.vo.block.Block;
import com.summit.dp.shared.vo.block.BlockStatus;
import com.summit.dp.shared.vo.block.TextBlock;
import com.summit.dp.shared.vo.block.ThinkingBlock;
import com.summit.dp.shared.vo.block.ToolBlock;
import com.summit.dp.shared.vo.block.TurnViewVO;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

class AcpHistoryMapperTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final long SESSION_ID = 7L;

    private final AcpHistoryMapper mapper = new AcpHistoryMapper(new AcpToolCallProjection(MAPPER));

    @Test
    void turnReplaysUserThenThinkingTextAndToolDiff() throws Exception {
        Map<String, TurnViewVO> turnViews = new LinkedHashMap<>();
        turnViews.put("1001", view(1001L, 55L, "改一下登录", List.of(
                new ThinkingBlock("thinking:1", "1", 0, BlockStatus.COMPLETE, "先看代码"),
                new TextBlock("text:1", "1", 1, BlockStatus.COMPLETE, true, "改好了"),
                ToolBlock.builder()
                        .blockId(ToolBlock.identity("call-1"))
                        .responseId("1")
                        .order(2)
                        .status(BlockStatus.TOOL_COMPLETED)
                        .toolCallId("call-1")
                        .toolName("edit_file")
                        .arguments("{\"path\":\"src/a.ts\",\"edits\":[{\"oldText\":\"x\",\"newText\":\"y\"}]}")
                        .output("已修改 1 处")
                        .build())));

        List<AcpHistoryPage.Turn> turns = mapper.turns(turnViews);

        assertEquals(1, turns.size());
        AcpHistoryPage.Turn turn = turns.getFirst();
        assertEquals("1001", turn.turnId());
        assertEquals(List.of("user_message_chunk", "agent_thought_chunk", "agent_message_chunk",
                        "tool_call", "tool_call_update"),
                turn.events().stream().map(AcpHistoryMapperTest::wireType).toList());

        AcpEvent.UserMessageChunk user = assertInstanceOf(AcpEvent.UserMessageChunk.class, turn.events().get(0));
        assertEquals("55", user.messageId());
        assertEquals("改一下登录", user.text());

        AcpEvent.ToolCallEvent toolCall = assertInstanceOf(AcpEvent.ToolCallEvent.class, turn.events().get(3));
        JsonNode node = MAPPER.readTree(MAPPER.writeValueAsString(toolCall));
        assertEquals("edit", node.get("kind").asText());
        assertEquals("src/a.ts", node.get("locations").get(0).get("path").asText());
        JsonNode diff = node.get("content").get(0);
        assertEquals("diff", diff.get("type").asText());
        assertEquals("src/a.ts", diff.get("path").asText());
        assertEquals("x", diff.get("oldText").asText());
        assertEquals("y", diff.get("newText").asText());

        AcpEvent.ToolCallUpdateEvent update = assertInstanceOf(AcpEvent.ToolCallUpdateEvent.class, turn.events().get(4));
        assertEquals("completed", update.status());
        assertEquals("已修改 1 处", update.output());
    }

    @Test
    void runningToolCallAndRejectedToolCarryTheirOwnStatusWithoutSpuriousUpdate() {
        List<Block> blocks = List.of(
                ToolBlock.builder()
                        .blockId(ToolBlock.identity("call-running"))
                        .responseId("1")
                        .order(0)
                        .status(BlockStatus.TOOL_STARTED)
                        .toolCallId("call-running")
                        .toolName("read_file")
                        .arguments("{\"path\":\"src/a.ts\"}")
                        .build(),
                ToolBlock.builder()
                        .blockId(ToolBlock.identity("call-rejected"))
                        .responseId("1")
                        .order(1)
                        .status(BlockStatus.TOOL_REJECTED)
                        .toolCallId("call-rejected")
                        .toolName("execute_command")
                        .arguments("{\"command\":\"rm -rf build\"}")
                        .output("用户拒绝")
                        .build());

        Map<String, TurnViewVO> turnViews = Map.of("1002", view(1002L, null, "跑个命令", blocks));

        List<AcpEvent> events = mapper.turns(turnViews).getFirst().events();

        AcpEvent.ToolCallEvent running = assertInstanceOf(AcpEvent.ToolCallEvent.class, events.get(1));
        assertEquals("running", running.status());
        assertEquals("read", running.kind());
        // 没有输出就不补发 update；被拒归 failed，且带输出。
        assertEquals(List.of("user_message_chunk", "tool_call", "tool_call", "tool_call_update"),
                events.stream().map(AcpHistoryMapperTest::wireType).toList());
        assertEquals("failed", ((AcpEvent.ToolCallEvent) events.get(2)).status());
        assertEquals("failed", ((AcpEvent.ToolCallUpdateEvent) events.get(3)).status());
        // 无 userMessageId 的用户消息只丢 messageId，不丢正文。
        assertNull(((AcpEvent.UserMessageChunk) events.get(0)).messageId());
    }

    @Test
    void turnsAreSortedByTurnIdNotByMapOrder() {
        Map<String, TurnViewVO> turnViews = new LinkedHashMap<>();
        turnViews.put("2002", view(2002L, null, "后一轮", List.of()));
        turnViews.put("1001", view(1001L, null, "前一轮", List.of()));

        List<AcpHistoryPage.Turn> turns = mapper.turns(turnViews);

        assertEquals(List.of("1001", "2002"), turns.stream().map(AcpHistoryPage.Turn::turnId).toList());
    }

    private static String wireType(AcpEvent event) {
        try {
            return MAPPER.readTree(MAPPER.writeValueAsString(event)).get("type").asText();
        } catch (Exception serializationFailure) {
            throw new IllegalStateException(serializationFailure);
        }
    }

    private static TurnViewVO view(long turnId, Long userMessageId, String userMessage, List<Block> blocks) {
        return new TurnViewVO(SESSION_ID, turnId, BlockStatus.TURN_COMPLETED, 1L, userMessage,
                List.of(), blocks, null, userMessageId, List.of());
    }
}
