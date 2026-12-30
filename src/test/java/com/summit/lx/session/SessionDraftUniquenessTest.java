package com.summit.lx.session;

import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.lx.execution.application.service.ExecutionQueryService;
import com.summit.lx.session.application.port.SessionDraftStore;
import com.summit.lx.session.application.service.SessionAggregateService;
import com.summit.lx.session.application.service.SessionMessageQueryService;
import com.summit.lx.session.application.service.TurnViewService;
import com.summit.lx.session.application.service.impl.SessionServiceImpl;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.lx.session.infrastructure.persistence.po.SessionPO;
import com.summit.lx.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.lx.shared.support.H2TestDatabase;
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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 空会话预建（草稿会话）的**唯一性**回归：同一工作目录（cwd）永远只有一条草稿。
 *
 * <p>守护的是唯一索引 {@code uk_session_draft(session.draft_key)} 与「未选工作目录用
 * {@code 'cwd:none'} 哨兵」这两条实现前提。它们一旦退化，用户每点一次「新会话」就多一条空会话行，
 * 而这种缺陷在单线程手工点几下时看不出来 —— 必须并发打。</p>
 *
 * <p>每个场景都断言库侧事实（行数 / {@code draft_key} 取值）与接口事实（返回的 id），
 * 因为「接口幂等」与「库里只有一行」是两件可以各自坏掉的事。</p>
 */
class SessionDraftUniquenessTest {

    /** 未选工作目录的哨兵键：必须真的是一个值，不能靠 NULL 去重。 */
    private static final String DRAFT_KEY_NONE = com.summit.lx.workspace.application.policy.WorkspaceDirResolver.draftKeyForDir(null);
    private static final String DEFAULT_NAME = "新会话";
    private static final String EXECUTION_ID = "900001";
    private static final long TURN_ID = 778L;
    /** 并发打点：5 个请求同时点「新会话」。 */
    private static final int CONCURRENCY = 5;

    @TempDir
    Path workspaceRoot;
    private String workspaceA;
    private String workspaceB;
    private String draftKeyA;
    private String draftKeyB;
    private H2TestDatabase database;
    private SqlSessionTemplate sqlSession;
    private SessionMapper sessionMapper;
    private SessionServiceImpl sessions;
    private RequestPreparer preparer;

