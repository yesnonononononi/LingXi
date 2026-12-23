package com.summit.lx.workflow.application.input;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.agent.ExecutionState;
import com.summit.core.runtime.loop.ExecutionControlSignal;
import com.summit.core.runtime.loop.InterceptorResult;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopMessages;
import com.summit.core.runtime.loop.LoopResult;
import com.summit.lx.email.MailClaimLivenessFake;
import com.summit.lx.email.application.command.MailRecipient;
import com.summit.lx.email.application.command.MailSendContext;
import com.summit.lx.email.application.service.EmailService;
import com.summit.lx.email.application.service.impl.EmailServiceImpl;
import com.summit.lx.email.application.vo.EmailMessageVO;
import com.summit.lx.email.domain.repository.EmailMessageReceiptRepository;
import com.summit.lx.email.infrastructure.persistence.mapper.EmailMapper;
import com.summit.lx.email.infrastructure.persistence.mapper.EmailMessageMapper;
import com.summit.lx.email.infrastructure.persistence.mapper.EmailMessageReceiptMapper;
import com.summit.lx.email.infrastructure.repository.EmailMessageReceiptRepositoryImpl;
import com.summit.lx.email.infrastructure.repository.EmailMessageRepositoryImpl;
import com.summit.lx.email.infrastructure.repository.EmailRepositoryImpl;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.domain.repository.ExecutionRepository;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.workflow.application.lifecycle.SubExecutionDependency;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.SubAgentWaitInterceptor;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 「等待主理人回信」的判据守卫：真实 H2 + 真实仓储，判据 SQL 的每一支都被单独钉住。
 *
 * <p>判据是「本执行登记的请求邮件还没有被回应」，其中「已收到」按<b>执行级</b>归属：
 * 回执 {@code delivered_at} 非空且 {@code claim_execution_id = 本执行}，或该回信在本轮已注入
 * （{@code DELIVERED_MAIL_IDS}，执行私有属性）。退回信箱级判据会让并发双等待中未被认领的那封
 * 无答复地正常收尾。</p>
 */
class MailReplyWaitGuardTest {

    private static final long ROOT_SESSION_ID = 730L;
    private static final long SUB_SESSION_ID = 7002L;
    private static final long COMMANDER_AGENT_ID = 100L;
    private static final long MEMBER_AGENT_ID = 8L;
    private static final long TEAMMATE_AGENT_ID = 7L;
    /** 队友自己的子会话：与主理人所在根会话不同，回信判定按会话比对。 */
    private static final long TEAMMATE_SESSION_ID = 7003L;
    private static final long TEAM_ID = 3L;
    private static final String ROOT_EXECUTION_ID = "900";
    private static final String EXECUTION_ID = "1234";

    private H2TestDatabase database;
    private EmailService emails;
    private MailInputChannel mail;
    private MailReceiptFlusher flusher;

