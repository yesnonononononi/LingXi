package com.summit.dp.shared.model;

import com.summit.dp.shared.exception.ClientException;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ModelHeaderTemplatesTest {

    @Test
    void mergeHierarchy_mergesCaseInsensitivelyAndSuppressesWithEmptyString() {
        Map<String, String> provider = Map.of(
                "X-Tenant", "acme",
                "Command-Session-Id", "{{sessionId}}",
                "X-Drop-Me", "legacy"
        );
        Map<String, String> model = new LinkedHashMap<>();
        model.put("x-tenant", "override-tenant");
        model.put("x-drop-me", "");
        model.put("X-Model-Only", "v2");

        Map<String, String> merged = ModelHeaderTemplates.mergeHierarchy(provider, model);

        assertEquals(Map.of(
                "x-tenant", "override-tenant",
                "Command-Session-Id", "{{sessionId}}",
                "X-Model-Only", "v2"
        ), merged);
        assertFalse(merged.containsKey("X-Drop-Me"));
        assertFalse(merged.containsKey("x-drop-me"));
    }

    @Test
    void split_separatesStaticHeadersFromDynamicTemplates() {
        Map<String, String> effective = Map.of(
                "X-Tenant", "acme",
                "Command-Session-Id", "{{sessionId}}",
                "X-Trace", "exec-{{executionId}}-root-{{rootSessionId}}"
        );

        ModelHeaderTemplates.Split split = ModelHeaderTemplates.split(effective);

        assertEquals(Map.of("X-Tenant", "acme"), split.staticHeaders());
        assertEquals(Map.of(
                "Command-Session-Id", "{{sessionId}}",
                "X-Trace", "exec-{{executionId}}-root-{{rootSessionId}}"
        ), split.dynamicTemplates());
    }

    @Test
    void render_rendersAvailableVariablesAndOmitsMissingOnes() {
        Map<String, String> templates = Map.of(
                "Command-Session-Id", "{{sessionId}}",
                "X-Root-Session", "root:{{rootSessionId}}",
                "X-Execution", "{{executionId}}"
        );

        Map<String, String> full = ModelHeaderTemplates.render(
                templates, ModelHeaderTemplates.HeaderContext.of(101L, 99L, "exec-1"));
        assertEquals(Map.of(
                "Command-Session-Id", "101",
                "X-Root-Session", "root:99",
                "X-Execution", "exec-1"
        ), full);

        Map<String, String> partial = ModelHeaderTemplates.render(
                templates, ModelHeaderTemplates.HeaderContext.of("101", null, "  "));
        assertEquals(Map.of("Command-Session-Id", "101"), partial);
    }

    @Test
    void maskAndResolveUpdate_preservesUnchangedSensitiveHeaders() {
        Map<String, String> existing = Map.of(
                "X-Api-Token", "secret-token-123",
                "Command-Session-Id", "{{sessionId}}"
        );

        Map<String, String> view = ModelHeaderTemplates.maskForView(existing);
        assertEquals(ModelHeaderTemplates.MASKED_VALUE, view.get("X-Api-Token"));
        assertEquals("{{sessionId}}", view.get("Command-Session-Id"));

        Map<String, String> updated = ModelHeaderTemplates.resolveUpdate(
                existing,
                Map.of(
                        "x-api-token", ModelHeaderTemplates.MASKED_VALUE,
                        "Command-Session-Id", "{{rootSessionId}}"
                ),
                false
        );
        assertEquals("secret-token-123", updated.get("x-api-token"));
        assertEquals("{{rootSessionId}}", updated.get("Command-Session-Id"));
    }

    @Test
    void normalizeForStorage_rejectsUnknownPlaceholderAndReservedHeaders() {
        assertThrows(ClientException.class, () ->
                ModelHeaderTemplates.normalizeForStorage(Map.of("X-Bad", "{{unknownVar}}"), false));
        assertThrows(ClientException.class, () ->
                ModelHeaderTemplates.normalizeForStorage(Map.of("Content-Type", "application/json"), false));
        assertThrows(ClientException.class, () ->
                ModelHeaderTemplates.normalizeForStorage(Map.of("X-Empty", ""), false));
        assertDoesNotThrow(() ->
                ModelHeaderTemplates.normalizeForStorage(Map.of("X-Empty", ""), true));
    }
}
