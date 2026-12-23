package com.summit.dp.workflow.infrastructure.tools.sub_agent;

import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.vo.SessionVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * 队员状态查询：参数是模型下发的原始 JSON（不是裸数字），且只按 {@code subSessionId} 定位一个子会话
 * —— 同根同 Agent 可以有多路并行，按 Agent 定位只能看到最新一路。
 */
class PeekTeammateStateToolTest {

    private static final long ROOT_SESSION_ID = 100L;
    private static final long TEAM_ID = 7L;
    private static final long SUB_SESSION_ID = 555L;

    private final SessionRepository sessionRepository = mock(SessionRepository.class);
    private final SessionService sessionService = mock(SessionService.class);
    private final PeekTeammateStateTool tool = new PeekTeammateStateTool(
            sessionService, sessionRepository, new SubAgentToolScope(sessionRepository));

    @Test
    @DisplayName("按 subSessionId 查询：回执带会话名与序号，状态取自会话视图")
    void readsRunStatusFromJsonArguments() {
        when(sessionRepository.findById(SUB_SESSION_ID))
                .thenReturn(Optional.of(subSession(SUB_SESSION_ID, ROOT_SESSION_ID)));
        when(sessionService.findById(SUB_SESSION_ID)).thenReturn(Result.success(SessionVO.builder()
                .id(SUB_SESSION_ID).runStatus("RUNNING").lastOutcome("COMPLETED")
                .createTime(Instant.parse("2026-10-24T12:34:56Z")).build()));

        ToolExecuteResult result = tool.execute(toolExecution(
                "{\"subSessionId\":555}", sessionAttributes()));

        assertTrue(result.isSuccess(), result.getToolOutput());
        List<String> fields = result.getToolOutput().lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
        assertEquals(List.of("Sub-session: 编码 (1) (555)", "Current status: RUNNING", "Last outcome: COMPLETED",
                "Created at: 2026-10-24T12:34:56Z"), fields);
    }

    @Test
    @DisplayName("子会话不存在或不属于本协作会话：只回提示，不查会话详情、不派生新会话")
    void missingOrForeignSubSessionDoesNotCreateSession() {
        when(sessionRepository.findById(SUB_SESSION_ID)).thenReturn(Optional.empty());

        ToolExecuteResult missing = tool.execute(toolExecution("{\"subSessionId\":555}", sessionAttributes()));
        assertTrue(missing.isSuccess(), missing.getToolOutput());
        assertTrue(missing.getToolOutput().contains("Sub-session 555 does not exist in this session"), missing.getToolOutput());

        when(sessionRepository.findById(SUB_SESSION_ID))
                .thenReturn(Optional.of(subSession(SUB_SESSION_ID, 999L)));
        ToolExecuteResult foreign = tool.execute(toolExecution("{\"subSessionId\":555}", sessionAttributes()));
        assertTrue(foreign.isSuccess(), foreign.getToolOutput());
        assertTrue(foreign.getToolOutput().contains("does not belong to this collaboration session"), foreign.getToolOutput());

        verify(sessionService, never()).findById(anyLong());
        verify(sessionRepository, never()).saveAndReturnId(any());
    }

    @Test
    @DisplayName("subSessionId 指向主理人自身：拒绝，窥探只用于队员子会话")
    void peekingCommanderItselfIsRejected() {
        ToolExecuteResult result = tool.execute(toolExecution(
                "{\"subSessionId\":" + ROOT_SESSION_ID + "}", sessionAttributes()));

        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("is the commander itself"), result.getToolOutput());
        verifyNoInteractions(sessionService);
    }

    @Test
    @DisplayName("subSessionId 缺失：直接回参数提示，不查库")
    void missingSubSessionIdIsRejected() {
        ToolExecuteResult result = tool.execute(toolExecution("{}", sessionAttributes()));

        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("subSessionId"), result.getToolOutput());
        verifyNoInteractions(sessionRepository, sessionService);
    }

    @Test
    @DisplayName("队员（子执行）调用：直接拒绝，且不查任何一张表")
    void memberCannotPeek() {
        Map<String, Object> memberAttributes = Map.of(
                ExecutionAttributes.SESSION_ID, SUB_SESSION_ID,
                ExecutionAttributes.ROOT_SESSION_ID, ROOT_SESSION_ID,
                ExecutionAttributes.TEAM_ID, TEAM_ID);

        ToolExecuteResult result = tool.execute(toolExecution("{\"subSessionId\":555}", memberAttributes));

        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("Only the commander can inspect teammate state"), result.getToolOutput());
        verifyNoInteractions(sessionRepository, sessionService);
    }

    private static Session subSession(long id, long rootSessionId) {
        return Session.builder().id(id).rootSessionId(rootSessionId).agentId(12L).name("编码 (1)").seq(1).build();
    }

    private static Map<String, Object> sessionAttributes() {
        return Map.of(ExecutionAttributes.SESSION_ID, ROOT_SESSION_ID, ExecutionAttributes.TEAM_ID, TEAM_ID);
    }

    private static ToolExecution toolExecution(String args, Map<String, Object> attributes) {
        return ToolExecution.builder().args(args).attributes(attributes).build();
    }
}
