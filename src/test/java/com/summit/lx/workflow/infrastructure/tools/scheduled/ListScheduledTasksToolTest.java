package com.summit.lx.workflow.infrastructure.tools.scheduled;

import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.workflow.application.scheduled.ScheduledTaskService;
import com.summit.lx.workflow.application.scheduled.ScheduledTaskVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

/**
 * 查询定时任务工具：只读、可按状态过滤、按上限截断，无人值守一律拒绝。
 */
class ListScheduledTasksToolTest {

    private final ScheduledTaskService scheduledTaskService = mock(ScheduledTaskService.class);
    private final ListScheduledTasksTool tool = new ListScheduledTasksTool(scheduledTaskService);

    @Test
    @DisplayName("按状态过滤：默认列出全部，给了状态只留匹配项")
    void filtersByStatus() {
        when(scheduledTaskService.list()).thenReturn(List.of(
                task(1L, "整理待办", "ACTIVE"), task(2L, "生成周报", "PAUSED")));

        ToolExecuteResult all = tool.execute(execution("{}"));
        assertTrue(all.isSuccess(), all.getToolOutput());
        assertTrue(all.getToolOutput().contains("整理待办") && all.getToolOutput().contains("生成周报"),
                all.getToolOutput());

        ToolExecuteResult paused = tool.execute(execution("{\"status\":\"paused\"}"));
        assertTrue(paused.isSuccess(), paused.getToolOutput());
        assertTrue(paused.getToolOutput().contains("生成周报"), paused.getToolOutput());
        assertFalse(paused.getToolOutput().contains("整理待办"), paused.getToolOutput());
    }

    @Test
    @DisplayName("上限截断：只列前 N 条，并说明总数更多")
    void truncatesByLimit() {
        when(scheduledTaskService.list()).thenReturn(List.of(
                task(1L, "甲", "ACTIVE"), task(2L, "乙", "ACTIVE"), task(3L, "丙", "ACTIVE")));

        ToolExecuteResult result = tool.execute(execution("{\"limit\":2}"));

        assertTrue(result.isSuccess(), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("Total 3 scheduled task(s)"), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("showing the first 2"), result.getToolOutput());
        assertFalse(result.getToolOutput().contains("丙"), result.getToolOutput());
    }

    @Test
    @DisplayName("无人值守执行：拒绝查询，不读任务表")
    void refusesWhileUnattended() {
        ToolExecuteResult result = tool.execute(ToolExecution.builder().args("{}")
                .attributes(Map.of(ExecutionAttributes.UNATTENDED, true)).build());

        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("Unattended execution does not support listing scheduled tasks"), result.getToolOutput());
        verify(scheduledTaskService, never()).list();
    }

    private static ScheduledTaskVO task(long id, String title, String status) {
        return ScheduledTaskVO.builder().id(id).title(title).status(status)
                .scheduleType("FIXED_INTERVAL").intervalMs(3_600_000L)
                .nextRunAt(Instant.parse("2026-10-24T12:34:56Z")).build();
    }

    private static ToolExecution execution(String args) {
        return ToolExecution.builder().args(args).attributes(Map.of()).build();
    }
}
