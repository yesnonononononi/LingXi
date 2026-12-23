package com.summit.lx.toolcall;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.agent.ExecutionState;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.ToolMessageEntity;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.ExecutionRepositoryTestFactory;
import com.summit.lx.execution.infrastructure.persistence.mapper.ExecutionMapper;
import com.summit.lx.session.application.port.SessionContextInflightStore;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.session.infrastructure.context.LocalSessionContextFileStore;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionContextMapper;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.lx.session.infrastructure.persistence.repository.SessionContextRepositoryImpl;
import com.summit.lx.shared.config.GlobalExceptionHandler;
import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.toolcall.application.service.CardAvailabilityPolicy;
import com.summit.lx.toolcall.application.vo.DecisionConflictException;
import com.summit.lx.toolcall.application.vo.DecisionErrorCode;
import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallStatus;
import com.summit.lx.toolcall.domain.model.ToolCallType;
import com.summit.lx.toolcall.infrastructure.persistence.mapper.ToolCallMapper;
import com.summit.lx.toolcall.infrastructure.persistence.repository.ToolCallRepositoryImpl;
import com.summit.lx.acp.application.AcpConfigService;
import com.summit.lx.acp.application.AcpEventMapper;
import com.summit.lx.acp.application.AcpHistoryMapper;
import com.summit.lx.workflow.api.controller.AcpSessionController;
import com.summit.lx.workflow.application.acp.AcpSessionFacade;
import com.summit.lx.workflow.infrastructure.stream.AcpSseTransport;
import com.summit.lx.execution.application.service.ExecutionLocator;
import com.summit.lx.session.application.service.SessionService;
import com.summit.lx.workflow.application.chat.ChatService;
import com.summit.lx.workflow.application.session.SessionBranchService;
import com.summit.lx.workflow.application.decision.*;
import com.summit.lx.workflow.application.lifecycle.CoordinatorResumeAcceptance;
import com.summit.lx.workflow.application.lifecycle.ExecutionResumeCoordinator;
import com.summit.lx.workflow.application.lifecycle.UnresolvedToolSuspensionGate;
import com.summit.lx.workflow.infrastructure.harness.LocalExecutionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 决策冲突的 HTTP 口径守卫：<b>HTTP 200 + body.code = 4090~4095</b>，不是 HTTP 409。
 *
 * <p><b>为什么必须逐码断言并写死文案</b>：前端按 {@code isOk(res.code)} 判定并以 {@code errMsg}
 * 抛错（{@code frontend/src/services/toolCall.ts}）。一旦有人给处理器加上 {@code setStatus(409)}，
 * 前端拿不到 200 分支；一旦有人把码改成 0，前端无法区分「刷新后重试」「已决采纳」「停止轮询」。
 * 两者都是静默的行为破坏，只能靠字面量断言挡住。</p>
 *
 * <p>前五条逐码用例用真实 {@link ToolCallController} + 真实 {@link GlobalExceptionHandler}，
 * 只把决策服务替换成抛码桩；最后一条走<b>真实引擎 + 真实 H2</b>，用过期版本触发真正的
 * {@code STATE_CONFLICT}，证明这不是「处理器单测能过、真实链路却不同」。</p>
 */
class DecisionConflictHttpContractTest {

    private static final long CONVERSATION_ID = 9201L;
    private static final long EXECUTION_ID = 9202L;
    private static final String TOOL_CALL_ID = "call-conflict";

    private H2TestDatabase database;
    private SqlSessionTemplate session;
    private ObjectMapper mapper;
    private TransactionTemplate transactions;
    private ToolCallRepositoryImpl tools;
    private LocalExecutionRepository executions;
    private ModelContextService contexts;

