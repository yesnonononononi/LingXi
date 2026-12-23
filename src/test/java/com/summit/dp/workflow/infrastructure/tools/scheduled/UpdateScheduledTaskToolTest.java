package com.summit.dp.workflow.infrastructure.tools.scheduled;

import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskPatch;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskService;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * 编辑定时任务工具：只把模型给了的字段翻成补丁，其余一律留空交给服务层沿用现值。
 */
class UpdateScheduledTaskToolTest {

    private final ScheduledTaskService scheduledTaskService = mock(ScheduledTaskService.class);
    private final UpdateScheduledTaskTool tool = new UpdateScheduledTaskTool(scheduledTaskService);

    @Test
    @DisplayName("只给标题：调度三件套一律留空，不覆盖原调度")
    void titleOnlyLeavesScheduleUntouched() {
        when(scheduledTaskService.patch(anyLong(), any())).thenReturn(task(7L, "新的巡检名"));

        ToolExecuteResult result = tool.execute(execution("{\"taskId\":7,\"title\":\"新的巡检名\"}"));

        assertTrue(result.isSuccess(), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("新的巡检名"), result.getToolOutput());
        ScheduledTaskPatch patch = capturedPatch();
        assertEquals("新的巡检名", patch.title());
        assertNull(patch.scheduleType());
        assertNull(patch.intervalMs());
        assertNull(patch.cronExpression());
        assertNull(patch.timezone());
        assertNull(patch.inputText());
    }

    @Test
    @DisplayName("给 cron 表达式：判别码自动推成 CRON，间隔被置空")
    void cronExpressionImpliesCronSchedule() {
        when(scheduledTaskService.patch(anyLong(), any())).thenReturn(task(8L, "巡检"));

        tool.execute(execution("{\"taskId\":8,\"cronExpression\":\"0 9 * * *\",\"timezone\":\"Asia/Shanghai\"}"));

        ScheduledTaskPatch patch = capturedPatch();
        assertEquals("CRON", patch.scheduleType());
        assertEquals("0 9 * * *", patch.cronExpression());
        assertEquals("Asia/Shanghai", patch.timezone());
        assertNull(patch.intervalMs(), "cron 调度不该同时带固定间隔，否则服务层无从判断认哪一组");
    }

    @Test
    @DisplayName("给间隔：换算成毫秒，cron 表达式不入补丁")
    void intervalIsConvertedToMillis() {
        when(scheduledTaskService.patch(anyLong(), any())).thenReturn(task(9L, "巡检"));

        tool.execute(execution("{\"taskId\":9,\"interval\":{\"value\":2,\"unit\":\"HOUR\"}}"));

        ScheduledTaskPatch patch = capturedPatch();
        assertEquals("FIXED_INTERVAL", patch.scheduleType());
        assertEquals(7_200_000L, patch.intervalMs());
        assertNull(patch.cronExpression());
    }

    @Test
    @DisplayName("服务层拒绝（任务不存在或正在执行）：回成可读失败，不抛异常")
    void rejectionBecomesFailedResult() {
        when(scheduledTaskService.patch(anyLong(), any()))
                .thenThrow(new ClientException("任务正在执行中，请等待本轮结束或暂停后再修改"));

        ToolExecuteResult result = tool.execute(execution("{\"taskId\":10,\"title\":\"改名\"}"));

        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("正在执行中"), result.getToolOutput());
    }

    @Test
    @DisplayName("无人值守执行：拒绝修改，不碰任务表")
    void refusesWhileUnattended() {
        ToolExecuteResult result = tool.execute(ToolExecution.builder().args("{\"taskId\":1}")
                .attributes(Map.of(ExecutionAttributes.UNATTENDED, true)).build());

        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("Unattended execution"), result.getToolOutput());
        verify(scheduledTaskService, never()).patch(anyLong(), any());
    }

    @Test
    @DisplayName("缺 taskId：参数解析给出可用参数提示")
    void missingTaskIdIsReported() {
        ToolExecuteResult result = tool.execute(execution("{\"title\":\"改名\"}"));

        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("taskId"), result.getToolOutput());
        verify(scheduledTaskService, never()).patch(anyLong(), any());
    }

    private ScheduledTaskPatch capturedPatch() {
        ArgumentCaptor<ScheduledTaskPatch> captor = ArgumentCaptor.forClass(ScheduledTaskPatch.class);
        verify(scheduledTaskService).patch(anyLong(), captor.capture());
        return captor.getValue();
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
