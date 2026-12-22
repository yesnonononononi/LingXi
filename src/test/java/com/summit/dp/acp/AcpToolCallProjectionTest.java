package com.summit.dp.acp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.acp.application.AcpToolCallProjection;
import com.summit.dp.acp.contract.ToolCallContent;
import com.summit.dp.acp.contract.ToolCallLocation;
import com.summit.dp.tools.application.port.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcpToolCallProjectionTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    private final AcpToolCallProjection projection = new AcpToolCallProjection(MAPPER);

    @Test
    void editFileProjectsOneDiffPerEditWithAnchorAndDeleteSemantics() {
        String args = """
                {"path":"src/main/App.java","edits":[
                  {"oldText":"a","newText":"b"},
                  {"op":"DELETE","oldText":"gone"},
                  {"op":"INSERT_AFTER","anchor":"tail","newText":"\\nnext"}
                ]}""";

        AcpToolCallProjection.Projection result = projection.project("edit_file", args);

        assertEquals("edit", result.kind());
        assertEquals(new ToolCallLocation("src/main/App.java", null), result.locations().getFirst());
        assertEquals(3, result.content().size());
        assertEquals(new ToolCallContent.Diff("src/main/App.java", "a", "b"), result.content().get(0));
        assertEquals(new ToolCallContent.Diff("src/main/App.java", "gone", ""), result.content().get(1));
        assertEquals(new ToolCallContent.Diff("src/main/App.java", "tail", "tail\nnext"), result.content().get(2));
    }

    @Test
    void writeFileProjectsWholeContentWithNullOldText() {
        AcpToolCallProjection.Projection result = projection.project("write_file",
                "{\"type\":\"CREATE\",\"path\":\"docs/new.md\",\"content\":\"# title\"}");

        assertEquals("edit", result.kind());
        assertEquals(1, result.content().size());
        ToolCallContent.Diff diff = (ToolCallContent.Diff) result.content().getFirst();
        assertEquals("docs/new.md", diff.path());
        assertNull(diff.oldText());
        assertEquals("# title", diff.newText());
    }

    @Test
    void readFileKeepsStartLineAndHasNoDiffContent() {
        AcpToolCallProjection.Projection result = projection.project("read_file",
                "{\"path\":\"src/main/App.java\",\"startLine\":40,\"endLine\":60}");

        assertEquals("read", result.kind());
        assertEquals(new ToolCallLocation("src/main/App.java", 40), result.locations().getFirst());
        assertTrue(result.content().isEmpty());
    }

    @Test
    void commandToolIsExecuteAndCarriesNoFileLocation() {
        AcpToolCallProjection.Projection result = projection.project("execute_command",
                "{\"command\":\"mvn -o -q compile\",\"description\":\"compile\"}");

        assertEquals("execute", result.kind());
        assertTrue(result.locations().isEmpty());
        assertTrue(result.content().isEmpty());
    }

    @Test
    void unknownToolAndUnparsableArgsStillYieldKindOnly() {
        AcpToolCallProjection.Projection unknown = projection.project("call_sub_agent", "{\"agentId\":9}");
        assertEquals("other", unknown.kind());
        assertTrue(unknown.locations().isEmpty());

        // prepare 阶段还没有入参、或流式文本被截断时解析不出 JSON 对象：只给 kind，不臆造位置。
        AcpToolCallProjection.Projection preparing = projection.project("edit_file", "{\"path\":\"src/ma");
        assertEquals("edit", preparing.kind());
        assertTrue(preparing.locations().isEmpty());
        assertTrue(preparing.content().isEmpty());
    }

    /**
     * 守卫：kind 表登记的工具名必须都在 {@link ToolCatalog} 里有对应常量。
     *
     * <p>这张表是第二份手写映射，工具改名时不会编译报错，只会静默落到 {@code other}。</p>
     */
    @Test
    void kindTableOnlyRegistersDeclaredToolNames() throws Exception {
        Field kinds = AcpToolCallProjection.class.getDeclaredField("KINDS");
        kinds.setAccessible(true);
        Map<?, ?> table = (Map<?, ?>) kinds.get(null);
        assertFalse(table.isEmpty(), "kind 表一个条目都读不到，反射口径已失效");

        List<String> declared = new ArrayList<>();
        for (Field field : ToolCatalog.class.getDeclaredFields()) {
            if (field.getType() == String.class && Modifier.isStatic(field.getModifiers())) {
                declared.add((String) field.get(null));
            }
        }
        assertFalse(declared.isEmpty(), "工具名常量一个都没读到，反射口径已失效");
        for (Object toolName : table.keySet()) {
            assertTrue(declared.contains(toolName), "ACP kind 表登记了未声明的工具名: " + toolName);
        }
    }
}