    @BeforeEach
    void setup() {
        database = H2TestDatabase.create("DecisionConflictHttpContractTest");
        mapper = new ObjectMapper().findAndRegisterModules();
        session = H2TestDatabase.sqlSession(database.sessionFactory(ExecutionMapper.class, ToolCallMapper.class,
                SessionContextMapper.class, SessionMapper.class));
        transactions = new TransactionTemplate(new DataSourceTransactionManager(database));
        tools = new ToolCallRepositoryImpl(session.getMapper(ToolCallMapper.class), mapper,
                mock(CardAvailabilityPolicy.class));
        executions = ExecutionRepositoryTestFactory.create(session.getMapper(ExecutionMapper.class), mapper);
        contexts = new ModelContextService(
                new SessionContextRepositoryImpl(session.getMapper(SessionContextMapper.class)),
                new LocalSessionContextFileStore(
                        ExecutionRepositoryTestFactory.tempDataDir().toString(), mapper),
                ExecutionRepositoryTestFactory.noTransactions(), mock(SessionContextInflightStore.class));
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    @Test
    @DisplayName("STATE_CONFLICT：HTTP 200 + code 4090 + data 空 + 既有文案")
    void stateConflictIsHttp200WithCode4090() throws Exception {
        assertConflict(4090, DecisionErrorCode.STATE_CONFLICT, "卡片已被其他操作更新，请刷新后重试");
    }

    @Test
    @DisplayName("DECISION_ALREADY_APPLIED：HTTP 200 + code 4091 + 既有文案")
    void alreadyAppliedIsHttp200WithCode4091() throws Exception {
        assertConflict(4091, DecisionErrorCode.DECISION_ALREADY_APPLIED, "该互动已有结论，请查看最新状态");
    }

    @Test
    @DisplayName("INTERACTION_NOT_READY：HTTP 200 + code 4092 + 既有文案")
    void notReadyIsHttp200WithCode4092() throws Exception {
        assertConflict(4092, DecisionErrorCode.INTERACTION_NOT_READY, "互动尚未就绪，请等待执行暂停后再提交");
    }

    @Test
    @DisplayName("EXECUTION_ENDED：HTTP 200 + code 4093 + 既有文案")
    void executionEndedIsHttp200WithCode4093() throws Exception {
        assertConflict(4093, DecisionErrorCode.EXECUTION_ENDED, "执行已结束，该决策不会再生效");
    }

    @Test
    @DisplayName("RESUME_FAILED：HTTP 200 + code 4094 + data 空 + 既有文案")
    void resumeFailedIsHttp200WithCode4094() throws Exception {
        assertConflict(4094, DecisionErrorCode.RESUME_FAILED, "决策已保存，但恢复执行失败，请重试恢复");
    }

    @Test
    @DisplayName("COMMAND_CONFLICT：HTTP 200 + code 4095 + 既有文案")
    void commandConflictIsHttp200WithCode4095() throws Exception {
        assertConflict(4095, DecisionErrorCode.COMMAND_CONFLICT, "同一命令标识对应了不同的请求内容，请刷新后重新提交");
    }

    @Test
    @DisplayName("端到端：过期 expectedVersion 经真实引擎与真实控制器仍是 HTTP 200 + 4090")
    void staleVersionReachesClientAsHttp200With4090() throws Exception {
        stagePlanCard();
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(acpController(realVersionedService()))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        // 库里卡片版本是 1，客户端声称看到 99：真实引擎在这里抛 STATE_CONFLICT。
        mvc.perform(post("/sessions/{id}/interactions/{interactionId}", CONVERSATION_ID, TOOL_CALL_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(TOOL_CALL_ID, "cmd-stale", 99L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4090))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.errMsg").value("卡片已被其他操作更新，请刷新后重试"));
    }

    /**
     * 逐码断言：状态、业务码、data 为空、文案四件套。
     *
     * <p><b>业务码必须是调用方写死的字面量</b>，不能取 {@code code.code()}：拿被测枚举自证的话，
     * 有人把 {@code STATE_CONFLICT} 从 4090 改成别的数字时用例仍全绿，而前端按业务码判定的
     * 契约已经断了。枚举在这里只用来构造异常。</p>
     *
     * @param expectedCode    期望业务码，调用方写死的字面量（4090~4095）
     * @param code            用来构造异常的枚举值
     * @param expectedMessage 期望文案，同样是字面量
     */
    private void assertConflict(int expectedCode, DecisionErrorCode code, String expectedMessage)
            throws Exception {
        VersionedToolCallDecisionService service = mock(VersionedToolCallDecisionService.class);
        when(service.decide(any())).thenThrow(new DecisionConflictException(code, code.message()));
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(acpController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(post("/sessions/{id}/interactions/{interactionId}", CONVERSATION_ID, TOOL_CALL_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(TOOL_CALL_ID, "cmd-" + code.name(), 1L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(expectedCode))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.errMsg").value(expectedMessage));
    }

    private static AcpSessionController acpController(VersionedToolCallDecisionService service) {
        return new AcpSessionController(new AcpSessionFacade(
                mock(SessionService.class), mock(SessionBranchService.class), mock(ChatService.class),
                service, mock(ExecutionLocator.class), mock(AcpConfigService.class),
                mock(AcpSseTransport.class), mock(AcpEventMapper.class), mock(AcpHistoryMapper.class)));
    }

    /** 真实引擎装配：版本校验与冲突抛错都走生产实现，只有协调器用桩（冲突发生在受理之前）。 */
    private VersionedToolCallDecisionService realVersionedService() {
        ToolCallConverter converter = new ToolCallConverter(mapper);
        ImmediateSlotResolutionStrategy immediate = new ImmediateSlotResolutionStrategy(converter,
                mock(ChoiceAnswersValidator.class), tools,
                mock(com.summit.lx.workflow.application.decision.PlanApprovalPermissionReloader.class));
        ApprovalKindHandlers approvalHandlers = new ApprovalKindHandlers(
                new CommandApprovalHandler(mock(ApprovedCommandRestorer.class), converter));
        InteractionDecisionEngine engine = new InteractionDecisionEngine(tools, converter, provider(executions),
                contexts, transactions,
                new CoordinatorResumeAcceptance(mock(ExecutionResumeCoordinator.class)),
                new UnresolvedToolSuspensionGate(tools), immediate,
                new TwoPhaseApprovalStrategy(mock(TwoPhaseApprovalExecutor.class), tools, converter),
                approvalHandlers,
                mock(com.summit.lx.workflow.application.decision.PlanApprovalPermissionReloader.class));
        return new VersionedToolCallDecisionService(tools,
                new DecisionCommandFactory(converter, approvalHandlers), engine,
                new VersionedDecisionContract(converter));
    }

    /** 挂起执行 + 一张待决计划卡：版本 1，供过期版本用例撞冲突。 */
    private void stagePlanCard() {
        ToolMessageEntity slot = ToolMessageEntity.builder().id(TOOL_CALL_ID).name("create_plan")
                .toolOutput("pending").build();
        List<Message> messages = new ArrayList<>(List.of(slot));
        AgentRequest request = AgentRequest.builder()
                .runtimeParameters(AgentRuntimeParameters.builder()
                        .attributes(Map.of(ExecutionAttributes.SESSION_ID, String.valueOf(CONVERSATION_ID))).build())
                .build();
        Execution execution = Execution.builder().id(String.valueOf(EXECUTION_ID)).agentId("chatAgent")
                .agentRequest(request).executionState(ExecutionState.CREATED).messages(messages).build();
        transactions.executeWithoutResult(status -> {
            executions.save(execution);
            execution.startChecked();
            execution.suspendChecked();
            executions.save(execution);
        });
        contexts.replace(CONVERSATION_ID, execution.getMessages());
        tools.save(ToolCall.builder().id(TOOL_CALL_ID).conversationId(CONVERSATION_ID).executionId(EXECUTION_ID)
                .toolName("create_plan").type(ToolCallType.PROMISE).status(ToolCallStatus.PENDING)
                .title("计划").content("{\"kind\":\"PLAN\",\"title\":\"T\",\"text\":\"body\"}")
                .rawInput("{\"args\":{}}").build());
    }

    /** 请求体按 DTO 字段名写出：字段改名会直接让这里编译或断言失败。 */
    private static String body(String toolCallId, String commandId, long expectedVersion) {
        return "{\"conversationId\":" + CONVERSATION_ID + ",\"toolCallId\":\"" + toolCallId
                + "\",\"commandId\":\"" + commandId + "\",\"expectedVersion\":" + expectedVersion
                + ",\"action\":\"APPROVE\",\"text\":\"\"}";
    }

    private static <T> ObjectProvider<T> provider(T value) {
        return new ObjectProvider<>() {
            @Override
            public T getObject() {
                return value;
            }
        };
    }
}
