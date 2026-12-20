package com.summit.dp.acp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.compact.ContextUsageMetric;
import com.summit.core.conversation.event.ContextUpdateEvent;
import com.summit.dp.acp.application.AcpEventMapper;
import com.summit.dp.acp.contract.AcpEvent;
import com.summit.dp.acp.contract.StreamEnvelope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class AcpEventMapperTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final long SESSION_ID = 7L;

    private final AcpEventMapper mapper = new AcpEventMapper(MAPPER);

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
