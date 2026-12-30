package com.summit.lx.workspace;

import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.execution.infrastructure.persistence.mapper.ExecutionMapper;
import com.summit.lx.execution.infrastructure.persistence.po.ExecutionPO;
import com.summit.lx.execution.infrastructure.repository.ExecutionRepositoryImpl;
import com.summit.lx.session.application.service.SessionAggregateService;
import com.summit.lx.session.application.service.SessionDataPurger;
import com.summit.lx.session.application.service.SessionNodeDeletion;
import com.summit.lx.session.domain.repo.MessageRepository;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.lx.session.infrastructure.persistence.po.SessionPO;
import com.summit.lx.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.lx.session.infrastructure.purge.CwdSessionPurger;
import com.summit.lx.session.infrastructure.purge.WorkspaceSessionPurgeAdapter;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.turn.domain.repo.ChatTurnRepository;
import com.summit.lx.workflow.infrastructure.lifecycle.RunningExecutionGuard;
import com.summit.lx.workspace.application.convert.WorkspaceConverter;
import com.summit.lx.workspace.application.policy.WorkspaceDirResolver;
import com.summit.lx.workspace.application.service.impl.WorkspaceServiceImpl;
import com.summit.lx.workspace.domain.model.Workspace;
import com.summit.lx.workspace.infrastructure.repository.WorkspaceRepositoryImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.ApplicationEventPublisher;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * 删除工作空间时级联删除其下会话题的集成验证（真 H2 文件库 + 真仓储）。
 *
 * <p>会话的清理口径直接复用 {@link SessionAggregateService#deleteById}：整树解析 → 执行闸门 →
 * 一个会话一个短事务删。因此这里只把「会话附属数据」的清除器（{@link SessionDataPurger}）换成
 * mock —— 本用例要证的是「工作空间删除会带走整棵会话树」，不是附属数据清单。</p>
 */
class WorkspaceCascadeDeleteTest {

    private H2TestDatabase database;
    private Path workspaceJson;
    private Path workspaceJsonDir;

    private SessionMapper sessionMapper;
    private ExecutionMapper executionMapper;
    private SessionRepositoryImpl sessionRepository;
    private WorkspaceRepositoryImpl workspaceRepository;
    private WorkspaceServiceImpl workspaceService;

    @BeforeEach
    void setUp() throws IOException {
        database = H2TestDatabase.create("WorkspaceCascadeDeleteTest");
        SqlSessionTemplate sql = H2TestDatabase.sqlSession(
                database.sessionFactory(SessionMapper.class, ExecutionMapper.class));
        sessionMapper = sql.getMapper(SessionMapper.class);
        executionMapper = sql.getMapper(ExecutionMapper.class);
        sessionRepository = new SessionRepositoryImpl(sessionMapper);

        RunningExecutionGuard guard = new RunningExecutionGuard(new ExecutionRepositoryImpl(executionMapper));
        SessionNodeDeletion nodeDeletion = new SessionNodeDeletion(sessionRepository, mock(SessionDataPurger.class));
        SessionAggregateService aggregate = new SessionAggregateService(sessionRepository,
                mock(MessageRepository.class), mock(ChatTurnRepository.class), guard, nodeDeletion,
                mock(ApplicationEventPublisher.class));
        WorkspaceSessionPurgeAdapter purgePort =
                new WorkspaceSessionPurgeAdapter(new CwdSessionPurger(sessionRepository, guard, aggregate));

        workspaceJsonDir = Files.createTempDirectory("lingxi-ws-cascade-");
        workspaceJson = workspaceJsonDir.resolve("workspaces.json");
        workspaceRepository = new WorkspaceRepositoryImpl(workspaceJson.toString());
        workspaceService = new WorkspaceServiceImpl(workspaceRepository, mock(WorkspaceConverter.class), purgePort);
    }

    @AfterEach
    void tearDown() throws IOException {
        if (database != null) {
            database.shutdown();
        }
        if (workspaceJsonDir != null && Files.exists(workspaceJsonDir)) {
            try (Stream<Path> paths = Files.walk(workspaceJsonDir)) {
                paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ignored) {
                        // 临时目录清理失败不影响用例结论。
                    }
                });
            }
        }
    }

    @Test
    @DisplayName("删工作空间带走其下整棵会话树（根会话 + 子会话），别的工作空间不受影响")
    void deletionCascadesToEverySessionOfTheWorkspace() {
        Long workspaceId = createWorkspace("主项目");
        Long otherWorkspaceId = createWorkspace("另一个项目");
        String cwd = cwdFor("主项目");
        String otherCwd = cwdFor("另一个项目");
        long rootA = 1001L;
        long childOfA = 1002L;
        long rootB = 1003L;
        long otherRoot = 1004L;
        insertRootSession(rootA, cwd);
        insertChildSession(childOfA, rootA);
        insertRootSession(rootB, cwd);
        insertRootSession(otherRoot, otherCwd);

        workspaceService.del(workspaceId);

        assertTrue(workspaceRepository.findById(workspaceId).isEmpty(), "工作空间应已删除");
        assertNull(sessionMapper.selectById(rootA), "工作空间下的根会话应被级联删除");
        assertNull(sessionMapper.selectById(childOfA), "子会话随根会话的整棵树一起删除");
        assertNull(sessionMapper.selectById(rootB), "工作空间下第二个根会话也应被删除");
        assertTrue(sessionRepository.findRootSessionsByCwd(cwd).isEmpty(),
                "该工作空间下不应再有任何根会话");
        // 别的工作空间与它的会话必须原样保留：级联边界只到本工作空间。
        assertTrue(workspaceRepository.findById(otherWorkspaceId).isPresent(), "另一个工作空间必须保留");
        assertEquals(otherRoot, sessionMapper.selectById(otherRoot).getId(), "别的工作空间下的会话必须保留");
    }

    @Test
    @DisplayName("工作空间下没有会话时也能正常删除")
    void deletionOfEmptyWorkspaceStillWorks() {
        Long workspaceId = createWorkspace("空项目");

        workspaceService.del(workspaceId);

        assertTrue(workspaceRepository.findById(workspaceId).isEmpty(), "工作空间应已删除");
    }

    @Test
    @DisplayName("会话仍在执行时整个工作空间删除请求失败，且工作空间与会话一行都不动")
    void deletionIsRejectedWhenAnySessionIsStillRunning() {
        Long workspaceId = createWorkspace("运行中项目");
        long rootId = 2001L;
        insertRootSession(rootId, cwdFor("运行中项目"));
        insertExecution(9001L, rootId, ExecutionStatusCodes.RUNNING);

        ClientException error = assertThrows(ClientException.class, () -> workspaceService.del(workspaceId));

        assertTrue(error.getMessage().contains("执行中"), "拒绝文案要说清原因: " + error.getMessage());
        assertTrue(workspaceRepository.findById(workspaceId).isPresent(), "拒绝后工作空间必须还在");
        assertEquals(rootId, sessionMapper.selectById(rootId).getId(), "拒绝后会话必须还在");
    }

    @Test
    @DisplayName("挂起待审批的会话同样拦住工作空间删除（不允许静默丢掉未走完的执行）")
    void deletionIsRejectedWhenAnySessionIsSuspended() {
        Long workspaceId = createWorkspace("待审批项目");
        long rootId = 3001L;
        insertRootSession(rootId, cwdFor("待审批项目"));
        insertExecution(9002L, rootId, ExecutionStatusCodes.SUSPENDED);

        assertThrows(ClientException.class, () -> workspaceService.del(workspaceId));

        assertTrue(workspaceRepository.findById(workspaceId).isPresent(), "拒绝后工作空间必须还在");
        assertEquals(rootId, sessionMapper.selectById(rootId).getId(), "拒绝后会话必须还在");
    }

    private Long createWorkspace(String name) {
        Long id = workspaceRepository.saveAndReturnId(new Workspace(null, name, cwdFor(name)));
        assertTrue(id != null && id > 0, "工作空间应已登记");
        return id;
    }

    /** 会话与工作空间落库的 cwd 都是规范化后的路径（写入口统一走 normalizeString）。 */
    private static String cwdFor(String name) {
        return WorkspaceDirResolver.normalizeString("D:/tmp/" + name);
    }

    private void insertRootSession(long id, String cwd) {
        sessionMapper.insert(SessionPO.builder().id(id).name("会话" + id)
                .cwd(cwd).rootSessionId(SessionPO.ROOT_SESSION_ID).build());
    }

    private void insertChildSession(long id, long rootId) {
        // 子会话的 cwd 为 null：归属由根会话表达，删工作空间时不能靠 cwd 找它。
        sessionMapper.insert(SessionPO.builder().id(id).name("子会话" + id)
                .cwd(null).rootSessionId(rootId).build());
    }

    private void insertExecution(long id, long sessionId, int status) {
        ExecutionPO row = new ExecutionPO();
        row.setId(id);
        row.setSessionId(sessionId);
        row.setStatus(status);
        executionMapper.insert(row);
    }
}
