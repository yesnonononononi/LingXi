package com.summit.lx.tools.baseTools.sub_agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.ExecutionControl;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.RuntimeConfigurationTestSupport;
import com.summit.lx.mcp.application.service.McpService;
import com.summit.lx.model.application.config.CompactionProperties;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.session.application.service.ConversationTranscriptService;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.skill.application.service.RequiredSkillPreloader;
import com.summit.lx.skill.application.service.SkillBlockRenderer;
import com.summit.lx.skill.application.service.SkillQueryService;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamAgentVO;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.tools.ToolListProcessorTestSupport;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.workflow.application.chat.LocalMemberPromptComposer;
import com.summit.lx.workflow.application.lifecycle.ExecutionLaunchGateway;
import com.summit.lx.workflow.application.lifecycle.StartupFailureCloser;
import com.summit.lx.workflow.infrastructure.harness.agent.SubAgent;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.workflow.infrastructure.lifecycle.SubExecutionLifecycle;
import com.summit.lx.workflow.infrastructure.policy.SkillRootResolver;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.CallSubAgentTool;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.SubAgentToolScope;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.AsyncDelegationSubmitter;
import com.summit.lx.workflow.application.chat.ChildSessionCreator;
import com.summit.lx.workflow.application.chat.SubSessionTurnRecorder;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.DelegationRecorder;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.SubAgentRequestFactory;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.result.AsyncDelegationResultRenderer;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionResolver;
import com.summit.lx.workspace.application.convert.WorkspaceConverter;
import com.summit.lx.workspace.application.service.WorkspaceService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 交付总监独立验证（QA 严过关）—— 协作式受理结果与异步提交被拒路径的<b>对抗性</b>用例。
 *
 * <p>用一条独特哨兵串证明「协作式不含正文」不是因为「没有产出正文」这种假绿，而是工具线程
 * 真的不跑子 loop；并补上「提交器拒绝提交」路径的 fail-closed 断言。</p>
 */
class QaAsyncDelegationAdversarialTest {

    private static final long ROOT_SESSION_ID = 800L;
    private static final long ROOT_EXECUTION_ID = 900L;
    private static final long CHILD_AGENT_ID = 7L;
    /** 调用方（主理人）身份：与团队指挥官一致，且必须与被委派目标不同 —— 委派给自己会被资格判定拒绝。 */
    private static final long COMMANDER_AGENT_ID = 5L;
    private static final long TEAM_ID = 3L;
    /** 独特哨兵：出现在子代理最终正文里，协作式结果中绝不应出现。 */
    private static final String SENTINEL = "QA_SENTINEL_7f3a_子代理正文_2c";

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final AgentService agentService = mock(AgentService.class);
    private final TeamService teamService = mock(TeamService.class);
    private final SubAgent subAgent = mock(SubAgent.class);
    private final SessionExecutionRegistry registry = mock(SessionExecutionRegistry.class);
    private final ModelContextService modelContextService = mock(ModelContextService.class);
    private final SessionRepository sessionRepository = mock(SessionRepository.class);
    private final ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
    private final com.summit.lx.turn.application.service.ChatTurnService chatTurnService =
            mock(com.summit.lx.turn.application.service.ChatTurnService.class);
    private final WorkspaceService workspaceService = mock(WorkspaceService.class);
    private final ModelService modelService = mock(ModelService.class);
    private final SettingsProvider settingsProvider = mock(SettingsProvider.class);

    QaAsyncDelegationAdversarialTest() {
        lenient().when(settingsProvider.current()).thenReturn(Optional.empty());
        // 子会话建行已前移到工具内：序号取号与落库由 sessionRepository 承担，这里给最小可用的桩。
        lenient().when(sessionRepository.nextSeqByRootAndAgent(any(), any())).thenReturn(1);
        lenient().when(sessionRepository.saveAndReturnId(any()))
                .thenAnswer(invocation -> invocation.<Session>getArgument(0).getId());
        lenient().when(modelService.resolveRuntimeConfig(anyLong(), any())).thenReturn(new RuntimeModel(
                com.summit.core.conf.TextModelConfig.builder()
                        .baseUrl("https://example.invalid").apiKey("k").modelName("m").build(), false));
        lenient().when(workspaceService.findByDir(anyString())).thenReturn(Result.success(null));
    }

