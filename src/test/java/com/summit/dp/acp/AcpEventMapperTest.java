package com.summit.dp.acp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.compact.ContextUsageMetric;
import com.summit.core.conversation.event.ContextUpdateEvent;
import com.summit.core.conversation.event.ToolCallEndEvent;
import com.summit.core.conversation.event.ToolCallStartEvent;
import com.summit.core.tool.ToolCallStatus;
import com.summit.dp.acp.application.AcpEventMapper;
import com.summit.dp.acp.application.AcpToolCallProjection;
import com.summit.dp.acp.contract.AcpEvent;
import com.summit.dp.acp.contract.StreamEnvelope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class AcpEventMapperTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final long SESSION_ID = 7L;

    private final AcpEventMapper mapper = new AcpEventMapper(MAPPER, new AcpToolCallProjection(MAPPER));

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
}
