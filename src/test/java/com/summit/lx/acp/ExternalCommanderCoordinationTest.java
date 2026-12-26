package com.summit.lx.acp;

import com.summit.core.agent.ExecutionState;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.acp.infrastructure.JsonAcpPeerRepository;
import com.summit.lx.email.application.command.MailRecipient;
import com.summit.lx.email.application.command.MailSendContext;
import com.summit.lx.email.application.service.EmailService;
import com.summit.lx.email.application.vo.EmailMessageVO;
import com.summit.lx.email.domain.repository.EmailMessageReceiptRepository;
import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.turn.domain.repo.ChatTurnRepository;
import com.summit.lx.workflow.application.chat.ExecutionContext;
import com.summit.lx.workflow.application.chat.PreparedChatExecutor;
import com.summit.lx.workflow.application.chat.RequestPreparer;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import com.summit.lx.workflow.application.input.CommanderMailWakeService;
import com.summit.lx.workflow.application.input.InputAutomationPolicy;
import com.summit.lx.workflow.application.input.InputTurnAdmission;
import com.summit.lx.workflow.application.input.InputTurnContinuation;
import com.summit.lx.workflow.application.input.InputWakeupService;
import com.summit.lx.workflow.application.input.MailInputChannel;
import com.summit.lx.workflow.application.pending.PendingTaskService;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.workflow.infrastructure.lifecycle.SubAgentChangeDigest;
import com.summit.lx.workflow.infrastructure.lifecycle.SubAgentCompleteNotifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 外部 ACP 指挥者协同贯通测试：
 * 覆盖无框架检查点文件时的统一根归属解析（发信 + 完工提醒）、外部自动续跑上限（MAX_AUTO_ROUNDS）与人工重置、
 * 以及 supportsMcpHttp 跨重启持久化。
 */
class ExternalCommanderCoordinationTest {

    @TempDir
    Path tempDir;

    @Test
    void externalRootWithoutCheckpointResolvesCommanderAndDeliversCompletionMail() {
        ExecutionRepository frameworkRepo = mock(ExecutionRepository.class);
        when(frameworkRepo.findById("5001")).thenReturn(Optional.empty());
        ObjectProvider<ExecutionRepository> frameworkProvider = providerOf(frameworkRepo);

        com.summit.lx.execution.domain.repository.ExecutionRepository businessRepo =
                mock(com.summit.lx.execution.domain.repository.ExecutionRepository.class);
        when(businessRepo.findSessionId(5001L)).thenReturn(Optional.of(100L));

        Session rootSession = mock(Session.class);
        when(rootSession.getId()).thenReturn(100L);
        when(rootSession.getTeamId()).thenReturn(200L);
        SessionRepository sessionRepo = mock(SessionRepository.class);
        when(sessionRepo.findById(100L)).thenReturn(Optional.of(rootSession));

        TeamVO team = TeamVO.builder()
                .id(200L)
                .commanderAgentId(300L)
                .build();
        TeamService teamService = mock(TeamService.class);
        when(teamService.findById(200L)).thenReturn(Result.success(team));

        CommanderMailWakeService wakeService = new CommanderMailWakeService(
                frameworkProvider, mock(InputWakeupService.class), businessRepo, sessionRepo, teamService);

        assertEquals(100L, wakeService.rootSessionId(5001L));
        assertEquals(300L, wakeService.commanderRoleId(5001L));

        EmailService emailService = mock(EmailService.class);
        SubAgentCompleteNotifier notifier = new SubAgentCompleteNotifier(
                frameworkProvider, emailService, mock(SubAgentChangeDigest.class), wakeService);

        notifier.notifyExternalCommander(5001L, 100L, 901L, 9001L, "agy", "Antigravity",
                ExecutionState.COMPLETED, null, "子任务已完成");

        verify(emailService).sendMailOnce(
                eq(new MailRecipient(100L, 300L)),
                contains("子任务已完成"),
                eq(new MailSendContext(100L, 300L, 901L, 200L)),
                eq("sub-agent-finished:9001:300"));
    }

