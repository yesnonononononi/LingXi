package com.summit.lx.tools.baseTools.sub_agent.communication;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.ExecutionControlSignal;
import com.summit.core.runtime.loop.InterceptorResult;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopMessages;
import com.summit.core.workspace.WorkspaceSpec;
import com.summit.lx.email.application.service.EmailService;
import com.summit.lx.email.application.vo.EmailMessageVO;
import com.summit.lx.email.domain.model.EmailMessage;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.workflow.application.input.MailInputChannel;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.communication.EmailLoopInterceptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 循环拦截器的收件范围回归：它必须用与发信侧相同的规则算出邮箱业务键，
 * 并且只消费 {@code (协作根会话 id, 本执行所在会话)} 这一把业务键。
 *
 * <p>历史缺陷：拦截器拿自己的 execution ID 去做 {@code root = ? OR target = ?} 查询，
 * 同一个执行 ID 命中任一列就会放行整封邮箱；现在不再有这条路径。业务键提升到会话级后，
 * 同一根会话的各轮执行共享同一把键，「停止后迟到的邮件」也能在下一轮被消费。</p>
 */
class EmailLoopInterceptorTest {

    private static final long SESSION_ID = 405L;
    private static final long CHILD_SESSION_ID = 406L;

    private final EmailService emailService = mock(EmailService.class);
    private final EmailLoopInterceptor interceptor = new EmailLoopInterceptor(new MailInputChannel(emailService));

    @Test
    @DisplayName("执行身份缺失（无 AGENT_ID）：不查邮箱、不追加消息")
    void skipsMailboxWhenNoAgentBound() {
        List<Message> appended = new ArrayList<>();

        InterceptorResult result = interceptor.onBeforeModelInvoke(context("900", Map.of(), appended));

        verifyNoInteractions(emailService);
        assertTrue(appended.isEmpty());
        assertTrue(result.next(), "跳过注入只是不消费邮箱，不该中断这一轮");
    }

    @Test
    @DisplayName("无会话归属：算不出邮箱业务键 → 跳过，不查邮箱")
    void skipsMailboxWhenSessionUnresolved() {
        InterceptorResult result = interceptor.onBeforeModelInvoke(
                context("900", Map.of(ExecutionAttributes.AGENT_ID, "7"), new ArrayList<>()));

        verifyNoInteractions(emailService);
        assertTrue(result.next());
    }

    @Test
    @DisplayName("根执行：没有 ROOT_SESSION_ID 属性时取自身 SESSION_ID 作为邮箱业务键（两列同值）")
    void rootExecutionUsesItsOwnSessionId() {
        when(emailService.pendingItemsUndelivered(SESSION_ID, SESSION_ID)).thenReturn(List.of());

        interceptor.onBeforeModelInvoke(context("900",
                Map.of(ExecutionAttributes.AGENT_ID, "7",
                        ExecutionAttributes.SESSION_ID, String.valueOf(SESSION_ID)), new ArrayList<>()));

        verify(emailService).pendingItemsUndelivered(SESSION_ID, SESSION_ID);
    }

    @Test
    @DisplayName("子执行：根会话取 ROOT_SESSION_ID、归属会话取自身子会话 —— 同根同 Agent 多路各读各的")
    void childExecutionUsesRootSessionAttribute() {
        when(emailService.pendingItemsUndelivered(SESSION_ID, CHILD_SESSION_ID)).thenReturn(List.of());

        interceptor.onBeforeModelInvoke(context("1234",
                Map.of(ExecutionAttributes.AGENT_ID, "8",
                        ExecutionAttributes.SESSION_ID, String.valueOf(CHILD_SESSION_ID),
                        ExecutionAttributes.ROOT_SESSION_ID, String.valueOf(SESSION_ID),
                        ExecutionAttributes.ROOT_EXECUTION_ID, "900"), new ArrayList<>()));

        verify(emailService).pendingItemsUndelivered(SESSION_ID, CHILD_SESSION_ID);
        verify(emailService, never()).pendingItemsUndelivered(1234L, CHILD_SESSION_ID);
    }

