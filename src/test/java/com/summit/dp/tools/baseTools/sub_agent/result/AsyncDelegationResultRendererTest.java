package com.summit.dp.tools.baseTools.sub_agent.result;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.result.AsyncDelegationResultRenderer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 受理回执不能承诺邮件交付或暗示任务已验收。 */
class AsyncDelegationResultRendererTest {

    @Test
    void acceptanceDirectsCommanderToArtifactsWithoutRequiringMail() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        ToolExecuteResult result = new AsyncDelegationResultRenderer(mapper).render("9007199254740993", 7L, "工程师");
        assertTrue(result.isSuccess());
        assertFalse(result.isPromise());
        JsonNode payload = mapper.readTree(result.getToolOutput());

        assertEquals("ASYNC", payload.get("runtimeMode").asText());
        assertTrue(payload.get("delegated").asBoolean());
        assertEquals("9007199254740993", payload.get("subSessionId").asText());
        assertEquals(7L, payload.get("agentId").asLong());
        assertEquals("工程师", payload.get("agentName").asText());
        String note = payload.get("note").asText();
        assertTrue(note.contains("the sub-task is not yet finished"));
        assertTrue(note.contains("verify actual artifacts and verification records in the workspace"));
        assertTrue(note.contains("verify even without email"));
        assertFalse(note.contains("will deliver its result to you by email"));
    }
}
