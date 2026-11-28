package com.summit.dp.workflow.infrastructure.tools.scheduled;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskCommand;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskService;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * 创建定时任务工具：两条调度参数各自的落库形态、会话身份继承、权限档位降级与无人值守拒绝。
 *
 * <p>断言只锁「工具自己的决策」：参数换算、身份来源、权限降级。业务校验由
 * {@code ScheduledTaskService} 负责，它用自己的测试证明，这里不重复。</p>
 */
class CreateScheduledTaskToolTest {

    private static final long SESSION_ID = 100L;
    private static final long AGENT_ID = 12L;
    private static final long WORKSPACE_ID = 34L;

    private final ScheduledTaskService scheduledTaskService = mock(ScheduledTaskService.class);
    private final SessionService sessionService = mock(SessionService.class);
    private final CreateScheduledTaskTool tool = new CreateScheduledTaskTool(scheduledTaskService, sessionService);
    private final ArgumentCaptor<ScheduledTaskCommand> command = ArgumentCaptor.forClass(ScheduledTaskCommand.class);

    @Test
    @DisplayName("固定间隔：值与单位换算成毫秒，cron 三字段一律为空")
    void convertsIntervalValueAndUnitToMillis() {
        stubSession(AgentPermissionMode.DELEGATED_APPROVAL);
        stubCreatedTask();

        ToolExecuteResult result = tool.execute(execution("""
                {"inputText":"整理待办","scheduleType":"FIXED_INTERVAL",
                 "interval":{"value":30,"unit":"MINUTE"}}""", AgentPermissionMode.DELEGATED_APPROVAL));

        assertTrue(result.isSuccess(), result.getToolOutput());
        verify(scheduledTaskService).create(command.capture());
        assertEquals(30 * 60 * 1000L, command.getValue().intervalMs());
        assertNull(command.getValue().cronExpression());
        assertNull(command.getValue().timezone());
        assertEquals("FIXED_INTERVAL", command.getValue().scheduleType());
    }

    @Test
    @DisplayName("cron：表达式与时区原样下传，间隔毫秒为空")
    void passesCronExpressionAndTimezoneThrough() {
        stubSession(AgentPermissionMode.DELEGATED_APPROVAL);
        stubCreatedTask();

        ToolExecuteResult result = tool.execute(execution("""
                {"inputText":"生成周报","scheduleType":"CRON",
                 "cronExpression":"0 9 * * *","timezone":"Asia/Shanghai"}""",
                AgentPermissionMode.DELEGATED_APPROVAL));

        assertTrue(result.isSuccess(), result.getToolOutput());
        verify(scheduledTaskService).create(command.capture());
        assertEquals("CRON", command.getValue().scheduleType());
        assertEquals("0 9 * * *", command.getValue().cronExpression());
        assertEquals("Asia/Shanghai", command.getValue().timezone());
        assertNull(command.getValue().intervalMs());
    }

    @Test
    @DisplayName("身份只来自会话：Agent 与工作区随会话，模型与权限档位不由模型给")
    void inheritsIdentityFromSessionNotFromArguments() {
        stubSession(AgentPermissionMode.DELEGATED_APPROVAL);
        stubCreatedTask();

        tool.execute(execution("""
                {"inputText":"巡检","scheduleType":"FIXED_INTERVAL",
                 "interval":{"value":1,"unit":"HOUR"},
                 "agentId":999,"workspaceId":888,"permissionMode":"FULL_ACCESS","modelId":777}""",
                AgentPermissionMode.DELEGATED_APPROVAL));

        verify(scheduledTaskService).create(command.capture());
        assertEquals(AGENT_ID, command.getValue().agentId(), "Agent 必须继承当前会话");
        assertEquals(WORKSPACE_ID, command.getValue().workspaceId(), "工作区必须继承当前会话");
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL.name(), command.getValue().permissionMode(),
                "模型塞进来的权限档位必须被忽略");
        assertNull(command.getValue().modelId(), "会话不记录模型，工具不替用户锁定一个");
    }

    @Test
    @DisplayName("逐条命令审批档位：任务侧无人应答，降级为工作区读写免审批并在回执里点明")
    void downgradesPerCommandApprovalAndSaysSo() {
        stubSession(AgentPermissionMode.APPROVAL_REQUIRED);
        stubCreatedTask();

        ToolExecuteResult result = tool.execute(execution("""
                {"inputText":"巡检","scheduleType":"FIXED_INTERVAL",
                 "interval":{"value":1,"unit":"HOUR"}}""", AgentPermissionMode.APPROVAL_REQUIRED));

        assertTrue(result.isSuccess(), result.getToolOutput());
        verify(scheduledTaskService).create(command.capture());
        assertNotEquals(AgentPermissionMode.APPROVAL_REQUIRED.name(), command.getValue().permissionMode(),
                "逐条命令审批不能落到无人值守任务上");
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL.name(), command.getValue().permissionMode());
        assertTrue(result.getToolOutput().contains("降级"), result.getToolOutput());
    }

    @Test
    @DisplayName("无人值守执行：直接拒绝，一个任务都不建")
    void refusesToCreateTaskWhileUnattended() {
        ToolExecuteResult result = tool.execute(execution("""
                {"inputText":"巡检","scheduleType":"FIXED_INTERVAL",
                 "interval":{"value":1,"unit":"HOUR"}}""", AgentPermissionMode.DELEGATED_APPROVAL,
                Map.of(ExecutionAttributes.UNATTENDED, true)));

        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("无人值守"), result.getToolOutput());
        verify(scheduledTaskService, never()).create(any());
        verify(sessionService, never()).findById(anyLong());
    }

    @Test
    @DisplayName("缺调度参数：报可自愈的中文提示，不落库")
    void rejectsMissingSchedule() {
        stubSession(AgentPermissionMode.DELEGATED_APPROVAL);

        ToolExecuteResult result = tool.execute(execution("""
                {"inputText":"巡检","scheduleType":"FIXED_INTERVAL"}""",
                AgentPermissionMode.DELEGATED_APPROVAL));

        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("interval"), result.getToolOutput());
        verify(scheduledTaskService, never()).create(any());
    }

    private void stubSession(AgentPermissionMode mode) {
        when(sessionService.findById(SESSION_ID)).thenReturn(Result.success(SessionVO.builder()
                .id(SESSION_ID).agentId(AGENT_ID).workspaceId(WORKSPACE_ID).build()));
    }

    private void stubCreatedTask() {
        when(scheduledTaskService.create(any())).thenReturn(ScheduledTaskVO.builder()
                .id(9L).title("巡检").scheduleType("FIXED_INTERVAL").intervalMs(60_000L)
                .permissionMode(AgentPermissionMode.DELEGATED_APPROVAL.name())
                .status("ACTIVE").nextRunAt(Instant.parse("2026-10-24T12:34:56Z")).build());
    }

    private static ToolExecution execution(String args, AgentPermissionMode mode) {
        return execution(args, mode, Map.of());
    }

    private static ToolExecution execution(String args, AgentPermissionMode mode, Map<String, Object> extra) {
        Map<String, Object> attributes = new java.util.HashMap<>(extra);
        attributes.put(ExecutionAttributes.SESSION_ID, SESSION_ID);
        attributes.putAll(AgentPermissionMode.toAttributes(mode));
        return ToolExecution.builder().args(args).attributes(attributes).build();
    }
}
