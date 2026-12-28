package com.summit.lx.session;

import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.ToolMessageEntity;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.session.application.service.ActiveLoopContextRegistry;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.session.application.service.SessionAggregateService;
import com.summit.lx.session.application.service.SessionService;
import com.summit.lx.session.application.service.impl.SideChatServiceImpl;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.model.SessionSource;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.vo.SessionVO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 侧栏会话创建：身份继承正确、根归属独立、上下文按配对完备性继承。
 *
 * <p>三个字段被钉死：{@code root_session_id = 0}（独立根才能与来源会话并行）、
 * {@code source = SIDE}（不进主列表）、{@code side_source_session_id}（删除级联的唯一依据）。</p>
 */
class SideChatServiceTest {

    private final SessionAggregateService sessionAggregateService = mock(SessionAggregateService.class);
    private final SessionService sessionService = mock(SessionService.class);
    private final ModelContextService modelContextService = mock(ModelContextService.class);
    private final ActiveLoopContextRegistry activeContexts = mock(ActiveLoopContextRegistry.class);

    private final SideChatServiceImpl service = new SideChatServiceImpl(
            sessionAggregateService, sessionService, modelContextService, activeContexts);

    private static Session sourceSession(long id, SessionSource source, long rootSessionId) {
        return Session.builder().id(id).name("主会话").source(source).rootSessionId(rootSessionId)
                .cwd("/project").agentId(41L).teamId(51L).build();
    }

    private Session captureSaved() {
        ArgumentCaptor<Session> captor = ArgumentCaptor.forClass(Session.class);
        verify(sessionAggregateService).save(captor.capture());
        return captor.getValue();
    }

    private void stubCreateResult() {
        when(sessionService.findById(anyLong())).thenReturn(Result.success(SessionVO.builder().build()));
    }

    @Test
    void sideSessionIsAnIndependentRootThatInheritsIdentityAndWorkspace() {
        when(sessionAggregateService.requireOwned(11L)).thenReturn(sourceSession(11L, SessionSource.USER, 0L));
        when(modelContextService.find(11L)).thenReturn(Optional.empty());
        stubCreateResult();

        service.create(11L);

        Session saved = captureSaved();
        assertEquals(Session.ROOT_SESSION_ID, saved.getRootSessionId(), "侧栏必须是独立根，否则会被当成子代理会话");
        assertEquals(SessionSource.SIDE, saved.getSource());
        assertEquals(11L, saved.getSideSourceSessionId());
        assertEquals("/project", saved.getCwd());
        assertEquals(41L, saved.getAgentId());
        assertEquals(51L, saved.getTeamId());
        assertNull(saved.getDraftKey(), "侧栏不是草稿：它是正式会话，重启后要还在");
        assertFalse(saved.isNameAuto(), "侧栏名固定为「来源名 · 旁路(HH:mm:ss)」，不参与首条消息改名");
        assertTrue(saved.getName().matches("主会话 · 旁路\\(\\d{2}:\\d{2}:\\d{2}\\)"),
                "名字必须是「来源名 · 旁路(创建时刻)」: " + saved.getName());
    }

    @Test
    void longSourceNameIsTrimmedButTheSideSuffixStaysWhole() {
        String longName = "我要做一个可以远程下达指令并能看到过程的长会话名".repeat(3);
        Session source = Session.builder().id(13L).name(longName).source(SessionSource.USER)
                .rootSessionId(0L).cwd("/project").build();
        when(sessionAggregateService.requireOwned(13L)).thenReturn(source);
        when(modelContextService.find(13L)).thenReturn(Optional.empty());
        stubCreateResult();

        service.create(13L);

        String name = captureSaved().getName();
        // 超上限时优先截源名：时刻后缀是区分多条侧栏的唯一依据，切掉就退化成同名。
        assertTrue(name.matches("\\S* · 旁路\\(\\d{2}:\\d{2}:\\d{2}\\)"), "后缀必须完整: " + name);
        assertEquals(Session.MAX_SESSION_NAME_LENGTH, name.codePointCount(0, name.length()),
                "总长必须卡在会话名上限内: " + name);
        assertTrue(longName.startsWith(name.substring(0, name.indexOf(" · 旁路"))), "留下的必须是源名前缀: " + name);
    }

    @Test
    void sourceSubSessionCanOpenSideChatButTheSideSessionStaysRoot() {
        when(sessionAggregateService.requireOwned(12L)).thenReturn(sourceSession(12L, SessionSource.USER, 11L));
        when(modelContextService.find(12L)).thenReturn(Optional.empty());
        stubCreateResult();

        service.create(12L);

        Session saved = captureSaved();
        assertEquals(Session.ROOT_SESSION_ID, saved.getRootSessionId(), "挂在子会话上只是内容来源，不引入父子语义");
        assertEquals(12L, saved.getSideSourceSessionId());
    }

