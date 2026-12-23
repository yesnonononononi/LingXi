package com.summit.lx.tools.baseTools.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolDefinition;
import com.summit.lx.workflow.infrastructure.tools.config.AnnotatedToolTestDefinitions;
import com.summit.lx.workflow.infrastructure.tools.config.properties.CommandToolProperties;
import com.summit.lx.workflow.infrastructure.tools.terminal.CommandToolDefinitionExecutor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 终端命令必须是纯串行：{@code execute_command} 一旦不再是 {@code SERIAL}，
 * 框架的 {@code DefaultToolExecutionManager} 就会把它放进并发窗口。
 *
 * <p>本用例是回退守卫 —— 把策略改回 CONCURRENT（或留 null）都会让它变红。</p>
 */
class ExecuteCommandConcurrencyTest {

    private final ToolDefinition<CommandToolDefinitionExecutor> definition =
            AnnotatedToolTestDefinitions.create(CommandToolDefinitionExecutor.class, new CommandToolDefinitionExecutor(new ObjectMapper(), null, null, new CommandToolProperties(), null));

    @Test
    @DisplayName("execute_command 声明 SERIAL 且有副作用，与其它命令严格串行执行")
    void commandToolIsSerial() {
        assertEquals(ConcurrentPolicy.SERIAL, definition.concurrentPolicy(),
                "终端工具必须串行：并发策略一旦改回可并发档位，同轮多条命令会并行抢占工作区");
        assertFalse(definition.allowConcurrent(),
                "allowConcurrent 为真时框架会走并发分支，模型同轮发出的命令不再顺序执行");
        assertTrue(definition.hasSideEffects());
        assertFalse(definition.readOnly());
    }
}