    @BeforeEach
    void setup() {
        workspaceA = createWorkspace("ws-21");
        workspaceB = createWorkspace("ws-22");
        draftKeyA = com.summit.lx.workspace.application.policy.WorkspaceDirResolver.draftKeyForDir(workspaceA);
        draftKeyB = com.summit.lx.workspace.application.policy.WorkspaceDirResolver.draftKeyForDir(workspaceB);
        database = H2TestDatabase.create("SessionDraftUniquenessTest");
        sqlSession = H2TestDatabase.sqlSession(database.sessionFactory(SessionMapper.class));
        sessionMapper = sqlSession.getMapper(SessionMapper.class);

        SessionRepositoryImpl repository = new SessionRepositoryImpl(sessionMapper);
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

    /**
     * 并发 5 次：库里只能有 1 行，且 5 次调用拿到同一个 id。
     *
     * <p>唯一索引缺席时这里会变成 5 行 5 个 id；没有「撞键后重查」的兜底时则会抛
     * {@code DuplicateKeyException} 给用户。</p>
     */
    @Test
    @DisplayName("同一 cwd 并发 5 次 ensureDraft：库里 1 行、5 次同一 id")
    void concurrentEnsureDraftYieldsExactlyOneRow() throws Exception {
        List<Long> ids = ensureDraftConcurrently(workspaceA);

        assertEquals(CONCURRENCY, ids.size(), "每次调用都必须拿到一个会话 id");
        assertEquals(1, new HashSet<>(ids).size(),
                "5 次并发必须返回同一个会话 id，实际拿到 " + ids);
        assertEquals("1", countByDraftKey(draftKeyA), "库里只能有 1 条草稿会话");
        assertEquals("1", database.queryString("select count(*) from session"),
                "除这条草稿外不该有别的会话行");
    }

    /**
     * 未选工作目录（{@code cwd = null}）走 {@code 'cwd:none'} 哨兵。
     *
     * <p><b>这条最要紧</b>：若实现把 NULL 当键写进 {@code draft_key}，唯一索引对多行 NULL 不冲突，
     * 并发下会安静地建出 5 条 —— 用户看到侧栏里多出 5 个「新会话」。</p>
     */
    @Test
    @DisplayName("cwd 为 null 走 'cwd:none' 哨兵：同样只有 1 行")
    void nullWorkspaceUsesSentinelKeySoOnlyOneRowExists() throws Exception {
        List<Long> ids = ensureDraftConcurrently(null);

        assertEquals(1, new HashSet<>(ids).size(), "未选工作目录也必须只返回同一个会话 id，实际 " + ids);
        assertEquals("1", countByDraftKey(DRAFT_KEY_NONE), "哨兵键 'cwd:none' 只能对应 1 行");
        assertEquals("0", countByDraftKey(null), "草稿键绝不能落成 NULL（NULL 不受唯一索引约束）");
    }

    /**
     * 首条消息转正后，同一 cwd 再点「新会话」必须拿到**新的**一条。
     *
     * <p>这是「草稿键让位」真正的验收标准：只断言 {@code draft_key IS NULL} 还不够，
     * 因为「键没清」的表现恰恰是「再点新会话又拿回那条已经聊过的会话」。</p>
     */
    @Test
    @DisplayName("首条消息转正后同一 cwd 再 ensureDraft 得到新的一条")
    void ensureDraftAfterPromotionCreatesANewRow() {
        long first = sessions.ensureDraft(DEFAULT_NAME, workspaceA, null).getData().getId();
        assertEquals(draftKeyA, sessionMapper.selectById(first).getDraftKey(), "预建的会话必须是草稿");

        preparer.commitUserMessage(context(first, "帮我把这个模块的草稿键清掉"));

        SessionPO promoted = sessionMapper.selectById(first);
        assertNull(promoted.getDraftKey(), "首条消息落库后草稿键必须清空");
        assertEquals("0", countByDraftKey(draftKeyA), "转正后库里不该再有占着该键的草稿行");

        long second = sessions.ensureDraft(DEFAULT_NAME, workspaceA, null).getData().getId();
        assertNotEquals(first, second, "同一 cwd 的新会话必须是另一条会话");
        assertEquals(draftKeyA, sessionMapper.selectById(second).getDraftKey(), "新的那条才是草稿");
        assertEquals("1", countByDraftKey(draftKeyA), "同一时刻只能有一条草稿占着这个键");
        assertEquals("2", database.queryString("select count(*) from session"), "转正的那条要留着");
    }

    /** 两个工作目录各有一条独立草稿，互相不会串。 */
    @Test
    @DisplayName("两个不同 cwd 各自有自己的草稿，互不影响")
    void differentWorkspacesKeepIndependentDrafts() {
        long draftA = sessions.ensureDraft(DEFAULT_NAME, workspaceA, null).getData().getId();
        long draftB = sessions.ensureDraft(DEFAULT_NAME, workspaceB, null).getData().getId();

        assertNotEquals(draftA, draftB, "不同工作目录必须是两条会话");
        assertEquals(draftKeyA, sessionMapper.selectById(draftA).getDraftKey());
        assertEquals(draftKeyB, sessionMapper.selectById(draftB).getDraftKey());
        assertEquals(workspaceA, sessionMapper.selectById(draftA).getCwd());
        assertEquals(workspaceB, sessionMapper.selectById(draftB).getCwd());

        // 再取一次仍然各归各：A 的幂等不能把 B 的草稿抢走。
        assertEquals(draftA, sessions.ensureDraft(DEFAULT_NAME, workspaceA, null).getData().getId());
        assertEquals(draftB, sessions.ensureDraft(DEFAULT_NAME, workspaceB, null).getData().getId());
        assertEquals("2", database.queryString("select count(*) from session"));
    }

    /**
     * 并发打点：所有线程在栅栏处一起放行，再各自调用 {@code ensureDraft}。
     *
     * @param cwd 目标工作目录；null 表示未选
     * @return 每次调用返回的会话 id（顺序无关）
     */
    private List<Long> ensureDraftConcurrently(String cwd) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(CONCURRENCY);
        ExecutorService pool = Executors.newFixedThreadPool(CONCURRENCY);
        try {
            List<Callable<Long>> tasks = new ArrayList<>();
            for (int index = 0; index < CONCURRENCY; index++) {
                tasks.add(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return sessions.ensureDraft(DEFAULT_NAME, cwd, null).getData().getId();
                });
            }
            List<Long> ids = new ArrayList<>();
            for (Future<Long> future : pool.invokeAll(tasks)) {
                ids.add(future.get(30, TimeUnit.SECONDS));
            }
            return ids;
        } finally {
            pool.shutdownNow();
        }
    }

    /** 按草稿键统计行数；{@code IS NULL} 与等值查询分开写，避免把哨兵键和 NULL 混为一谈。 */
    private String countByDraftKey(String draftKey) {
        if (draftKey == null) {
            return database.queryString("select count(*) from session where draft_key is null");
        }
        return database.queryString("select count(*) from session where draft_key = '" + draftKey + "'");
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