    @Test
    @DisplayName("消费到的消息以 UserMessage 追加到模型上下文末尾")
    void appendsConsumedMessagesAsUserMessages() {
        when(emailService.pendingItemsUndelivered(SESSION_ID, SESSION_ID)).thenReturn(List.of(
                message(1L, 100L, "请处理甲"),
                message(2L, 101L, "请处理乙")));
        // 认领是注入的前置条件（真实实现在轮询时逐条认领，拿不到投递权就不注入）。
        when(emailService.claimDelivery(anyLong(), anyString())).thenReturn(true);

        List<Message> appended = new ArrayList<>();
        interceptor.onBeforeModelInvoke(context("900",
                Map.of(ExecutionAttributes.AGENT_ID, "7",
                        ExecutionAttributes.SESSION_ID, String.valueOf(SESSION_ID)), appended));

        assertEquals(2, appended.size());
        for (Message message : appended) {
            assertEquals(Map.of(UserMessageEntity.COMPACT, false),
                    assertInstanceOf(UserMessageEntity.class, message).getAttrs());
        }
        assertTrue(appended.get(0) instanceof UserMessageEntity);
        assertTrue(((UserMessageEntity) appended.get(0)).text().contains("请处理甲"));
        assertTrue(((UserMessageEntity) appended.get(0)).text().contains("100"));
        assertTrue(((UserMessageEntity) appended.get(1)).text().contains("请处理乙"));
    }

    @Test
    @DisplayName("空收件箱：保持安静，不注入任何话术")
    void staysSilentWhenInboxEmpty() {
        when(emailService.pendingItemsUndelivered(SESSION_ID, SESSION_ID)).thenReturn(List.of());

        List<Message> appended = new ArrayList<>();
        interceptor.onBeforeModelInvoke(context("900",
                Map.of(ExecutionAttributes.AGENT_ID, "7",
                        ExecutionAttributes.SESSION_ID, String.valueOf(SESSION_ID)), appended));

        assertTrue(appended.isEmpty(),
                "收件箱为空时必须完全静默：任何催办话术都会让模型误以为上一封没发出去，从而重发");
    }

    @Test
    @DisplayName("消费返回 null 数据：同样保持安静，不抛异常")
    void staysSilentWhenConsumeReturnsNullData() {
        when(emailService.pendingItemsUndelivered(SESSION_ID, SESSION_ID)).thenReturn(null);

        List<Message> appended = new ArrayList<>();
        interceptor.onBeforeModelInvoke(context("900",
                Map.of(ExecutionAttributes.AGENT_ID, "7",
                        ExecutionAttributes.SESSION_ID, String.valueOf(SESSION_ID)), appended));

        assertTrue(appended.isEmpty());
    }

    @Test
    @DisplayName("取信失败必须向上抛出：消息只消费一次，吞掉等于静默丢弃协作方的新需求")
    void propagatesConsumeFailure() {
        when(emailService.pendingItemsUndelivered(SESSION_ID, SESSION_ID)).thenThrow(new IllegalStateException("邮箱不可用"));

        assertThrows(IllegalStateException.class,
                () -> interceptor.onBeforeModelInvoke(context("900",
                        Map.of(ExecutionAttributes.AGENT_ID, "7",
                                ExecutionAttributes.SESSION_ID, String.valueOf(SESSION_ID)), new ArrayList<>())));
    }

    private static LoopContext context(String executionId, Map<String, Object> attributes, List<Message> appended) {
        Execution execution = Execution.builder()
                .id(executionId)
                .agentRequest(AgentRequest.builder()
                        .workspaceSpec(TEST_WORKSPACE)
                        .runtimeParameters(AgentRuntimeParameters.builder().attributes(attributes).build())
                        .build())
                .build();
        LoopMessages loopMessages = LoopMessages.builder().execution(execution).build();
        return LoopContext.builder().loopMessages(loopMessages).signal(new ExecutionControlSignal(executionId)).consecutiveCompactTurns(() -> 0).appendMessage(appended::addAll).build();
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

    private static EmailMessageVO message(Long id, Long senderId, String content) {
        return EmailMessageVO.builder()
                .id(id)
                .emailId(900L)
                .senderId(senderId)
                .content(content)
                .status(EmailMessage.EMStatus.CONSUMED)
                .createAt(Instant.now())
                .build();
    }
}
