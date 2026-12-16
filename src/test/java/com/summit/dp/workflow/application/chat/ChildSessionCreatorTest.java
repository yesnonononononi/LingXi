package com.summit.dp.workflow.application.chat;

import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionNameRules;
import com.summit.dp.session.domain.model.SessionSource;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.workflow.application.chat.ChildSessionCreator.ChildSessionSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ChildSessionCreator} 与 {@link SessionNameRules#firstNonBlankName} 的行为守卫：
 * 确保工作流节点与委派子会话通过共享建行契约落库，且名称归一、回落与截断口径一致。
 */
class ChildSessionCreatorTest {

    private static final long ROOT_SESSION_ID = 800L;

    private final SessionRepository sessionRepository = mock(SessionRepository.class);
    private final ChildSessionCreator creator = new ChildSessionCreator(sessionRepository);

    private static AgentVO childAgent() {
        AgentVO agent = new AgentVO();
        agent.setId(7L);
        agent.setName("架构师");
        return agent;
    }

    @Test
    @DisplayName("工作流节点建行：写入 WORKFLOW 来源，优先取节点标题并在空标题时回落 Agent 名")
    void createsWorkflowNodeSubSessionWithFallbackName() {
        when(sessionRepository.saveAndReturnId(any(Session.class)))
                .thenAnswer(invocation -> invocation.<Session>getArgument(0).getId());

        String firstTitle = SessionNameRules.firstNonBlankName("工作流节点", "代码审查", childAgent().getName());
        creator.create(new ChildSessionSpec(888L, ROOT_SESSION_ID, 42L, 7L, SessionSource.WORKFLOW, firstTitle));

        String fallbackTitle = SessionNameRules.firstNonBlankName("工作流节点", "   ", childAgent().getName());
        creator.create(new ChildSessionSpec(889L, ROOT_SESSION_ID, 42L, 7L, SessionSource.WORKFLOW, fallbackTitle));

        ArgumentCaptor<Session> captor = ArgumentCaptor.forClass(Session.class);
        verify(sessionRepository, times(2)).saveAndReturnId(captor.capture());

        Session first = captor.getAllValues().get(0);
        assertEquals(SessionSource.WORKFLOW, first.getSource());
        assertEquals("代码审查", first.getName());
        assertEquals(ROOT_SESSION_ID, first.getRootSessionId());
        assertEquals(42L, first.getWorkspaceId());
        assertEquals(7L, first.getAgentId());

        Session second = captor.getAllValues().get(1);
        assertEquals(SessionSource.WORKFLOW, second.getSource());
        assertEquals("架构师", second.getName());
    }

    @Test
    @DisplayName("缺省值与规范化：null 来源与 null 根会话回落，超长与多空白按同一口径截断")
    void appliesDefaultsAndTruncatesName() {
        when(sessionRepository.saveAndReturnId(any(Session.class)))
                .thenAnswer(invocation -> invocation.<Session>getArgument(0).getId());

        creator.create(new ChildSessionSpec(901L, null, null, null, null, "  写  一份  报告  "));
        String longName = "任".repeat(Session.MAX_SESSION_NAME_LENGTH + 30);
        creator.create(new ChildSessionSpec(902L, ROOT_SESSION_ID, null, 7L, SessionSource.USER, longName));

        ArgumentCaptor<Session> captor = ArgumentCaptor.forClass(Session.class);
        verify(sessionRepository, times(2)).saveAndReturnId(captor.capture());

        Session first = captor.getAllValues().get(0);
        assertEquals(Session.ROOT_SESSION_ID, first.getRootSessionId());
        assertEquals(SessionSource.USER, first.getSource());
        assertEquals("写 一份 报告", first.getName());

        Session second = captor.getAllValues().get(1);
        assertEquals(Session.MAX_SESSION_NAME_LENGTH, second.getName().length());
    }
}
