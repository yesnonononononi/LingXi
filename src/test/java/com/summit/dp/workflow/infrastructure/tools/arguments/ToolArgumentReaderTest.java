package com.summit.dp.workflow.infrastructure.tools.arguments;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工具参数是模型生成的，键名不可控：
 * 正式键要能解析、同义键要能兜住、真错要给一句能自愈的中文。
 */
class ToolArgumentReaderTest {

    @Test
    void ignoresUnknownKeysAndBindsSynonymKeys() {
        ExecuteCommandRequest named = ToolArgumentReader.read(
                "{\"command\":\"git status\",\"description\":\"看工作树是否干净\",\"shell\":\"cmd\"}",
                ExecuteCommandRequest.class);
        assertEquals("看工作树是否干净", named.getDescription());

        for (String key : new String[]{"intention", "intent", "purpose", "summary"}) {
            ExecuteCommandRequest aliased = ToolArgumentReader.read(
                    "{\"command\":\"git status\",\"" + key + "\":\"看工作树\",\"timeout\":30}", ExecuteCommandRequest.class);
            assertEquals("看工作树", aliased.getDescription(), key);
            assertEquals("git status", aliased.getCommand(), key);
        }
    }

    /** 真解析不了时，回执要点名可用参数，且不带类全名，让模型下一轮能自己改对。 */
    @Test
    void reportsDeclaredArgumentKeysWhenArgumentsCannotBeParsed() {
        ToolArgumentException wrongType = assertThrows(ToolArgumentException.class,
                () -> ToolArgumentReader.read("{\"command\":{\"nested\":1}}", ExecuteCommandRequest.class));
        assertTrue(wrongType.getMessage().startsWith("工具参数不符合 schema"), wrongType.getMessage());
        assertTrue(wrongType.getMessage().contains("description"), wrongType.getMessage());
        assertEquals(wrongType.getMessage(), wrongType.toString());

        ToolArgumentException brokenJson = assertThrows(ToolArgumentException.class,
                () -> ToolArgumentReader.read("{\"command\":", ExecuteCommandRequest.class));
        assertTrue(brokenJson.getMessage().startsWith("工具参数不是合法 JSON"), brokenJson.getMessage());

        ToolArgumentException blank = assertThrows(ToolArgumentException.class,
                () -> ToolArgumentReader.read("  ", ExecuteCommandRequest.class));
        assertTrue(blank.getMessage().startsWith("工具参数不能为空"), blank.getMessage());
    }
}