    @Test
    void completeContextIsInheritedAsIs() {
        List<Message> context = List.of(
                AiMessageEntity.builder().text("先看看").build(),
                AiMessageEntity.builder().text("调工具")
                        .toolCalls(List.of(new ToolCallRequest("call_1", "grep", 0, "{}"))).build(),
                ToolMessageEntity.builder().id("call_1").name("grep").toolOutput("ok").build());
        when(sessionAggregateService.requireOwned(11L)).thenReturn(sourceSession(11L, SessionSource.USER, 0L));
        when(modelContextService.find(11L)).thenReturn(Optional.of(context));
        stubCreateResult();

        service.create(11L);

        ArgumentCaptor<List<Message>> captor = ArgumentCaptor.forClass(List.class);
        verify(modelContextService).replace(anyLong(), captor.capture());
        assertEquals(context, captor.getValue(), "配对齐全就必须整份原样继承");
    }

    @Test
    void runningSourceIsInheritedFromItsLatestLiveRound() {
        List<Message> live = List.of(
                AiMessageEntity.builder().text("第 7 轮的工具工作").build(),
                AiMessageEntity.builder().text("调工具")
                        .toolCalls(List.of(new ToolCallRequest("call_1", "grep", 0, "{}"))).build(),
                ToolMessageEntity.builder().id("call_1").name("grep").toolOutput("ok").build());
        when(sessionAggregateService.requireOwned(11L)).thenReturn(sourceSession(11L, SessionSource.USER, 0L));
        when(activeContexts.find(11L))
                .thenReturn(Optional.of(new ActiveLoopContextRegistry.Snapshot("9001", 7, live)));
        stubCreateResult();

        service.create(11L);

        ArgumentCaptor<List<Message>> captor = ArgumentCaptor.forClass(List.class);
        verify(modelContextService).replace(anyLong(), captor.capture());
        assertEquals(live, captor.getValue(), "来源正在跑时必须继承它最新的轮末上下文，而不是上一轮");
        verify(modelContextService, never()).find(11L);
    }

    @Test
    void liveInheritanceCarriesTheRoundSoThePanelCanExplainTheBaseline() {
        List<Message> live = List.of(
                AiMessageEntity.builder().text("第 7 轮的工具工作").build(),
                AiMessageEntity.builder().text("调工具")
                        .toolCalls(List.of(new ToolCallRequest("call_1", "grep", 0, "{}"))).build(),
                ToolMessageEntity.builder().id("call_1").name("grep").toolOutput("ok").build());
        when(sessionAggregateService.requireOwned(11L)).thenReturn(sourceSession(11L, SessionSource.USER, 0L));
        when(activeContexts.find(11L))
                .thenReturn(Optional.of(new ActiveLoopContextRegistry.Snapshot("9001", 7, live)));
        stubCreateResult();

        assertEquals(7, service.create(11L).getData().inheritRound(),
                "活跃来源的继承必须带回轮次，界面才能说明「这份背景是第几轮的」");
    }

    @Test
    void committedInheritanceCarriesNoRound() {
        when(sessionAggregateService.requireOwned(11L)).thenReturn(sourceSession(11L, SessionSource.USER, 0L));
        when(modelContextService.find(11L)).thenReturn(Optional.of(
                List.of(AiMessageEntity.builder().text("上一轮收尾的样子").build())));
        stubCreateResult();

        assertNull(service.create(11L).getData().inheritRound(),
                "已提交上下文没有「进行中第几轮」可言，不能给轮次提示");
    }

    @Test
    void liveSnapshotIsStillJudgedByPairingCompleteness() {
        List<Message> live = List.of(
                AiMessageEntity.builder().text("先看看").build(),
                AiMessageEntity.builder().text("工具还在跑")
                        .toolCalls(List.of(new ToolCallRequest("call_1", "grep", 0, "{}"))).build());
        when(sessionAggregateService.requireOwned(11L)).thenReturn(sourceSession(11L, SessionSource.USER, 0L));
        when(activeContexts.find(11L))
                .thenReturn(Optional.of(new ActiveLoopContextRegistry.Snapshot("9001", 7, live)));
        stubCreateResult();

        service.create(11L);

        ArgumentCaptor<List<Message>> captor = ArgumentCaptor.forClass(List.class);
        verify(modelContextService).replace(anyLong(), captor.capture());
        assertEquals(1, captor.getValue().size(), "活跃快照与已提交上下文走同一份配对判据");
    }

