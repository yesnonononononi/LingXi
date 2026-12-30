package com.summit.lx.session;

import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.ddd.application.vo.PageResult;
import com.summit.lx.execution.application.service.ExecutionQueryService;
import com.summit.lx.session.application.port.SessionDraftStore;
import com.summit.lx.session.application.service.SessionAggregateService;
import com.summit.lx.session.application.service.SessionMessageQueryService;
import com.summit.lx.session.application.service.TurnViewService;
import com.summit.lx.session.application.service.impl.SessionServiceImpl;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.lx.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.turn.application.convert.ChatTurnConverter;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.workflow.application.chat.ExecutionContext;
import com.summit.lx.workflow.application.chat.RequestPreparer;
import com.summit.lx.workflow.application.chat.RequestPreparerTestSupport;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.ApplicationEventPublisher;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 会话列表分页必须把草稿会话排除在外。
 *
 * <p>判据只认 {@code session.draft_key} 非空：草稿是「点了新会话但还没发消息」的暂存位，
 * 每工作空间至多一条。让它常驻列表既占位又误导（用户会以为那是条历史记录）。
 * 首条消息受理时后端清 {@code draft_key}，会话自然出现在列表里。</p>
 *
 * <p>两个断言缺一不可：records 里没有草稿，**且** total 与 records 同谓词 ——
 * total 多算草稿会让最后一页凭空少一行，前端表现为「有下一页却拿不到」。</p>
 */
class SessionDraftListFilterTest {

    private static final String DEFAULT_NAME = "新会话";
    private static final String EXECUTION_ID = "910001";
    private static final long TURN_ID = 779L;

    @TempDir
    Path workspaceRoot;
    private String workspaceA;
    private String draftKeyA;
    private H2TestDatabase database;
    private SessionMapper sessionMapper;
    private SessionRepositoryImpl repository;
    private SessionServiceImpl sessions;
    private RequestPreparer preparer;

