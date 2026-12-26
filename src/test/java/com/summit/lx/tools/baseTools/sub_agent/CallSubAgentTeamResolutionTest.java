package com.summit.lx.tools.baseTools.sub_agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.CallSubAgentTool;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.SubAgentToolScope;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

/**
 * 团队身份随 AgentRequest attributes 流动的回归守卫：
 * {@link CallSubAgentTool} 只从工具执行上下文的 attributes 解析 TEAM_ID，不再读任何
 * ThreadLocal —— 挂起 → 审批 → resume 后跑在任意线程（Tomcat / 虚拟线程）上同样解析正确。
 */
class CallSubAgentTeamResolutionTest {

    private final AgentService agents = mock(AgentService.class);
    private final TeamService teams = mock(TeamService.class);

    /** 入口编排只依赖 agentService + teamService + 身份解析，其余构造参数可空。 */
    private CallSubAgentTool tool() {
        return new CallSubAgentTool(new ObjectMapper(), agents, teams, null,
                null, null, new SubAgentToolScope(mock(SessionRepository.class)), null, null);
    }

    private ToolExecution execution(Map<String, Object> attributes) {
        ToolExecution execution = mock(ToolExecution.class);
        when(execution.getArgs()).thenReturn("{\"agentId\":7,\"task\":\"work\",\"workDir\":\"/work\"}");
        when(execution.getAttributes()).thenReturn(attributes);
        return execution;
    }

    private void agentWithModel() {
        AgentVO agent = new AgentVO();
        agent.setId(7L);
        agent.setModelId(3L);
        when(agents.findById(7L)).thenReturn(Result.success(agent));
    }

    @Test
    void teamIdResolvesFromExecutionAttributes() {
        agentWithModel();
        when(teams.findById(1L)).thenReturn(Result.success(null));

        ToolExecuteResult result = tool().execute(execution(Map.of(ExecutionAttributes.TEAM_ID, "1")));

        // TEAM_ID 从 attributes 正确解析为 1 并用于团队查询（团队缺位，错误信息必须携带该 ID）
        assertTrue(result.getToolOutput().contains("Specified team not found: 1"));
        assertFalse(result.getToolOutput().contains("current collaboration team"));
    }

    @Test
    void teamIdResolvesFromSnapshotJsonRoundTripValue() {
        // 快照 JSON 往返后数值可能退化为 Integer/Long，toString 转换必须兼容两种形态
        agentWithModel();
        when(teams.findById(1L)).thenReturn(Result.success(null));

        ToolExecuteResult result = tool().execute(execution(Map.of(ExecutionAttributes.TEAM_ID, 1)));

        assertTrue(result.getToolOutput().contains("Specified team not found: 1"));
        assertFalse(result.getToolOutput().contains("current collaboration team"));
    }

    @Test
    void missingTeamIdFallsBackToTheGenericPoolInsteadOfFailing() {
        agentWithModel();

        ToolExecuteResult result = tool().execute(execution(new HashMap<>()));

        // 没有团队不再是硬失败：目标资格改由「通用子代理标记」判定，团队服务根本不该被调用
        assertTrue(result.getToolOutput().contains("not marked as a general-purpose sub-agent"));
        assertFalse(result.getToolOutput().contains("current collaboration team"));
        verifyNoInteractions(teams);
    }

    @Test
    void delegatableAgentPassesTheGenericPoolGateWithoutTeam() {
        AgentVO agent = new AgentVO();
        agent.setId(7L);
        agent.setModelId(3L);
        agent.setDelegatable(true);
        when(agents.findById(7L)).thenReturn(Result.success(agent));

        ToolExecuteResult result = tool().execute(execution(new HashMap<>()));

        // 通用池资格已放行（后续编排缺少协作者，这里的断言只守住「不再被入口拒绝」）
        assertFalse(result.getToolOutput().contains("current collaboration team"));
        assertFalse(result.getToolOutput().contains("not marked as a general-purpose sub-agent"));
        verifyNoInteractions(teams);
    }

    @Test
    void delegatingToItselfIsRejected() {
        AgentVO agent = new AgentVO();
        agent.setId(7L);
        agent.setModelId(3L);
        agent.setDelegatable(true);
        when(agents.findById(7L)).thenReturn(Result.success(agent));

        ToolExecuteResult result = tool().execute(execution(Map.of(ExecutionAttributes.AGENT_ID, "7")));

        assertTrue(result.getToolOutput().contains("Cannot delegate a task to yourself"));
    }

    @Test
    void readOnlyCallerCannotDelegateToWritableAgent() {
        AgentVO agent = new AgentVO();
        agent.setId(7L);
        agent.setModelId(3L);
        agent.setDelegatable(true);
        agent.setPermissionMode(AgentPermissionMode.FULL_ACCESS.name());
        when(agents.findById(7L)).thenReturn(Result.success(agent));

        ToolExecuteResult result = tool().execute(execution(Map.of(
                AgentPermissionMode.ATTRIBUTE_KEY, AgentPermissionMode.READ_ONLY_REVIEW.name())));

        assertTrue(result.getToolOutput().contains("can only delegate to read-only agents"), result.getToolOutput());
    }

    @Test
    void readOnlyCallerMayDelegateToAnotherReadOnlyAgent() {
        AgentVO agent = new AgentVO();
        agent.setId(7L);
        agent.setModelId(3L);
        agent.setDelegatable(true);
        agent.setPermissionMode(AgentPermissionMode.READ_ONLY_REVIEW.name());
        when(agents.findById(7L)).thenReturn(Result.success(agent));

        ToolExecuteResult result = tool().execute(execution(Map.of(
                AgentPermissionMode.ATTRIBUTE_KEY, AgentPermissionMode.READ_ONLY_REVIEW.name())));

        assertFalse(result.getToolOutput().contains("can only delegate to read-only agents"), result.getToolOutput());
    }

    @Test
    void readOnlyCallerMayDelegateToAgentFollowingDefaultTier() {
        AgentVO agent = new AgentVO();
        agent.setId(7L);
        agent.setModelId(3L);
        agent.setDelegatable(true);
        agent.setFollowDefaultPermission(true);
        when(agents.findById(7L)).thenReturn(Result.success(agent));

        ToolExecuteResult result = tool().execute(execution(Map.of(
                AgentPermissionMode.ATTRIBUTE_KEY, AgentPermissionMode.READ_ONLY_REVIEW.name())));

        assertFalse(result.getToolOutput().contains("can only delegate to read-only agents"), result.getToolOutput());
    }

    @Test
    void readOnlyCallerCannotDelegateToExternalAcpPeer() {
        AgentVO external = new AgentVO();
        external.setId(7L);
        external.setName("Gemini CLI");
        external.setKind("EXTERNAL");
        external.setExternalPeerKey("gemini");
        external.setDelegatable(true);
        when(agents.findById(7L)).thenReturn(Result.success(external));

        ToolExecuteResult result = tool().execute(execution(Map.of(
                AgentPermissionMode.ATTRIBUTE_KEY, AgentPermissionMode.READ_ONLY_REVIEW.name())));

        assertTrue(result.getToolOutput().contains("Cannot delegate to an external ACP agent"), result.getToolOutput());
    }
}