    @BeforeEach
    void setup() throws Exception {
        database = H2TestDatabase.create("MailReplyWaitGuardTest");
        MybatisConfiguration configuration = database.configuration(
                EmailMapper.class, EmailMessageMapper.class, EmailMessageReceiptMapper.class);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(configuration);
        MybatisPlusInterceptor plugins = new MybatisPlusInterceptor();
        plugins.addInnerInterceptor(new PaginationInnerInterceptor(DbType.H2));
        factory.setPlugins(plugins);
        SqlSessionFactory sessionFactory = factory.getObject();
        SqlSessionTemplate template = H2TestDatabase.sqlSession(sessionFactory);

        EmailRepositoryImpl mailboxes = new EmailRepositoryImpl(template.getMapper(EmailMapper.class));
        EmailMessageRepositoryImpl messages = new EmailMessageRepositoryImpl(
                template.getMapper(EmailMessageMapper.class));
        EmailMessageReceiptRepository receipts = new EmailMessageReceiptRepositoryImpl(
                template.getMapper(EmailMessageReceiptMapper.class), new MailClaimLivenessFake());
        ProxyFactory proxy = new ProxyFactory(new EmailServiceImpl(mailboxes, messages, receipts));
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(database),
                new AnnotationTransactionAttributeSource()));
        emails = (EmailService) proxy.getProxy();
        mail = new MailInputChannel(emails);
        flusher = new MailReceiptFlusher(receipts, messages);
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    @Test
    @DisplayName("登记等待后本轮结束挂起而不是照常完成")
    void waitingMemberSuspendsInsteadOfCompleting() {
        requestReply(EXECUTION_ID, "请决定接口口径");
        Execution execution = memberExecution(EXECUTION_ID);
        assertTrue(mail.hasOpenAsyncDependency(execution), "请求邮件未被回应时必须算开放异步依赖");

        InputResolver resolver = new InputResolver(mail, new SubExecutionResultChannel(new SubExecutionDependency(
                new SessionExecutionRegistry(), mock(SessionRepository.class), mock(ExecutionRepository.class))),
                new ObjectMapper().findAndRegisterModules());
        InterceptorResult result = new SubAgentWaitInterceptor(resolver).onBeforeComplete(context(execution));

        assertEquals(LoopResult.Status.SUSPENDED, result.loopResult().status(),
                "等待回信的执行本轮结束必须挂起，不能照常完成");
    }

    @Test
    @DisplayName("回信本轮刚注入、回执还没落库：命中本轮已投递清单，正常收尾不再挂起")
    void replyInjectedThisRoundCompletesInsteadOfReSuspending() {
        requestReply(EXECUTION_ID, "请决定接口口径");
        EmailMessageVO reply = commanderReply("口径按 A 方案");
        Execution execution = memberExecution(EXECUTION_ID);
        assertTrue(mail.hasOpenAsyncDependency(execution), "回信还没进本轮上下文时仍算等待中");

        mail.markConsumed(execution, List.of(reply));

        assertFalse(mail.hasOpenAsyncDependency(execution),
                "回信已进本轮上下文时不得再挂起，否则这一轮之后没人再叫醒它");
    }

    @Test
    @DisplayName("队友发来的邮件不算主理人的回应：仍留在等待态")
    void teammateMailDoesNotCountAsTheReply() {
        requestReply(EXECUTION_ID, "请决定接口口径");
        EmailMessageVO fromTeammate = emails.sendMail(new MailRecipient(SUB_SESSION_ID, MEMBER_AGENT_ID),
                "我这边先按 B 方案改",
                new MailSendContext(ROOT_SESSION_ID, TEAMMATE_AGENT_ID, TEAMMATE_SESSION_ID, TEAM_ID)).getData();
        Execution execution = memberExecution(EXECUTION_ID);

        mail.markConsumed(execution, List.of(fromTeammate));

        assertTrue(mail.hasOpenAsyncDependency(execution), "只有等待对象（主理人）的邮件才算回应");
    }

    @Test
    @DisplayName("挂起前回信已由本执行交付落库：以回执为准，正常收尾")
    void replyBeforeParkingStillCompletes() {
        requestReply(EXECUTION_ID, "请决定接口口径");
        EmailMessageVO reply = commanderReply("口径按 A 方案");
        Execution execution = memberExecution(EXECUTION_ID);
        assertTrue(emails.claimDelivery(reply.getId(), EXECUTION_ID), "本执行认领回信");

        flusher.flush(executionWithDelivered(execution, List.of(reply.getId())));

        assertTrue(ExecutionAttributes.readLongs(InputAutomationPolicy.attributes(execution),
                        ExecutionAttributes.DELIVERED_MAIL_IDS).isEmpty(),
                "回执落库后本轮已投递清单已清掉，这里只剩回执这一支判据");
        assertFalse(mail.hasOpenAsyncDependency(execution),
                "回执表明本执行已收到回信时，判据不得仍当成等待中");
    }

    @Test
    @DisplayName("判据查询异常必须向外抛，不得被静默当成「没在等」")
    void queryFailureIsNotSwallowedAsNotWaiting() {
        EmailService broken = mock(EmailService.class);
        when(broken.isAwaitingReply(any(), any())).thenThrow(new IllegalStateException("判据查询失败"));
        MailInputChannel channel = new MailInputChannel(broken);

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> channel.hasOpenAsyncDependency(memberExecution(EXECUTION_ID)),
                "查询失败必须让整轮失败，不能伪装成不等待");

        assertTrue(failure.getMessage().contains("判据查询失败"));
    }

    @Test
    @DisplayName("同一 Agent 并发双等待：别人认领并交付的回信不算这封执行已收到")
    void siblingExecutionDeliveredReplyDoesNotSatisfyThisExecution() {
        requestReply("1234", "A 的请求");
        requestReply("5678", "B 的请求");
        EmailMessageVO reply = commanderReply("口径按 A 方案");

        Execution waitingA = memberExecution("1234");
        assertTrue(emails.claimDelivery(reply.getId(), "1234"), "A 认领回信");
        flusher.flush(executionWithDelivered(waitingA, List.of(reply.getId())));

        assertFalse(mail.hasOpenAsyncDependency(memberExecution("1234")),
                "认领并交付回信的执行不再等待");
        assertTrue(mail.hasOpenAsyncDependency(memberExecution("5678")),
                "回信由别的执行认领交付时，本执行不得被误判成已收到");
    }

    @Test
    @DisplayName("陈旧等待登记指向已终结的旧执行：不挡同一 Agent 的新一轮委派")
    void terminalExecutionRequestDoesNotBlockANewDelegation() {
        requestReply("1111", "旧执行登记的请求");

        assertTrue(mail.hasOpenAsyncDependency(memberExecution("1111")), "旧执行自己仍命中自己的登记");
        assertFalse(mail.hasOpenAsyncDependency(memberExecution("2222")),
                "等待登记是执行 id 粒度：陈旧行不得把同一 Agent 的新执行判成仍在等");
    }

    @Test
    @DisplayName("执行 id 回落到 UUID：非数字 claim_execution_id 不得把判据查询炸掉")
    void nonNumericClaimExecutionIdDoesNotBreakTheQuery() {
        requestReply(EXECUTION_ID, "请决定接口口径");
        EmailMessageVO reply = commanderReply("口径按 A 方案");
        String uuidExecutionId = "exec-uuid-3f2a9c1e";
        assertTrue(emails.claimDelivery(reply.getId(), uuidExecutionId), "由执行 id 形态为 UUID 的执行认领回信");
        flusher.flush(executionWithDelivered(memberExecution(uuidExecutionId), List.of(reply.getId())));

        boolean awaiting = assertDoesNotThrow(() -> mail.hasOpenAsyncDependency(memberExecution(EXECUTION_ID)),
                "claim_execution_id 非数字时不得抛类型转换异常，否则整条收尾挂起链路被打挂");

        assertTrue(awaiting, "非数字执行 id 不可能登记等待，也不会把它人的回执当成自己的：仍留在等待态");
    }

    @Test
    @DisplayName("早于请求的旧回信不算本次等待的回应：仍留在等待态")
    void replyBeforeRequestDoesNotSatisfyWait() {
        EmailMessageVO oldReply = commanderReply("上一轮的旧答复");
        requestReply(EXECUTION_ID, "本轮的新问题");
        Execution execution = memberExecution(EXECUTION_ID);
        assertTrue(emails.claimDelivery(oldReply.getId(), EXECUTION_ID), "本执行认领旧回复");
        flusher.flush(executionWithDelivered(execution, List.of(oldReply.getId())));

        assertTrue(mail.hasOpenAsyncDependency(execution),
                "排在请求邮件 (create_at, id) 之前的主理人邮件不得解除本次等待");
    }

    /** 成员执行登记一封「请求主理人回信」的邮件：等待位与邮件同一次 INSERT 写入。 */
    private EmailMessageVO requestReply(String executionId, String content) {
        return emails.sendMail(new MailRecipient(ROOT_SESSION_ID, COMMANDER_AGENT_ID), content,
                new MailSendContext(ROOT_SESSION_ID, MEMBER_AGENT_ID, SUB_SESSION_ID, TEAM_ID,
                        Long.valueOf(executionId))).getData();
    }

    /** 主理人发回成员信箱的回信（不带等待位）。 */
    private EmailMessageVO commanderReply(String content) {
        return emails.sendMail(new MailRecipient(SUB_SESSION_ID, MEMBER_AGENT_ID), content,
                new MailSendContext(ROOT_SESSION_ID, COMMANDER_AGENT_ID, ROOT_SESSION_ID, TEAM_ID)).getData();
    }

    private Execution executionWithDelivered(Execution execution, List<Long> delivered) {
        InputAutomationPolicy.putAttribute(execution, ExecutionAttributes.DELIVERED_MAIL_IDS, delivered);
        return execution;
    }

    private Execution memberExecution(String executionId) {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(ExecutionAttributes.SESSION_ID, String.valueOf(SUB_SESSION_ID));
        attributes.put(ExecutionAttributes.AGENT_ID, String.valueOf(MEMBER_AGENT_ID));
        attributes.put(ExecutionAttributes.ROOT_SESSION_ID, String.valueOf(ROOT_SESSION_ID));
        attributes.put(ExecutionAttributes.ROOT_EXECUTION_ID, ROOT_EXECUTION_ID);
        attributes.put(ExecutionAttributes.TEAM_ID, String.valueOf(TEAM_ID));
        return Execution.builder().id(executionId).executionState(ExecutionState.RUNNING)
                .messages(new ArrayList<>())
                .agentRequest(AgentRequest.builder().runtimeParameters(
                        AgentRuntimeParameters.builder().attributes(attributes).build()).build()).build();
    }

    private static LoopContext context(Execution execution) {
        return LoopContext.withCompactionCounter(LoopMessages.builder().execution(execution).build(),
                new ExecutionControlSignal(execution.getId()), () -> 0, null, execution.getMessages()::addAll);
    }
}