    @Test
    void continueExternalTurnEnforcesMaxAutoRoundsAndResetsAfterHumanTurn() {
        com.summit.lx.execution.domain.repository.ExecutionRepository executions =
                mock(com.summit.lx.execution.domain.repository.ExecutionRepository.class);
        com.summit.lx.execution.domain.model.Execution prevRow = new com.summit.lx.execution.domain.model.Execution();
        prevRow.setId(5001L);
        prevRow.setSessionId(100L);
        prevRow.setStatus(ExecutionStatusCodes.COMPLETED);
        when(executions.findById(5001L)).thenReturn(Optional.of(prevRow));
        when(executions.findUnfinishedBySessions(List.of(100L))).thenReturn(List.of());
        when(executions.findLatestBySessionAndStatus(List.of(100L))).thenReturn(List.of());

        Session session = mock(Session.class);
        when(session.getId()).thenReturn(100L);
        when(session.getTeamId()).thenReturn(200L);
        SessionRepository sessions = mock(SessionRepository.class);
        when(sessions.findById(100L)).thenReturn(Optional.of(session));

        ChatTurnRepository turns = mock(ChatTurnRepository.class);
        when(turns.findByCommandId(anyString())).thenReturn(Optional.empty());

        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        PendingTaskService pendingChats = mock(PendingTaskService.class);
        when(pendingChats.deferAutomatic(anyLong(), anyLong())).thenReturn(false);

        AtomicLong mailSeq = new AtomicLong(10L);
        EmailService emailService = mock(EmailService.class);
        when(emailService.pendingItemsUndelivered(100L, 100L)).thenAnswer(inv -> {
            EmailMessageVO vo = EmailMessageVO.builder()
                    .id(mailSeq.incrementAndGet())
                    .senderId(88L)
                    .senderSessionId(901L)
                    .content("队员交付")
                    .build();
            return List.of(vo);
        });
        when(emailService.claimDelivery(anyLong(), anyString())).thenReturn(true);

        EmailMessageReceiptRepository receipts = mock(EmailMessageReceiptRepository.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        AtomicLong execSeq = new AtomicLong(6000L);
        RequestPreparer preparer = mock(RequestPreparer.class);
        when(preparer.prepare(any())).thenAnswer(inv -> {
            RuntimeContext ctx = mock(RuntimeContext.class);
            when(ctx.isExternal()).thenReturn(true);
            when(ctx.teamId()).thenReturn(200L);
            when(ctx.pendingUserMessage()).thenReturn(UserMessageEntity.from("续跑"));
            when(ctx.executionContext()).thenReturn(
                    ExecutionContext.root(100L, String.valueOf(execSeq.incrementAndGet()), "/repo", null, null));
            return ctx;
        });

        PreparedChatExecutor executor = mock(PreparedChatExecutor.class);
        when(executor.admit(any(), anyString())).thenAnswer(inv -> inv.getArgument(0));
        doAnswer(inv -> {
            RuntimeContext ctx = inv.getArgument(0);
            registry.finishRoot(100L, ctx.executionContext().executionId());
            return null;
        }).when(executor).submitAsync(any());

        InputTurnContinuation continuation = new InputTurnContinuation(
                executions, turns, registry, mock(MailInputChannel.class), mock(InputTurnAdmission.class),
                preparer, executor, providerOf(mock(InputWakeupService.class)), pendingChats,
                sessions, emailService, receipts, txManager);

        // 连续 4 次外部唤醒：只允许前 MAX_AUTO_ROUNDS (3) 次真正受理，第 4 次被上限拦截。
        for (int i = 0; i < InputAutomationPolicy.MAX_AUTO_ROUNDS + 1; i++) {
            continuation.continueExternalTurn(5001L);
        }
        verify(executor, times(InputAutomationPolicy.MAX_AUTO_ROUNDS)).submitAsync(any());
        verify(receipts, times(InputAutomationPolicy.MAX_AUTO_ROUNDS)).markDelivered(anyCollection(), anyString(), eq(100L), any());

        // 人工发起新轮重置计数后，允许再次自动续跑。
        continuation.resetExternalAutoRounds(100L);
        continuation.continueExternalTurn(5001L);
        verify(executor, times(InputAutomationPolicy.MAX_AUTO_ROUNDS + 1)).submitAsync(any());
    }

    @Test
    void supportsMcpHttpPersistsAcrossServiceRestart() {
        Path jsonPath = tempDir.resolve("acp-peers.json");
        JsonAcpPeerRepository repo = new JsonAcpPeerRepository(jsonPath.toString());
        AcpClient acpClient = mock(AcpClient.class);
        when(acpClient.probe(any())).thenReturn(AcpClient.ProbeResult.success(
                1, "Antigravity ACP Server", "1.6.1", "gemini-4-neon", List.of(), true, true));

        AcpPeerRegistryService firstBoot = new AcpPeerRegistryService(repo, acpClient);
        AcpPeerRegistryService.PeerView created = firstBoot.create(new AcpPeerRegistryService.SavePeerCommand(
                "antigravity", "Antigravity", "agy", List.of("acp"), java.util.Map.of(),
                "desc", null, "AUTO_APPROVE", true));
        assertFalse(firstBoot.supportsMcpHttp("antigravity"));

        AcpPeerRegistryService.PeerView probed = firstBoot.probeNow(created.id());
        assertEquals(Boolean.TRUE, probed.supportsMcpHttp());
        assertTrue(firstBoot.supportsMcpHttp("antigravity"));

        // 模拟应用重启：全新 Service 实例（内存 lastProbeByKey 为空），仍能从持久化文件读回 supportsMcpHttp=true。
        AcpPeerRegistryService afterRestart = new AcpPeerRegistryService(
                new JsonAcpPeerRepository(jsonPath.toString()), acpClient);
        assertTrue(afterRestart.supportsMcpHttp("antigravity"));
        assertEquals(Boolean.TRUE, afterRestart.listViews().get(0).supportsMcpHttp());
    }

    private static <T> ObjectProvider<T> providerOf(T instance) {
        @SuppressWarnings("unchecked")
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(instance);
        when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }
}
