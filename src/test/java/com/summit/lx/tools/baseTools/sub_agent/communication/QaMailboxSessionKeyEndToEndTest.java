package com.summit.lx.tools.baseTools.sub_agent.communication;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.Message;
import com.summit.core.runtime.loop.ExecutionControlSignal;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopMessages;
import com.summit.core.tool.ToolExecution;
import com.summit.core.workspace.WorkspaceSpec;
import com.summit.lx.email.MailClaimLivenessFake;
import com.summit.lx.email.application.service.impl.EmailServiceImpl;
import com.summit.lx.email.domain.model.EmailMessage;
import com.summit.lx.email.domain.repository.EmailMessageReceiptRepository;
import com.summit.lx.email.domain.repository.EmailMessageRepository;
import com.summit.lx.email.domain.repository.EmailRepository;
import com.summit.lx.email.infrastructure.persistence.mapper.EmailMapper;
import com.summit.lx.email.infrastructure.persistence.mapper.EmailMessageMapper;
import com.summit.lx.email.infrastructure.persistence.mapper.EmailMessageReceiptMapper;
import com.summit.lx.email.infrastructure.repository.EmailMessageReceiptRepositoryImpl;
import com.summit.lx.email.infrastructure.repository.EmailMessageRepositoryImpl;
import com.summit.lx.email.infrastructure.repository.EmailRepositoryImpl;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.persistence.MyBatisTypeHandlers;
import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.shared.support.InputTestSupport;
import com.summit.lx.workflow.application.input.CommanderMailWakeService;
import com.summit.lx.workflow.application.input.MailInputChannel;
import com.summit.lx.workflow.application.input.MailReceiptFlusher;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.communication.EmailLoopInterceptor;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.communication.MailWakeMisuseDetector;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.communication.SendMailToAgentTool;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.SubAgentWaitInterceptor;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 独立验证（QA）：邮箱业务键由「协作根执行 + 收件 Agent」升级为「协作根会话 + 收件会话」的<b>端到端</b>证据。
 *
 * <p>与既有单元测试的分工：既有单元测试用 mock 校验「传了哪个键」。本测试把
 * <b>真实</b> {@link EmailServiceImpl}（H2 镜像 email / email_message 两表）与
 * <b>真实</b> {@link SendMailToAgentTool}（投递侧）、<b>真实</b> {@link EmailLoopInterceptor}
 * （消费侧）、<b>真实</b> {@link SubAgentWaitInterceptor}（收尾判定侧的只读判据）接在一起，
 * 证明三处的键在真实落库 / 回查语义下确实指向同一把邮箱，而不是各说各话。</p>
 *
 * <p>核心风险点（停止后迟到邮件）：子执行发信与「下一轮全新根执行」取信，执行 id 不同，
 * 但双方都在同一把「主理人会话邮箱」上 —— 只要键按会话落，邮件就一定被下一轮消费。</p>
 */
class QaMailboxSessionKeyEndToEndTest {

    private static final long ROOT_SESSION_ID = 7001L;
    private static final long CHILD_SESSION_ID = 7002L;
    private static final long TEAMMATE_SESSION_ID = 7L;
    private static final long TEAMMATE_AGENT_ID = 7L;
    private static final long ROOT_EXECUTION_ID = 8800L;
    private static final long ROOT_AGENT_ID = 100L;
    private static final long CHILD_AGENT_ID = 8L;

    private H2TestDatabase database;
    private EmailMapper emailMapper;
    private EmailMessageMapper messageMapper;
    private EmailRepository emailRepository;
    private EmailMessageRepository messageRepository;
    private EmailMessageReceiptRepository receiptRepository;
    private MailReceiptFlusher flusher;
    private EmailServiceImpl service;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final CommanderMailWakeService commanderMailWakeService = mock(CommanderMailWakeService.class);
    /** 收件人定位靠子会话行；本测试只镜像 email 两表，会话行用替身给出归属关系。 */
    private final SessionRepository sessionRepository = mock(SessionRepository.class);

    @BeforeEach
    void setup() throws Exception {
        database = H2TestDatabase.create("QaMailboxSessionKeyEndToEndTest");
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);

