package com.summit.dp.toolcall;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.toolcall.application.convert.ToolCallConverter;
import com.summit.dp.toolcall.domain.model.ToolCallKeys;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * COMMAND 审批卡载荷必须携带模型声明的意图（从 args 的 {@code description} 提取，兼容旧键 {@code intention}），
 * 前端审批卡据此直接展示意图，不再二次解析 args。
 */
class CommandCardContentIntentionTest {

    private final ToolCallConverter converter = new ToolCallConverter(new ObjectMapper());

    @Test
    void commandContentCarriesIntentionFromArgs() {
        String args = "{\"command\":\"ll\",\"description\":\"列出当前目录文件\"}";
        JsonNode content = converter.parse(converter.commandContent("ll", "/w", "BASH", "1", args));

        assertEquals("列出当前目录文件", content.get(ToolCallKeys.INTENTION).asText());
        assertEquals("ll", content.get("command").asText());
        assertEquals(args, content.get("args").asText());
    }

    /** 历史会话里的 args 用的是旧键 intention，卡片不能因此丢意图。 */
    @Test
    void legacyIntentionKeyStillResolves() {
        String args = "{\"command\":\"ll\",\"intention\":\"列出当前目录文件\"}";
        JsonNode content = converter.parse(converter.commandContent("ll", "/w", "BASH", "1", args));

        assertEquals("列出当前目录文件", content.get(ToolCallKeys.INTENTION).asText());
    }

    @Test
    void missingOrBlankIntentionOmitsTheKey() {
        JsonNode without = converter.parse(
                converter.commandContent("ll", "/w", "BASH", "1", "{\"command\":\"ll\"}"));
        assertFalse(without.has(ToolCallKeys.INTENTION));

        JsonNode invalidArgs = converter.parse(
                converter.commandContent("ll", "/w", "BASH", "1", "not-json"));
        assertFalse(invalidArgs.has(ToolCallKeys.INTENTION));

        JsonNode nullArgs = converter.parse(converter.commandContent("ll", "/w", "BASH", "1", null));
        assertFalse(nullArgs.has(ToolCallKeys.INTENTION));
        assertTrue(nullArgs.get("args").isNull());
    }
}