    @BeforeEach
    void setup() {
        workspaceA = createWorkspace("ws-a");
        draftKeyA = com.summit.lx.workspace.application.policy.WorkspaceDirResolver.draftKeyForDir(workspaceA);
        database = H2TestDatabase.create("SessionDraftListFilterTest");
        SqlSessionTemplate sqlSession = H2TestDatabase.sqlSession(database.sessionFactory(SessionMapper.class));
        sessionMapper = sqlSession.getMapper(SessionMapper.class);

        repository = new SessionRepositoryImpl(sessionMapper);
        SessionAggregateService aggregate = new SessionAggregateService(repository, null, null, null, null,
                mock(ApplicationEventPublisher.class));
        ExecutionQueryService executions = mock(ExecutionQueryService.class);
        when(executions.latestStatesBySession(any())).thenReturn(Map.of());
        sessions = new SessionServiceImpl(aggregate, repository,
                mock(SessionMessageQueryService.class), executions, mock(TeamService.class),
                RequestPreparerTestSupport.defaultAgentRepository(), mock(ChatTurnService.class),
                new ChatTurnConverter(), mock(TurnViewService.class),
                mock(com.summit.lx.session.application.service.SessionExternalAgentResolver.class));

        ChatTurnService turns = mock(ChatTurnService.class);
        when(turns.acceptTurn(anyLong(), anyLong(), any(), anyLong(), any(), any(), any())).thenReturn(TURN_ID);
        preparer = RequestPreparerTestSupport.builder()
                .sessionService(sessions)
                .sessionRepository(repository)
                .chatTurnService(turns)
                .sessionDraftStore(mock(SessionDraftStore.class))
                .build();
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    /** 宿主目录必须是后端视角的绝对路径且真实存在：写死的 /tmp 在 Windows 上不算绝对路径。 */
    private String createWorkspace(String name) {
        try {
            return Files.createDirectories(workspaceRoot.resolve(name)).toRealPath().toString();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    @Test
    @DisplayName("草稿会话不进列表，total 也不把它算进去")
    void draftSessionIsHiddenFromListAndTotal() {
        long promoted = sessions.ensureDraft(DEFAULT_NAME, workspaceA, null).getData().getId();
        repository.releaseDraftKey(promoted);
        long draft = sessions.ensureDraft(DEFAULT_NAME, workspaceA, null).getData().getId();
        assertEquals(draftKeyA, sessionMapper.selectById(draft).getDraftKey(), "后建的这条才是草稿");

        PageResult<SessionVO> page = sessions.list(1, 10, null).getData();

        assertEquals(1L, page.getTotal(), "草稿会话不能计入 total");
        assertEquals(List.of(String.valueOf(promoted)), idsOf(page), "列表里只能有转正的那条");
        assertFalse(idsOf(page).contains(String.valueOf(draft)), "草稿会话不能出现在列表里");
    }

    @Test
    @DisplayName("首条消息受理后草稿转正，会话出现在列表里")
    void promotedSessionShowsUpInList() {
        long draft = sessions.ensureDraft(DEFAULT_NAME, workspaceA, null).getData().getId();
        assertTrue(idsOf(sessions.list(1, 10, null).getData()).isEmpty(), "还没发消息时列表应为空");

        preparer.commitUserMessage(context(draft, "把这轮会话跑起来"));

        PageResult<SessionVO> page = sessions.list(1, 10, null).getData();
        assertEquals(1L, page.getTotal(), "转正后 total 要算上它");
        assertEquals(List.of(String.valueOf(draft)), idsOf(page), "转正后必须出现在列表里");
    }

    @Test
    @DisplayName("分页 total 与 records 同谓词：2 条正式 + 1 条草稿，pageSize=1 时两页各一条")
    void pageTotalMatchesFilteredRecords() {
        long first = sessions.ensureDraft(DEFAULT_NAME, workspaceA, null).getData().getId();
        repository.releaseDraftKey(first);
        long second = sessions.ensureDraft(DEFAULT_NAME, workspaceA, null).getData().getId();
        repository.releaseDraftKey(second);
        long draft = sessions.ensureDraft(DEFAULT_NAME, workspaceA, null).getData().getId();
        assertEquals(draftKeyA, sessionMapper.selectById(draft).getDraftKey(), "第三条仍是草稿");

        PageResult<SessionVO> pageOne = sessions.list(1, 1, null).getData();
        PageResult<SessionVO> pageTwo = sessions.list(2, 1, null).getData();

        assertEquals(2L, pageOne.getTotal(), "total 只统计非草稿会话");
        assertEquals(2L, pageTwo.getTotal(), "翻页不该改变 total");
        assertEquals(1, pageOne.getRecords().size());
        assertEquals(1, pageTwo.getRecords().size(), "第二页必须真有一条：total 多算会把它挤没");
        assertFalse(idsOf(pageOne).get(0).equals(idsOf(pageTwo).get(0)), "两页不能是同一行，offset 分页靠全序键");
    }

    /** 列表里的会话 id（转成字符串便于与雪花 id 直接比较）。 */
    private List<String> idsOf(PageResult<SessionVO> page) {
        return page.getRecords().stream().map(vo -> String.valueOf(vo.getId())).toList();
    }

    /** 组装一次受理所需的运行时上下文：只填 commitUserMessage 真正会读的字段。 */
    private RuntimeContext context(long sessionId, String userText) {
        return new RuntimeContext(
                ExecutionContext.root(sessionId, EXECUTION_ID, workspaceA, null, AgentPermissionMode.DEFAULT),
                new RuntimeContext.AgentSelection(null, null),
                RuntimeContext.SessionBinding.beforeAdmission(sessions.findById(sessionId).getData(), null),
                new RuntimeContext.RunProfile(null, false, AgentPermissionMode.DEFAULT, false),
                new RuntimeContext.ContextPayload(List.of(), UserMessageEntity.from(userText), null, List.of()));
    }
}