        MyBatisTypeHandlers.registerAll(configuration);
        configuration.addMapper(EmailMapper.class);
        configuration.addMapper(EmailMessageMapper.class);
        configuration.addMapper(EmailMessageReceiptMapper.class);
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.H2));
        configuration.addInterceptor(interceptor);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(configuration);
        SqlSessionFactory sessionFactory = factory.getObject();
        SqlSessionTemplate session = H2TestDatabase.sqlSession(sessionFactory);
        emailMapper = session.getMapper(EmailMapper.class);
        messageMapper = session.getMapper(EmailMessageMapper.class);
        emailRepository = new EmailRepositoryImpl(emailMapper);
        messageRepository = new EmailMessageRepositoryImpl(messageMapper);
        receiptRepository = new EmailMessageReceiptRepositoryImpl(
                session.getMapper(EmailMessageReceiptMapper.class), new MailClaimLivenessFake());
        flusher = new MailReceiptFlusher(receiptRepository, messageRepository);
        service = new EmailServiceImpl(emailRepository, messageRepository, receiptRepository);

        when(commanderMailWakeService.commanderRoleId(ROOT_EXECUTION_ID)).thenReturn(ROOT_AGENT_ID);
        when(sessionRepository.findById(ROOT_SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(ROOT_SESSION_ID).rootSessionId(Session.ROOT_SESSION_ID).name("主理人会话").build()));
        when(sessionRepository.findById(TEAMMATE_SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(TEAMMATE_SESSION_ID).rootSessionId(ROOT_SESSION_ID)
                        .agentId(TEAMMATE_AGENT_ID).name("队员 (1)").build()));
        when(sessionRepository.findById(CHILD_SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(CHILD_SESSION_ID).rootSessionId(ROOT_SESSION_ID)
                        .agentId(CHILD_AGENT_ID).name("队员 (2)").build()));
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    @Test
    @DisplayName("投递侧按收件会话落箱：根发给队员子会话 7 → (根会话,7)；子发回主理人 → (根会话,根会话)")
    void rootAndChildProducersShareRootSessionMailboxKey() {
        SendMailToAgentTool tool = new SendMailToAgentTool(objectMapper, service, commanderMailWakeService,
                sessionRepository, mock(MailWakeMisuseDetector.class));

        // 根执行发信：只有 SESSION_ID（= 根会话），没有 ROOT_SESSION_ID。
        assertTrue(tool.execute(execution("900", Map.of(
                ExecutionAttributes.AGENT_ID, String.valueOf(ROOT_AGENT_ID),
                ExecutionAttributes.SESSION_ID, String.valueOf(ROOT_SESSION_ID)),
                "{\"subSessionId\":7,\"mailContent\":\"根发给子\"}")).isSuccess());

        // 子执行发信：SESSION_ID 是子会话，ROOT_SESSION_ID 才是协作根会话；收件是主理人所在根会话。
        assertTrue(tool.execute(execution("1234", Map.of(
                ExecutionAttributes.AGENT_ID, String.valueOf(CHILD_AGENT_ID),
                ExecutionAttributes.SESSION_ID, String.valueOf(CHILD_SESSION_ID),
                ExecutionAttributes.ROOT_SESSION_ID, String.valueOf(ROOT_SESSION_ID),
                ExecutionAttributes.ROOT_EXECUTION_ID, String.valueOf(ROOT_EXECUTION_ID)),
                String.format("{\"subSessionId\":%d,\"mailContent\":\"子发回根\"}", ROOT_SESSION_ID))).isSuccess());

        // 两把邮箱都挂在「协作根会话 7001」下：一把收件是子会话 7，一把收件是主理人所在根会话。
        assertEquals(2L, emailMapper.selectCount(null).longValue(), "两封信落在根会话下的两个会话邮箱（收件 7 / 收件 7001）");
        assertTrue(emailRepository.findByBusinessKey(ROOT_SESSION_ID, TEAMMATE_SESSION_ID).isPresent(),
                "根发信键 = (协作根会话, 收件子会话)");
        assertTrue(emailRepository.findByBusinessKey(ROOT_SESSION_ID, ROOT_SESSION_ID).isPresent(),
                "子发信键 = (协作根会话, 主理人所在根会话)");

        // 反证：绝不存在以「执行 id」为键的邮箱。
        assertTrue(emailRepository.findByBusinessKey(ROOT_EXECUTION_ID, TEAMMATE_SESSION_ID).isEmpty(),
                "邮箱键不得退化为执行 id");
        assertTrue(emailRepository.findByBusinessKey(ROOT_EXECUTION_ID, ROOT_SESSION_ID).isEmpty());
        assertTrue(emailRepository.findByBusinessKey(CHILD_SESSION_ID, ROOT_SESSION_ID).isEmpty(),
                "协作根会话列不得被写成子会话 id");
    }

    @Test
    @DisplayName("【核心风险】停止后迟到邮件：主理人会话邮箱落箱，下一轮全新根执行（新执行 id）仍被消费；三处同键")
    void lateMailAfterRootStopIsConsumedByNextRoundUnderRootSessionKey() {
        SendMailToAgentTool tool = new SendMailToAgentTool(objectMapper, service, commanderMailWakeService,
                sessionRepository, mock(MailWakeMisuseDetector.class));

        // 1) 根执行 E1 已停止（不再消费）。子执行此刻发来迟到邮件 —— 收件是主理人会话；唤醒目标 = 根执行 E1。
        assertTrue(tool.execute(execution("1234", Map.of(
                ExecutionAttributes.AGENT_ID, String.valueOf(CHILD_AGENT_ID),
                ExecutionAttributes.SESSION_ID, String.valueOf(CHILD_SESSION_ID),
                ExecutionAttributes.ROOT_SESSION_ID, String.valueOf(ROOT_SESSION_ID),
                ExecutionAttributes.ROOT_EXECUTION_ID, String.valueOf(ROOT_EXECUTION_ID)),
                String.format("{\"subSessionId\":%d,\"mailContent\":\"交付通知\"}", ROOT_SESSION_ID))).isSuccess());
        verify(commanderMailWakeService).wakeIfRecipient(ROOT_EXECUTION_ID, ROOT_SESSION_ID);

        // 2) 收尾判定侧（只读）与投递侧同键：hasPending(根会话, 主理人会话) 必须为真。
        assertTrue(service.hasPending(ROOT_SESSION_ID, ROOT_SESSION_ID), "收尾判定侧必须用主理人会话看到这封信");
        // 只读：连判两次，消息仍是 PENDING，绝不被判定掉。
        assertTrue(service.hasPending(ROOT_SESSION_ID, ROOT_SESSION_ID));
        Long messageId = emailRepository.findByBusinessKey(ROOT_SESSION_ID, ROOT_SESSION_ID)
                .flatMap(mail -> messageRepository.findPendingByEmailIds(List.of(mail.getId())).stream().findFirst())
                .map(EmailMessage::getId).orElseThrow();
        assertEquals(EmailMessage.EMStatus.PENDING,
                messageRepository.findById(messageId).orElseThrow().getStatus(),
                "hasPending 是只读判据，不得把消息消费掉");

        // 3) 收尾驻留判定用同一把键：真实 SubAgentWaitInterceptor 在无子执行时因「有未处理输入」驻留。
        SessionExecutionRegistry emptyRegistry = new SessionExecutionRegistry();
        SubAgentWaitInterceptor wait = new SubAgentWaitInterceptor(InputTestSupport.collaboration(emptyRegistry, service));
        assertFalse(wait.onBeforeComplete(rootContext("E1", ROOT_SESSION_ID, ROOT_AGENT_ID)).next(),
                "收尾判定与投递同键：有未处理输入时必须驻留，不得提前 COMPLETED");

        // 4) 下一轮全新根执行 E2：执行 id 与 E1 不同，会话 id 相同 —— 消费侧必须仍命中同一把邮箱。
        Execution nextRound = execution("E2", ROOT_SESSION_ID, ROOT_AGENT_ID);
        EmailLoopInterceptor consumer = new EmailLoopInterceptor(new MailInputChannel(service));
        consumer.onBeforeModelInvoke(loopContext(nextRound, new ArrayList<>()));

        // 5) 注入后、检查点提交前：库里还没有回执，所以仍算「未投递」—— 崩在这一步只会重复注入。
        assertTrue(service.hasPending(ROOT_SESSION_ID, ROOT_SESSION_ID),
                "回执未落库时仍算未投递（宁可重复一次，不可丢）");

        // 6) 检查点提交那次事务里写回执：此后同一封邮件不再被任何新执行取到。
        flusher.flush(nextRound);
        assertFalse(service.hasPending(ROOT_SESSION_ID, ROOT_SESSION_ID), "回执落库后不再是未投递");
        assertEquals(1, receiptRepository.findMessageIdsByEmailId(
                        emailRepository.findByBusinessKey(ROOT_SESSION_ID, ROOT_SESSION_ID).orElseThrow().getId())
                .size(), "回执是权威判据：一封信只被认领一次");
        assertTrue(service.pendingItemsUndelivered(ROOT_SESSION_ID, ROOT_SESSION_ID).isEmpty(),
                "已认领的邮件绝不能再进任何一个新执行的上下文");
    }

    @Test
    @DisplayName("消费侧真正取回正文：下一轮模型上下文被追加该邮件的用户消息")
    void nextRoundActuallyReceivesTheMailContent() {
        SendMailToAgentTool tool = new SendMailToAgentTool(objectMapper, service, commanderMailWakeService,
                sessionRepository, mock(MailWakeMisuseDetector.class));
        assertTrue(tool.execute(execution("1234", Map.of(
                ExecutionAttributes.AGENT_ID, String.valueOf(CHILD_AGENT_ID),
                ExecutionAttributes.SESSION_ID, String.valueOf(CHILD_SESSION_ID),
                ExecutionAttributes.ROOT_SESSION_ID, String.valueOf(ROOT_SESSION_ID),
                ExecutionAttributes.ROOT_EXECUTION_ID, String.valueOf(ROOT_EXECUTION_ID)),
                String.format("{\"subSessionId\":%d,\"mailContent\":\"构建产物已就绪\"}", ROOT_SESSION_ID))).isSuccess());

        List<Message> appended = new ArrayList<>();
        Execution nextRound = execution("E2", ROOT_SESSION_ID, ROOT_AGENT_ID);
        EmailLoopInterceptor consumer = new EmailLoopInterceptor(new MailInputChannel(service));
        consumer.onBeforeModelInvoke(loopContext(nextRound, appended));

        assertEquals(1, appended.size(), "取信钩子应把待处理邮件作为一条用户消息注入");
        assertTrue(appended.getFirst().text().contains("构建产物已就绪"),
                "实际注入的上下文应包含邮件正文，实际=" + appended.getFirst().text());
        flusher.flush(nextRound);
        assertFalse(service.hasPending(ROOT_SESSION_ID, ROOT_SESSION_ID));
    }

    private static ToolExecution execution(String executionId, Map<String, Object> attributes, String args) {
        return ToolExecution.builder()
                .executionId(executionId)
                .attributes(attributes)
                .args(args)
                .build();
    }

    private static LoopContext rootContext(String executionId, long sessionId, long agentId) {
        return loopContext(execution(executionId, sessionId, agentId), new ArrayList<>());
    }

    /** 最小执行：只带会话与 Agent 属性，邮箱按键解析依赖它们。 */
    private static Execution execution(String executionId, long sessionId, long agentId) {
        return Execution.builder()
                .id(executionId)
                .agentRequest(AgentRequest.builder()
                        .workspaceSpec(TEST_WORKSPACE)
                        .runtimeParameters(AgentRuntimeParameters.builder().attributes(Map.of(
                                ExecutionAttributes.SESSION_ID, String.valueOf(sessionId),
                                ExecutionAttributes.AGENT_ID, String.valueOf(agentId))).build())
                        .build())
                .build();
    }

    private static LoopContext loopContext(Execution execution, List<Message> appended) {
        LoopMessages loopMessages = LoopMessages.builder().execution(execution).build();
        return LoopContext.builder().loopMessages(loopMessages).signal(new ExecutionControlSignal(execution.getId())).consecutiveCompactTurns(() -> 0).appendMessage(appended::addAll).build();
    }

    private static final WorkspaceSpec TEST_WORKSPACE = new WorkspaceSpec() {
        @Override
        public String provider() {
            return "test";
        }

        @Override
        public String workDir() {
            return "D:/tmp";
        }
    };
}