    /** 用「可注入提交器」构造工具：便于分别验证正常提交与「提交被拒」两条路径。 */
    private CallSubAgentTool toolWith(AsyncDelegationSubmitter submitter) {
        SubAgentRequestFactory requestFactory = new SubAgentRequestFactory(
                modelService,
                settingsProvider, mock(WorkspaceConverter.class), new SkillRootResolver(""),
                new RequiredSkillPreloader(mock(SkillQueryService.class), new SkillBlockRenderer()),
                new LocalMemberPromptComposer((workspace, toolSpec) -> ""), ToolListProcessorTestSupport.create(), RuntimeConfigurationTestSupport.create(), List.of(), mock(McpService.class), new CompactionProperties(0.95, 9));
        SubSessionResolver subSessionResolver = new SubSessionResolver(
                sessionRepository, modelContextService, new ChildSessionCreator(sessionRepository));
        DelegationRecorder recorder = new DelegationRecorder(
                new SubSessionTurnRecorder(chatTurnService, transcriptService, RuntimeConfigurationTestSupport.create()));
        return new CallSubAgentTool(objectMapper, agentService, teamService, requestFactory,
                subSessionResolver, registry, new SubAgentToolScope(sessionRepository), submitter,
                new AsyncDelegationResultRenderer(objectMapper));
    }

    private AgentVO childAgent() {
        AgentVO agent = new AgentVO();
        agent.setId(CHILD_AGENT_ID);
        agent.setName("架构师");
        agent.setModelId(4L);
        agent.setToolList(List.of("read_file"));
        return agent;
    }

    private TeamVO team() {
        return TeamVO.builder().id(TEAM_ID).commanderAgentId(5L).teamAgents(List.of(TeamAgentVO.of(childAgent()))).build();
    }

    private ToolExecution toolExecution() {
        ToolExecution execution = mock(ToolExecution.class);
        lenient().when(execution.getExecutionId()).thenReturn(String.valueOf(ROOT_EXECUTION_ID));
        lenient().when(execution.getId()).thenReturn("call-1");
        lenient().when(execution.getArgs()).thenReturn(args());
        lenient().when(execution.getAttributes()).thenReturn(Map.of(
                ExecutionAttributes.AGENT_ID, String.valueOf(COMMANDER_AGENT_ID),
                ExecutionAttributes.TEAM_ID, String.valueOf(TEAM_ID),
                ExecutionAttributes.SESSION_ID, String.valueOf(ROOT_SESSION_ID)));
        lenient().when(execution.getEventMetaData()).thenReturn(Map.of("turnId", "9001"));
        return execution;
    }

    private String args() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("agentId", CHILD_AGENT_ID);
        payload.put("task", "复现并定位主流程抖动");
        payload.put("prompt", "上下文");
        payload.put("workDir", "wd-a");
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void stubAgentAndTeam() {
        when(agentService.findById(CHILD_AGENT_ID)).thenReturn(Result.success(childAgent()));
        when(teamService.findById(TEAM_ID)).thenReturn(Result.success(team()));
    }

    private Execution completedWithSentinel() {
        Execution execution = mock(Execution.class);
        when(execution.getMessages()).thenReturn(List.of(UserMessageEntity.from(SENTINEL)));
        return execution;
    }

