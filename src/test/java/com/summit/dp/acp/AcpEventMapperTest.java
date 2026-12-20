package com.summit.dp.acp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.compact.ContextUsageMetric;
import com.summit.core.conversation.event.AgentCompleteTextEvent;
import com.summit.core.conversation.event.ContextUpdateEvent;
import com.summit.core.conversation.event.ToolCallEndEvent;
import com.summit.core.conversation.event.ToolCallStartEvent;
import com.summit.core.tool.ToolCallStatus;
import com.summit.dp.acp.application.AcpEventMapper;
import com.summit.dp.acp.application.AcpReplyTextProjection;
import com.summit.dp.acp.application.AcpToolCallProjection;
import com.summit.dp.acp.contract.AcpEvent;
import com.summit.dp.acp.contract.StreamEnvelope;
import com.summit.dp.shared.event.BlockEventType;
import com.summit.dp.shared.vo.block.BlockOrder;
import com.summit.dp.shared.vo.block.BlockStatus;
import com.summit.dp.shared.vo.block.TextBlock;
import com.summit.dp.shared.vo.block.ThinkingBlock;
import com.summit.dp.shared.vo.block.TurnViewVO;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcpEventMapperTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final long SESSION_ID = 7L;

    private final AcpEventMapper mapper = new AcpEventMapper(MAPPER, new AcpToolCallProjection(MAPPER),
            new AcpReplyTextProjection());

    @Test
    void toolCallStartCarriesKindLocationsAndDiffProjectedFromArgs() throws Exception {
        StreamEnvelope envelope = mapper.mapEvent(SESSION_ID, new ToolCallStartEvent(
                "call-1", "exec-3", "edit_file",
                "{\"path\":\"src/a.ts\",\"edits\":[{\"oldText\":\"x\",\"newText\":\"y\"}]}",
                "resp-1", 0));

        AcpEvent.ToolCallEvent toolCall = assertInstanceOf(AcpEvent.ToolCallEvent.class, envelope.event());
        JsonNode node = MAPPER.readTree(MAPPER.writeValueAsString(toolCall));
        assertEquals("tool_call", node.get("type").asText());
        assertEquals("running", node.get("status").asText());
        assertEquals("edit", node.get("kind").asText());
        assertEquals("src/a.ts", node.get("locations").get(0).get("path").asText());
        assertEquals("y", node.get("content").get(0).get("newText").asText());
    }

    @Test
    void toolCallEndMapsFailureStatusesToFailed() {
        StreamEnvelope envelope = mapper.mapEvent(SESSION_ID, new ToolCallEndEvent(
                "call-1", "exec-3", "resp-1", "edit_file", "{}", "boom",
                ToolCallStatus.TIMED_OUT, 0));

        AcpEvent.ToolCallUpdateEvent update = assertInstanceOf(AcpEvent.ToolCallUpdateEvent.class, envelope.event());
        assertEquals("failed", update.status());
    }

    @Test
    void contextUpdateProjectsToAcpUsageUpdateWithUsedAndSize() throws Exception {
        StreamEnvelope envelope = mapper.mapEvent(SESSION_ID, new ContextUpdateEvent(
                "exec-1", ContextUpdateEvent.Phase.UPDATE,
                ContextUsageMetric.of(51060, 524288), ""));

        AcpEvent.UsageUpdate usage = assertInstanceOf(AcpEvent.UsageUpdate.class, envelope.event());
        assertEquals(51060L, usage.used());
        assertEquals(524288L, usage.size());

        String json = MAPPER.writeValueAsString(usage);
        assertEquals("{\"type\":\"usage_update\",\"used\":51060,\"size\":524288}", json);
    }

    @Test
    void contextUpdateWithoutWindowKeepsExtensionInsteadOfFabricatingSize() {
        StreamEnvelope envelope = mapper.mapEvent(SESSION_ID, new ContextUpdateEvent(
                "exec-2", ContextUpdateEvent.Phase.SQUEEZE_STARTED,
                ContextUsageMetric.of(1200, 0), "squeeze"));

        AcpEvent.LxExtensionEvent extension = assertInstanceOf(AcpEvent.LxExtensionEvent.class, envelope.event());
        assertEquals("lx.context_update", extension.name());
    }

    /**
     * 非流式配置下后端不逐片下发正文，正文只出现在轮次块视图里；
     * 投影必须让 ACP 客户端照样收到标准正文分片，否则客户端整轮看不到回复。
     */
    @Test
    void turnSnapshotProjectsReplyTextEvenWhenBackendDoesNotStream() {
        List<StreamEnvelope> envelopes = mapper.mapBusiness(SESSION_ID, BlockEventType.TURN_SNAPSHOT,
                snapshotPayload(List.of(textBlock("resp-1", "hello")), List.of()));

        assertEquals(List.of("hello"), messageTexts(envelopes));
        assertEquals("resp-1", firstMessageChunk(envelopes).messageId());
        // 同一份快照重复到达（用量变化会重发整轮视图）不得让客户端重复出字。
        assertTrue(messageTexts(mapper.mapBusiness(SESSION_ID, BlockEventType.TURN_SNAPSHOT,
                snapshotPayload(List.of(textBlock("resp-1", "hello")), List.of()))).isEmpty());
    }

    @Test
    void turnSnapshotProjectsThinkingBlockAsThoughtChunk() {
        List<StreamEnvelope> envelopes = mapper.mapBusiness(SESSION_ID, BlockEventType.TURN_SNAPSHOT,
                snapshotPayload(List.of(textBlock("resp-1", "hello")), List.of(thinkingBlock("resp-1", "thinking"))));

        assertEquals(List.of("hello"), messageTexts(envelopes));
        assertEquals(List.of("thinking"), thoughtTexts(envelopes));
    }

    @Test
    void streamedDeltasSuppressTheSameTextFromCompletionAndSnapshot() {
        List<String> streamed = new ArrayList<>();
        streamed.addAll(messageTexts(mapper.mapBusiness(SESSION_ID, "PARTIAL_TEXT",
                Map.of("responseId", "resp-2", "content", "hel", "executionId", "exec-3"))));
        streamed.addAll(messageTexts(mapper.mapBusiness(SESSION_ID, "PARTIAL_TEXT",
                Map.of("responseId", "resp-2", "content", "lo", "executionId", "exec-3"))));
        assertEquals(List.of("hel", "lo"), streamed);

        assertTrue(messageTexts(mapper.mapBusiness(SESSION_ID, "COMPLETE_TEXT",
                Map.of("responseId", "resp-2", "content", "hello", "executionId", "exec-3"))).isEmpty());
        assertTrue(messageTexts(mapper.mapBusiness(SESSION_ID, BlockEventType.TURN_SNAPSHOT,
                snapshotPayload(List.of(textBlock("resp-2", "hello")), List.of()))).isEmpty());
    }

    /** 分片丢了尾巴（上游中途才切流/被截断）时，完整文字只补发水位之后的剩余部分。 */
    @Test
    void completionTextTailsOnlyTheUnstreamedRemainder() {
        mapper.mapBusiness(SESSION_ID, "PARTIAL_TEXT",
                Map.of("responseId", "resp-3", "content", "he", "executionId", "exec-4"));

        assertEquals(List.of("llo world"), messageTexts(mapper.mapBusiness(SESSION_ID, "COMPLETE_TEXT",
                Map.of("responseId", "resp-3", "content", "hello world", "executionId", "exec-4"))));
    }

    @Test
    void aiMessageProjectsTextAndThinkingOnce() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("responseId", "resp-4");
        payload.put("executionId", "exec-5");
        payload.put("text", "answer");
        payload.put("thinking", "reasoning");

        List<StreamEnvelope> envelopes = mapper.mapBusiness(SESSION_ID, "AI_MESSAGE", payload);

        assertEquals(List.of("answer"), messageTexts(envelopes));
        assertEquals(List.of("reasoning"), thoughtTexts(envelopes));
        // 同一轮的块视图随后到达时，正文与思考都已下发过，不得再补一遍。
        List<StreamEnvelope> snapshot = mapper.mapBusiness(SESSION_ID, BlockEventType.TURN_SNAPSHOT,
                snapshotPayload(List.of(textBlock("resp-4", "answer")), List.of(thinkingBlock("resp-4", "reasoning"))));
        assertTrue(messageTexts(snapshot).isEmpty());
        assertTrue(thoughtTexts(snapshot).isEmpty());
    }

    @Test
    void completionEventProjectsTextThroughTheSameWatermark() {
        StreamEnvelope first = mapper.mapEvent(SESSION_ID, AgentCompleteTextEvent.builder()
                .executionId("exec-6").responseId("resp-5").content("done").build());
        assertEquals("done", assertInstanceOf(AcpEvent.AgentMessageChunk.class, first.event()).text());

        assertEquals(null, mapper.mapEvent(SESSION_ID, AgentCompleteTextEvent.builder()
                .executionId("exec-6").responseId("resp-5").content("done").build()));
    }

    private static BlockEventType.BlockEventPayload snapshotPayload(List<TextBlock> textBlocks,
                                                                    List<ThinkingBlock> thinkingBlocks) {
        List<com.summit.dp.shared.vo.block.Block> blocks = new ArrayList<>(thinkingBlocks);
        blocks.addAll(textBlocks);
        TurnViewVO view = new TurnViewVO(SESSION_ID, 99L, BlockStatus.TURN_COMPLETED, 3L, "hello?", List.of(),
                blocks, null, null);
        return new BlockEventType.BlockEventPayload(SESSION_ID, 99L, 3L, view);
    }

    private static TextBlock textBlock(String responseId, String text) {
        return new TextBlock(TextBlock.identity(responseId), responseId, BlockOrder.text(),
                BlockStatus.COMPLETE, true, text);
    }

    private static ThinkingBlock thinkingBlock(String responseId, String text) {
        return new ThinkingBlock(ThinkingBlock.identity(responseId), responseId, BlockOrder.thinking(),
                BlockStatus.COMPLETE, text);
    }

    private static List<String> messageTexts(List<StreamEnvelope> envelopes) {
        return envelopes.stream()
                .map(StreamEnvelope::event)
                .filter(AcpEvent.AgentMessageChunk.class::isInstance)
                .map(AcpEvent.AgentMessageChunk.class::cast)
                .map(AcpEvent.AgentMessageChunk::text)
                .toList();
    }

    private static List<String> thoughtTexts(List<StreamEnvelope> envelopes) {
        return envelopes.stream()
                .map(StreamEnvelope::event)
                .filter(AcpEvent.AgentThoughtChunk.class::isInstance)
                .map(AcpEvent.AgentThoughtChunk.class::cast)
                .map(AcpEvent.AgentThoughtChunk::text)
                .toList();
    }

    private static AcpEvent.AgentMessageChunk firstMessageChunk(List<StreamEnvelope> envelopes) {
        return envelopes.stream()
                .map(StreamEnvelope::event)
                .filter(AcpEvent.AgentMessageChunk.class::isInstance)
                .map(AcpEvent.AgentMessageChunk.class::cast)
                .findFirst()
                .orElseThrow();
    }
}