    @Test
    void unpairedTailIsTrimmedBeforeInheritance() {
        List<Message> context = List.of(
                AiMessageEntity.builder().text("先看看").build(),
                AiMessageEntity.builder().text("调工具")
                        .toolCalls(List.of(new ToolCallRequest("call_1", "grep", 0, "{}"))).build());
        when(sessionAggregateService.requireOwned(11L)).thenReturn(sourceSession(11L, SessionSource.USER, 0L));
        when(modelContextService.find(11L)).thenReturn(Optional.of(context));
        stubCreateResult();

        service.create(11L);

        ArgumentCaptor<List<Message>> captor = ArgumentCaptor.forClass(List.class);
        verify(modelContextService).replace(anyLong(), captor.capture());
        assertEquals(1, captor.getValue().size(), "残缺的那条 AI 消息及其之后都要丢掉");
    }

    @Test
    void fullyTrimmedContextMeansStartingFromScratchNotFailing() {
        List<Message> context = List.of(
                AiMessageEntity.builder().text("调工具")
                        .toolCalls(List.of(new ToolCallRequest("call_1", "grep", 0, "{}"))).build());
        when(sessionAggregateService.requireOwned(11L)).thenReturn(sourceSession(11L, SessionSource.USER, 0L));
        when(modelContextService.find(11L)).thenReturn(Optional.of(context));
        stubCreateResult();

        service.create(11L);

        verify(modelContextService, never()).replace(anyLong(), any());
        verify(sessionAggregateService).save(any(Session.class));
    }

    @Test
    void sideChatOfSideChatIsRejectedWithoutWritingAnything() {
        when(sessionAggregateService.requireOwned(13L)).thenReturn(sourceSession(13L, SessionSource.SIDE, 0L));

        assertThrows(ClientException.class, () -> service.create(13L));

        verify(sessionAggregateService, never()).save(any(Session.class));
        verify(modelContextService, never()).replace(anyLong(), any());
    }

    @Test
    void contextIsDiscardedWhenTheSessionRowFailsToSave() {
        when(sessionAggregateService.requireOwned(11L)).thenReturn(sourceSession(11L, SessionSource.USER, 0L));
        when(modelContextService.find(11L)).thenReturn(Optional.of(
                List.of(AiMessageEntity.builder().text("先看看").build())));
        when(sessionAggregateService.save(any(Session.class))).thenThrow(new IllegalStateException("写库失败"));

        assertThrows(IllegalStateException.class, () -> service.create(11L));

        // 会话行没落成，写进去的上下文正文就没有读者 —— 必须当场清掉，否则留下孤儿文件。
        verify(modelContextService).deleteBySessionIds(any());
        verify(sessionService, never()).findById(eq(11L));
    }

    @Test
    void externalSourceUsesNativeForkWithoutTouchingLocalModelContext() {
        com.summit.lx.session.application.service.SessionExternalAgentResolver resolver =
                mock(com.summit.lx.session.application.service.SessionExternalAgentResolver.class);
        com.summit.lx.acp.application.port.AcpClient acpClient =
                mock(com.summit.lx.acp.application.port.AcpClient.class);
        com.summit.lx.acp.domain.AcpRemoteSessionRepository remoteSessions =
                mock(com.summit.lx.acp.domain.AcpRemoteSessionRepository.class);
        com.summit.lx.acp.domain.AcpPeer peer = com.summit.lx.acp.domain.AcpPeer.builder()
                .peerKey("codex").name("Codex").command("npx").build();

        SideChatServiceImpl externalService = new SideChatServiceImpl(
                sessionAggregateService, sessionService, modelContextService, activeContexts);
        externalService.configureExternalFork(resolver, acpClient, remoteSessions);

        Session source = sourceSession(11L, SessionSource.USER, 0L);
        when(sessionAggregateService.requireOwned(11L)).thenReturn(source);
        when(resolver.resolveExternalPeer(source)).thenReturn(Optional.of(peer));
        when(acpClient.forkSession(any())).thenReturn(
                new com.summit.lx.acp.application.port.AcpClient.ForkOutcome("remote-side-1", "/project"));
        stubCreateResult();

        externalService.create(11L);

        verify(acpClient).forkSession(argThat(cmd -> cmd.sourceSessionId() == 11L
                && "codex".equals(cmd.peer().getPeerKey())));
        verify(modelContextService, never()).replace(anyLong(), any());
        verify(sessionAggregateService).save(any(Session.class));
    }

    @Test
    void nullSourceSessionIdIsRejected() {
        assertThrows(ClientException.class, () -> service.create(null));
    }
}