    @Test
    @DisplayName("对抗：协作式结果键集合恰好 6 个、非 PROMISE、≤5s、且不含子代理正文哨兵")
    void asyncResultIsExactStructuredJsonWithoutBody() throws Exception {
        stubAgentAndTeam();
        when(sessionRepository.findByRootAndAgent(ROOT_SESSION_ID, CHILD_AGENT_ID)).thenReturn(Optional.empty());
        when(registry.registerPendingChild(anyLong(), anyLong(), any(), any())).thenReturn(true);
        // 子代理若真被执行，正文会带哨兵；协作式不得把这份正文漏出去。
        Execution sentinelExecution = completedWithSentinel();
        when(subAgent.execute(any(AgentRequest.class))).thenReturn(sentinelExecution);

        long startedAt = System.currentTimeMillis();
        ToolExecuteResult result = toolWith(mock(AsyncDelegationSubmitter.class)).execute(toolExecution());
        long elapsed = System.currentTimeMillis() - startedAt;

        assertTrue(result.isSuccess());
        assertFalse(result.isPromise(), "协作式结果不得是 PROMISE，否则根执行永挂");
        assertTrue(elapsed <= 5_000L, "必须在 5s 内返回，实际=" + elapsed);

        JsonNode json = objectMapper.readTree(result.getToolOutput());
        Set<String> keys = new TreeSet<>();
        json.fieldNames().forEachRemaining(keys::add);
        assertEquals(Set.of("runtimeMode", "delegated", "subSessionId", "agentId", "agentName", "note"), keys,
                "键集合必须恰好为约定的六个");
        assertEquals("ASYNC", json.get("runtimeMode").asText());
        assertTrue(json.get("delegated").asBoolean());
        assertTrue(json.get("subSessionId").isTextual());
        assertFalse(json.get("subSessionId").asText().isBlank());
        assertEquals(CHILD_AGENT_ID, json.get("agentId").asLong());
        assertFalse(json.get("agentName").asText().isBlank());
        // 回执仅表示受理，缺邮件不能成为主理人放弃验收的理由。
        assertTrue(json.get("note").asText().contains("verify actual artifacts and verification records in the workspace"),
                "受理回执须引导主理人验收产物");
        assertTrue(json.get("note").asText().contains("verify even without email"), "缺邮件不能阻断收口");

        String output = result.getToolOutput();
        assertFalse(output.contains(SENTINEL), "协作式结果严禁包含子代理正文");
        assertTrue(output.trim().startsWith("{"), "结果主体应为协作式 JSON 对象，实际=" + output);
        assertTrue(output.contains("\"runtimeMode\":\"ASYNC\""), "结果应含 runtimeMode=ASYNC 字面量");
    }

    @Test
    @DisplayName("异步提交被拒（线程池拒绝）：工具必须 fail-closed 返回错误，撤销登记且不产生任何落库副作用")
    void rejectedSubmissionFailsClosedWithoutSideEffects() {
        stubAgentAndTeam();
        when(sessionRepository.findByRootAndAgent(ROOT_SESSION_ID, CHILD_AGENT_ID)).thenReturn(Optional.empty());
        when(registry.registerPendingChild(anyLong(), anyLong(), any(), any())).thenReturn(true);

        // 真提交器 + 拒绝执行的线程池：走真实 submit() 逻辑。
        ExecutionControl rejectingControl = mock(ExecutionControl.class);
        StartupFailureCloser rejectingCloser = new StartupFailureCloser(rejectingControl);
        AsyncDelegationSubmitter rejecting = new AsyncDelegationSubmitter(subAgent, registry,
                mock(SubSessionResolver.class), mock(DelegationRecorder.class),
                modelContextService, rejectingControl, rejectingCloser,
                mock(SubExecutionLifecycle.class), new ExecutionLaunchGateway(rejectingCloser));
        org.springframework.test.util.ReflectionTestUtils.setField(rejecting, "executorService",
                new RejectingExecutorService());

        ToolExecuteResult result = toolWith(rejecting).execute(toolExecution());

        assertNotNull(result);
        assertFalse(result.isSuccess(), "提交未成功时不得谎报成功（否则模型以为已委派）");
        // 撤销只有一个归属点：交接后由统一启动入口的 onUnstarted 负责，工具侧只把失败报回给模型。
        // 用 times(1) 钉住「恰好一次」—— 两个归属点各自撤一次时，这条会红。
        verify(registry, org.mockito.Mockito.times(1))
                .revokeChild(eq(ROOT_SESSION_ID), anyLong(), any());
        verify(subAgent, never()).createExecution(any());
        verify(subAgent, never()).execute(any(Execution.class));
        verify(subAgent, never()).execute(any(AgentRequest.class));
    }

    /** 拒绝一切提交的执行器：模拟线程池已关闭 / 饱和。 */
    private static final class RejectingExecutorService extends AbstractExecutorService {
        @Override
        public void execute(Runnable command) {
            throw new RejectedExecutionException("qa: executor rejected");
        }

        @Override
        public void shutdown() {
        }

        @Override
        public List<Runnable> shutdownNow() {
            return List.of();
        }

        @Override
        public boolean isShutdown() {
            return true;
        }

        @Override
        public boolean isTerminated() {
            return true;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return true;
        }
    }
}
