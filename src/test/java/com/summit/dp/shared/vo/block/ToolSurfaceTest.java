package com.summit.dp.shared.vo.block;

import com.summit.core.conversation.api.ToolCallRequest;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 工具呈现面：循环控制信号（execution_finish）不进呈现面，其余工具请求原样保留。 */
class ToolSurfaceTest {

    @Test
    void executionFinishIsTheOnlyNonRenderableTool() {
        assertFalse(ToolSurface.isRenderable(ToolSurface.EXECUTION_FINISH));
        assertTrue(ToolSurface.isRenderable("read_file"));
        assertTrue(ToolSurface.isRenderable(null), "空名不是控制信号，按可呈现处理");
    }

    @Test
    void renderableRemovesOnlyTheControlSignal() {
        ToolCallRequest work = request("call_1", "read_file");
        ToolCallRequest finish = request("call_2", ToolSurface.EXECUTION_FINISH);

        assertEquals(List.of(work), ToolSurface.renderable(List.of(work, finish)));
        assertEquals(List.of(work), ToolSurface.renderable(List.of(finish, work)));
        assertTrue(ToolSurface.renderable(List.of(finish)).isEmpty(), "收尾信号没有留下任何真实工具请求");
    }

    @Test
    void renderableToleratesMissingRequestsAndNullElements() {
        assertTrue(ToolSurface.renderable(null).isEmpty());
        assertTrue(ToolSurface.renderable(List.of()).isEmpty());
        assertEquals(1, ToolSurface.renderable(Arrays.asList(null, request("call_1", "read_file"))).size());
    }

    private static ToolCallRequest request(String id, String name) {
        return ToolCallRequest.builder().id(id).name(name).requestIndex(0).arguments("{}").build();
    }
}
