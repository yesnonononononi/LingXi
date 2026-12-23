package com.summit.dp.workflow.infrastructure.tools.scheduled;

import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskService;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * 删除定时任务工具：先取名称快照再删，回执带上被删掉的是哪一个任务。
 */
class DeleteScheduledTaskToolTest {

    private final ScheduledTaskService scheduledTaskService = mock(ScheduledTaskService.class);
    private final DeleteScheduledTaskTool tool = new DeleteScheduledTaskTool(scheduledTaskService);

    @Test
    @DisplayName("删除成功：先取快照再删，回执带上任务名")
    void deletesWithNameSnapshot() {
        when(scheduledTaskService.findById(3L)).thenReturn(task(3L, "夜间巡检"));

        ToolExecuteResult result = tool.execute(execution("{\"taskId\":3}"));

        assertTrue(result.isSuccess(), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("夜间巡检"), result.getToolOutput());
        InOrder order = inOrder(scheduledTaskService);
        order.verify(scheduledTaskService).findById(3L);
        order.verify(scheduledTaskService).delete(3L);
    }

    @Test
    @DisplayName("服务层拒绝（任务不存在）：回成可读失败，且不发出删除")
    void missingTaskBecomesFailedResult() {
        when(scheduledTaskService.findById(4L)).thenThrow(new ClientException("定时任务不存在: 4"));

        ToolExecuteResult result = tool.execute(execution("{\"taskId\":4}"));

        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("不存在"), result.getToolOutput());
        verify(scheduledTaskService, never()).delete(anyLong());
    }

    @Test
    @DisplayName("本轮还在跑：拒绝删除，任务与会话都不动")
    void runningTaskIsRejected() {
        when(scheduledTaskService.findById(5L)).thenReturn(task(5L, "巡检"));
        doThrow(new ClientException("任务正在执行中，请先停止当前运行后再删除"))
                .when(scheduledTaskService).delete(5L);

        ToolExecuteResult result = tool.execute(execution("{\"taskId\":5}"));

        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("正在执行中"), result.getToolOutput());
    }

    @Test
    @DisplayName("无人值守执行：拒绝删除，不碰任务表")
    void refusesWhileUnattended() {
        ToolExecuteResult result = tool.execute(ToolExecution.builder().args("{\"taskId\":6}")
                .attributes(Map.of(ExecutionAttributes.UNATTENDED, true)).build());

        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("Unattended execution"), result.getToolOutput());
        verifyNoInteractions(scheduledTaskService);
    }

    private static ScheduledTaskVO task(long id, String title) {
        return ScheduledTaskVO.builder().id(id).title(title).status("ACTIVE")
                .scheduleType("FIXED_INTERVAL").intervalMs(3_600_000L)
                .nextRunAt(Instant.parse("2026-10-24T12:34:56Z")).build();
    }

    private static ToolExecution execution(String args) {
        return ToolExecution.builder().args(args).attributes(Map.of()).build();
    }
}
