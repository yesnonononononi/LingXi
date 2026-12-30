package com.summit.lx.tools.baseTools.sub_agent;

import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.workflow.application.chat.SessionExecutionStopper;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.SubAgentToolScope;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.TerminateSubAgentTool;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/** 终止子代理：按 subSessionId 定位会话，取消本身交给共用链路。 */
class TerminateSubAgentToolTest {
    private static final long ROOT_SESSION_ID = 500L;
    private static final long CHILD_SESSION_ID = 7001L;
    private static final long COMMANDER_AGENT_ID = 100L;
    private static final long FOREIGN_ROOT_SESSION_ID = 900L;

    private final SessionRepository sessionRepository = mock(SessionRepository.class);
    private final SessionExecutionStopper executionStopper = mock(SessionExecutionStopper.class);
    private final TerminateSubAgentTool tool = new TerminateSubAgentTool(sessionRepository, executionStopper,
            new SubAgentToolScope(sessionRepository));

    @Test
    void terminationGoesThroughTheSharedCancelChainScopedToTheSubSession() {
        givenSubSession(ROOT_SESSION_ID);
        when(executionStopper.stopChild(ROOT_SESSION_ID, CHILD_SESSION_ID)).thenReturn(2);

        ToolExecuteResult result = tool.execute(commander(CHILD_SESSION_ID));

        assertTrue(result.isSuccess(), result.getToolOutput());
        // 取消链路只此一条：工具不得自己发取消，也不得自己找执行标识。
        verify(executionStopper, times(1)).stopChild(ROOT_SESSION_ID, CHILD_SESSION_ID);
        verifyNoMoreInteractions(executionStopper);
        assertTrue(result.getToolOutput().contains("2"), result.getToolOutput());
    }

    @Test
    void nothingRunningIsReportedInsteadOfPretendingToCancel() {
        givenSubSession(ROOT_SESSION_ID);
        when(executionStopper.stopChild(ROOT_SESSION_ID, CHILD_SESSION_ID)).thenReturn(0);

        ToolExecuteResult result = tool.execute(commander(CHILD_SESSION_ID));

        assertTrue(result.isSuccess(), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("no currently running sub-execution"), result.getToolOutput());
    }

    @Test
    void unknownSubSessionNeverReachesTheCancelChain() {
        when(sessionRepository.findById(CHILD_SESSION_ID)).thenReturn(Optional.empty());

        ToolExecuteResult result = tool.execute(commander(CHILD_SESSION_ID));

        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("does not exist"), result.getToolOutput());
        verifyNoInteractions(executionStopper);
    }

    @Test
    void subSessionOfAnotherCollaborationIsNeverTerminated() {
        givenSubSession(FOREIGN_ROOT_SESSION_ID);

        ToolExecuteResult result = tool.execute(commander(CHILD_SESSION_ID));

        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("does not belong to the current collaboration session"),
                result.getToolOutput());
        verifyNoInteractions(executionStopper);
    }

    @Test
    void subExecutionCannotTerminateOtherExecutions() {
        ToolExecuteResult result = tool.execute(ToolExecution.builder().executionId("1234")
                .attributes(memberAttributes()).args(args(CHILD_SESSION_ID)).build());

        assertFalse(result.isSuccess());
        verifyNoInteractions(sessionRepository, executionStopper);
    }

    @Test
    void commanderCannotTerminateItself() {
        ToolExecuteResult result = tool.execute(commander(ROOT_SESSION_ID));

        assertFalse(result.isSuccess());
        verifyNoInteractions(sessionRepository, executionStopper);
    }

    @Test
    void missingSubSessionIdIsRejectedWithoutTouchingTheCancelChain() {
        ToolExecuteResult result = tool.execute(ToolExecution.builder().executionId("900")
                .attributes(commanderAttributes()).args("{}").build());

        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("subSessionId is required"), result.getToolOutput());
        verifyNoInteractions(sessionRepository, executionStopper);
        verify(executionStopper, never()).stopChild(anyLong(), anyLong());
    }

    private void givenSubSession(long ownerRootSessionId) {
        Session subSession = mock(Session.class);
        when(subSession.getId()).thenReturn(CHILD_SESSION_ID);
        when(subSession.getName()).thenReturn("worker");
        when(subSession.ownerRootSessionId()).thenReturn(ownerRootSessionId);
        when(sessionRepository.findById(CHILD_SESSION_ID)).thenReturn(Optional.of(subSession));
    }

    private static ToolExecution commander(long subSessionId) {
        return ToolExecution.builder().executionId("900").attributes(commanderAttributes())
                .args(args(subSessionId)).build();
    }

    private static String args(long subSessionId) {
        return "{\"subSessionId\":" + subSessionId + "}";
    }

    private static Map<String, Object> commanderAttributes() {
        return Map.of(ExecutionAttributes.AGENT_ID, String.valueOf(COMMANDER_AGENT_ID),
                ExecutionAttributes.SESSION_ID, String.valueOf(ROOT_SESSION_ID));
    }

    /** 子执行带 {@code ROOT_SESSION_ID}：它本身是被委派方，没有终止权。 */
    private static Map<String, Object> memberAttributes() {
        return Map.of(ExecutionAttributes.AGENT_ID, String.valueOf(COMMANDER_AGENT_ID),
                ExecutionAttributes.SESSION_ID, String.valueOf(CHILD_SESSION_ID),
                ExecutionAttributes.ROOT_SESSION_ID, String.valueOf(ROOT_SESSION_ID));
    }
}
