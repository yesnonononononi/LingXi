package com.summit.lx.acp;

import com.summit.core.agent.ExecutionState;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.acp.infrastructure.JsonAcpPeerRepository;
import com.summit.lx.email.application.command.MailRecipient;
import com.summit.lx.email.application.command.MailSendContext;
import com.summit.lx.email.application.service.EmailService;
import com.summit.lx.email.application.vo.EmailMessageVO;
import com.summit.lx.email.domain.repository.EmailMessageReceiptRepository;
import com.summit.lx.email.domain.repository.EmailMessageRepository;
import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.turn.domain.repo.ChatTurnRepository;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.application.acp.ExternalCollaborationPolicy;
import com.summit.lx.workflow.application.chat.ExecutionContext;
import com.summit.lx.workflow.application.chat.PreparedChatExecutor;
import com.summit.lx.workflow.application.chat.RequestPreparer;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import com.summit.lx.workflow.application.input.CommanderMailWakeService;
import com.summit.lx.workflow.application.input.ExternalAutoRoundPolicy;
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

import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 外部 ACP 指挥者协同贯通测试：
 * 覆盖无框架检查点文件时的统一根归属解析（发信 + 完工提醒 + 遗弃提醒）、
 * 认领与回执落库执行 ID 一致性、外部自动续跑上限（MAX_AUTO_ROUNDS）与人工重置、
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
                emailService, mock(SubAgentChangeDigest.class), wakeService);

        notifier.notifyExternalCommander(5001L, 100L, 901L, 9001L, "agy", "Antigravity",
                ExecutionState.COMPLETED, null, "子任务已完成");

        verify(emailService).sendMailOnce(
                eq(new MailRecipient(100L, 300L)),
                contains("子任务已完成"),
                eq(new MailSendContext(100L, 300L, 901L, 200L)),
                eq("sub-agent-finished:9001:300"));

        notifier.notifyAbandoned(5001L, 902L);
        verify(emailService).sendMailOnce(
                eq(new MailRecipient(100L, 300L)),
                contains("902"),
                eq(new MailSendContext(100L, 300L, 100L, 200L)),
                eq("sub-agent-abandoned:5001:902"));
    }

    @Test
    void continueExternalTurnMatchesClaimAndDeliveryExecutionIdAndEnforcesMaxAutoRounds() {
        com.summit.lx.execution.domain.repository.ExecutionRepository executions =
                mock(com.summit.lx.execution.domain.repository.ExecutionRepository.class);
        com.summit.lx.execution.domain.model.Execution prevSummary = new com.summit.lx.execution.domain.model.Execution();
        prevSummary.setId(5001L);
        prevSummary.setSessionId(100L);
        prevSummary.setStatus(ExecutionStatusCodes.COMPLETED);
        when(executions.findCheckpointSummary(5001L)).thenReturn(Optional.of(prevSummary));
        when(executions.findUnfinishedBySessions(List.of(100L))).thenReturn(List.of());
        when(executions.findLatestBySessionAndStatus(List.of(100L))).thenReturn(List.of());

        Session session = mock(Session.class);
        when(session.getId()).thenReturn(100L);
        when(session.ownerRootSessionId()).thenReturn(100L);
        when(session.getTeamId()).thenReturn(200L);
        SessionRepository sessions = mock(SessionRepository.class);
        when(sessions.findById(100L)).thenReturn(Optional.of(session));

        ChatTurnRepository turns = mock(ChatTurnRepository.class);
        when(turns.findByCommandId(anyString())).thenReturn(Optional.empty());

        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        PendingTaskService pendingChats = mock(PendingTaskService.class);
        when(pendingChats.deferAutomatic(anyLong(), anyLong())).thenReturn(false);

        // 模拟真实 email_message_receipt 表的归属校验：markDelivered 仅在 claim_execution_id 严格一致时落库。
        Map<Long, String> claimedHolderByMailId = new ConcurrentHashMap<>();
        Set<Long> deliveredMailIds = ConcurrentHashMap.newKeySet();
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
        when(emailService.claimDelivery(anyLong(), anyString())).thenAnswer(inv -> {
            Long mailId = inv.getArgument(0);
            String claimExecId = inv.getArgument(1);
            claimedHolderByMailId.put(mailId, claimExecId);
            return true;
        });

        EmailMessageReceiptRepository receipts = mock(EmailMessageReceiptRepository.class);
        when(receipts.markDelivered(anyCollection(), anyString(), eq(100L), any())).thenAnswer(inv -> {
            Collection<Long> ids = inv.getArgument(0);
            String execId = inv.getArgument(1);
            Set<Long> confirmed = new LinkedHashSet<>();
            for (Long id : ids) {
                if (execId.equals(claimedHolderByMailId.get(id)) && deliveredMailIds.add(id)) {
                    confirmed.add(id);
                }
            }
            return confirmed;
        });
        EmailMessageRepository messages = mock(EmailMessageRepository.class);

        AtomicLong execSeq = new AtomicLong(6000L);
        RequestPreparer preparer = mock(RequestPreparer.class);
        when(preparer.prepare(any())).thenAnswer(inv -> {
            RuntimeContext ctx = mock(RuntimeContext.class);
            when(ctx.isExternalTeamCommander()).thenReturn(true);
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

        MailInputChannel mailChannel = new MailInputChannel(emailService);
        InputTurnAdmission admission = new InputTurnAdmission(
                executor, turns, providerOf(mock(ExecutionRepository.class)), mailChannel, receipts, messages);
        ExternalAutoRoundPolicy autoRounds = new ExternalAutoRoundPolicy();
        SettingsProvider settingsProvider = mock(SettingsProvider.class);
        when(settingsProvider.current()).thenReturn(Optional.empty());
        InputTurnContinuation continuation = new InputTurnContinuation(
                executions, turns, registry, mailChannel, admission,
                preparer, executor, providerOf(mock(InputWakeupService.class)), pendingChats,
                sessions, autoRounds, new ExternalCollaborationPolicy(settingsProvider));

        // 连续 4 次外部唤醒：只允许前 MAX_AUTO_ROUNDS (3) 次真正受理，且每封邮件的回执都必须因执行 ID 一致而真正落库。
        for (int i = 0; i < InputAutomationPolicy.MAX_AUTO_ROUNDS + 1; i++) {
            continuation.continueExternalTurn(5001L);
        }
        verify(executor, times(InputAutomationPolicy.MAX_AUTO_ROUNDS)).submitAsync(any());
        assertEquals(Set.of(11L, 12L, 13L), deliveredMailIds,
                "认领与落库必须使用同一执行 ID（5001），回执才能真正写入 delivered_at");
        verify(receipts, times(InputAutomationPolicy.MAX_AUTO_ROUNDS))
                .markDelivered(anyCollection(), eq("5001"), eq(100L), any());
        verify(messages, times(InputAutomationPolicy.MAX_AUTO_ROUNDS)).consumeByIds(anyCollection());

        // 人工发起新轮重置计数后，允许再次自动续跑。
        autoRounds.reset(100L);
        continuation.continueExternalTurn(5001L);
        verify(executor, times(InputAutomationPolicy.MAX_AUTO_ROUNDS + 1)).submitAsync(any());
        assertTrue(deliveredMailIds.contains(14L));
    }

    @Test
    void continueExternalTurnWakesNonTeamGeneralDelegationRootOnlyWhenSubAgentModeEnabled() {
        com.summit.lx.execution.domain.repository.ExecutionRepository executions =
                mock(com.summit.lx.execution.domain.repository.ExecutionRepository.class);
        com.summit.lx.execution.domain.model.Execution prevSummary = new com.summit.lx.execution.domain.model.Execution();
        prevSummary.setId(7001L);
        prevSummary.setSessionId(120L);
        prevSummary.setStatus(ExecutionStatusCodes.COMPLETED);
        when(executions.findCheckpointSummary(7001L)).thenReturn(Optional.of(prevSummary));
        when(executions.findUnfinishedBySessions(List.of(120L))).thenReturn(List.of());
        when(executions.findLatestBySessionAndStatus(List.of(120L))).thenReturn(List.of());

        Session session = mock(Session.class);
        when(session.getId()).thenReturn(120L);
        when(session.ownerRootSessionId()).thenReturn(120L);
        when(session.getTeamId()).thenReturn(null);
        SessionRepository sessions = mock(SessionRepository.class);
        when(sessions.findById(120L)).thenReturn(Optional.of(session));

        ChatTurnRepository turns = mock(ChatTurnRepository.class);
        when(turns.findByCommandId(anyString())).thenReturn(Optional.empty());

        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        PendingTaskService pendingChats = mock(PendingTaskService.class);
        when(pendingChats.deferAutomatic(anyLong(), anyLong())).thenReturn(false);

        EmailService emailService = mock(EmailService.class);
        when(emailService.pendingItemsUndelivered(120L, 120L)).thenReturn(List.of(
                EmailMessageVO.builder().id(99L).senderId(88L).senderSessionId(902L).content("通用子代理交付").build()));
        when(emailService.claimDelivery(99L, "7001")).thenReturn(true);

        EmailMessageReceiptRepository receipts = mock(EmailMessageReceiptRepository.class);
        when(receipts.markDelivered(anyCollection(), eq("7001"), eq(120L), any())).thenReturn(Set.of(99L));
        EmailMessageRepository messages = mock(EmailMessageRepository.class);

        RequestPreparer preparer = mock(RequestPreparer.class);
        AtomicBoolean preparedAsGeneralDelegation = new AtomicBoolean(true);
        when(preparer.prepare(any())).thenAnswer(inv -> {
            RuntimeContext ctx = mock(RuntimeContext.class);
            when(ctx.isExternal()).thenReturn(true);
            when(ctx.isExternalGeneralDelegation()).thenReturn(preparedAsGeneralDelegation.get());
            when(ctx.pendingUserMessage()).thenReturn(UserMessageEntity.from("续跑"));
            when(ctx.executionContext()).thenReturn(ExecutionContext.root(120L, "8001", "/repo", null, null));
            return ctx;
        });

        PreparedChatExecutor executor = mock(PreparedChatExecutor.class);
        when(executor.admit(any(), anyString())).thenAnswer(inv -> inv.getArgument(0));

        MailInputChannel mailChannel = new MailInputChannel(emailService);
        InputTurnAdmission admission = new InputTurnAdmission(
                executor, turns, providerOf(mock(ExecutionRepository.class)), mailChannel, receipts, messages);
        ExternalAutoRoundPolicy autoRounds = new ExternalAutoRoundPolicy();

        SettingsProvider settingsProvider = mock(SettingsProvider.class);
        SettingsView disabledView = mock(SettingsView.class);
        when(disabledView.subAgentMode()).thenReturn(false);
        when(settingsProvider.current()).thenReturn(Optional.of(disabledView));

        InputTurnContinuation continuation = new InputTurnContinuation(
                executions, turns, registry, mailChannel, admission,
                preparer, executor, providerOf(mock(InputWakeupService.class)), pendingChats,
                sessions, autoRounds, new ExternalCollaborationPolicy(settingsProvider));

        // 1) subAgentMode 关闭时，非团队外部根会话不得自动续跑
        continuation.continueExternalTurn(7001L);
        verify(executor, never()).submitAsync(any());

        // 2) subAgentMode 开启，但准备出的上下文并非非团队单聊（如已绑定团队）时，contextGuard 必须拦截
        SettingsView enabledView = mock(SettingsView.class);
        when(enabledView.subAgentMode()).thenReturn(true);
        when(settingsProvider.current()).thenReturn(Optional.of(enabledView));
        preparedAsGeneralDelegation.set(false);
        continuation.continueExternalTurn(7001L);
        verify(executor, never()).submitAsync(any());

        // 3) subAgentMode 开启且上下文确为外部非团队单聊时，自动续跑并确认交付回执
        preparedAsGeneralDelegation.set(true);
        continuation.continueExternalTurn(7001L);
        verify(executor, times(1)).submitAsync(any());
        verify(receipts, times(1)).markDelivered(eq(List.of(99L)), eq("7001"), eq(120L), any());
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
                "antigravity", "Antigravity", "agy", List.of("acp"), Map.of(),
                "desc", null, "AUTO_APPROVE", true));
        assertFalse(firstBoot.supportsMcpHttp("antigravity"));
        assertFalse(firstBoot.supportsMcpHttp("  "), "空节点标识不得当成声明了能力");

        AcpPeerRegistryService.PeerView probed = firstBoot.probeNow(created.id());
        assertEquals(Boolean.TRUE, probed.supportsMcpHttp());
        assertTrue(firstBoot.supportsMcpHttp("antigravity"));

        // 模拟应用重启：全新 Service 实例（内存 lastProbeByKey 为空），仍能从持久化文件读回 supportsMcpHttp=true。
        AcpPeerRegistryService afterRestart = new AcpPeerRegistryService(
                new JsonAcpPeerRepository(jsonPath.toString()), acpClient);
        assertTrue(afterRestart.supportsMcpHttp("antigravity"));
        assertEquals(Boolean.TRUE, afterRestart.listViews().get(0).supportsMcpHttp());

        // 探测失败不得把已持久化的能力声明抹成「不支持」：一次拉不起子进程不能改变节点声明的能力。
        when(acpClient.probe(any())).thenReturn(AcpClient.ProbeResult.failure("子进程拉不起来"));
        afterRestart.probeNow(created.id());
        assertTrue(afterRestart.supportsMcpHttp("antigravity"), "探测失败后应回落持久化声明");
    }

    private static <T> ObjectProvider<T> providerOf(T instance) {
        @SuppressWarnings("unchecked")
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(instance);
        when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }
}
