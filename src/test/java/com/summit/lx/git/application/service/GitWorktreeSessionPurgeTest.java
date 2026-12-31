package com.summit.lx.git.application.service;

import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.execution.infrastructure.persistence.mapper.ExecutionMapper;
import com.summit.lx.execution.infrastructure.persistence.po.ExecutionPO;
import com.summit.lx.execution.infrastructure.repository.ExecutionRepositoryImpl;
import com.summit.lx.git.application.command.GitWorktreeRemoveCommand;
import com.summit.lx.git.application.command.GitWorktreeSessionsQuery;
import com.summit.lx.git.application.vo.GitWorktreeSessionsVO;
import com.summit.lx.git.infrastructure.process.GitCommand;
import com.summit.lx.git.infrastructure.process.GitCommandExecutor;
import com.summit.lx.workflow.infrastructure.harness.FrameworkHostProcessRunner;
import com.summit.lx.git.infrastructure.process.GitExecutableResolver;
import com.summit.lx.git.infrastructure.process.GitRepositoryLocator;
import com.summit.lx.session.application.port.SessionExecutionGuard;
import com.summit.lx.session.application.service.SessionAggregateService;
import com.summit.lx.session.application.service.SessionDataPurger;
import com.summit.lx.session.application.service.SessionNodeDeletion;
import com.summit.lx.session.domain.model.SessionSource;
import com.summit.lx.session.domain.repo.MessageRepository;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.lx.session.infrastructure.persistence.po.SessionPO;
import com.summit.lx.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.lx.session.infrastructure.purge.CwdSessionPurger;
import com.summit.lx.session.infrastructure.purge.GitCwdSessionAdapter;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.host.HostCommandResolver;
import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.turn.domain.repo.ChatTurnRepository;
import com.summit.lx.workflow.infrastructure.lifecycle.RunningExecutionGuard;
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
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 移除工作树时联动会话清理的集成验证（真 git 进程 + 真 H2 文件库 + 真仓储）。
 *
 * <p>钉死四个不能让步的事实：① 连带删除以「工作树真的被移除了」为前提 —— 移除被 git 拒绝时，
 * 会话一行都不能少；② 用户同意连带删除时，绑在该工作树上的会话确实随工作树一起消失，
 * 别处的会话不受影响；③ 闸门在动 git 之前就拦（目录已没了才拦，用户无处可退）；
 * ④ 锁定的工作树只能被强制移除，且强制一并把锁越过。</p>
 */
class GitWorktreeSessionPurgeTest {

    private H2TestDatabase database;
    private SessionMapper sessionMapper;
    private ExecutionMapper executionMapper;
    private GitCommandExecutor gitExecutor;
    private GitWorktreeService service;
    private Path root;
    private Path repo;

    @BeforeEach
    void setUp() throws IOException {
        database = H2TestDatabase.create("GitWorktreeSessionPurgeTest");
        SqlSessionTemplate sql = H2TestDatabase.sqlSession(
                database.sessionFactory(SessionMapper.class, ExecutionMapper.class));
        sessionMapper = sql.getMapper(SessionMapper.class);
        executionMapper = sql.getMapper(ExecutionMapper.class);
        SessionRepositoryImpl sessionRepository = new SessionRepositoryImpl(sessionMapper);

        SessionExecutionGuard guard = new RunningExecutionGuard(
                new ExecutionRepositoryImpl(executionMapper));
        SessionAggregateService aggregate = new SessionAggregateService(sessionRepository,
                mock(MessageRepository.class), mock(ChatTurnRepository.class), guard,
                new SessionNodeDeletion(sessionRepository, mock(SessionDataPurger.class)),
                mock(ApplicationEventPublisher.class));

        gitExecutor = newGitCommandExecutor();
        root = Files.createTempDirectory("lingxi-worktree-purge-");
        repo = Files.createDirectory(root.resolve("repo"));
        gitExecutor.executeOrThrow(GitCommand.local(repo, "init"));
        gitExecutor.executeOrThrow(GitCommand.local(repo,
                "-c", "user.email=test@example.com", "-c", "user.name=tester", "-c", "commit.gpgsign=false",
                "commit", "--allow-empty", "-m", "init"));

        service = new GitWorktreeService(gitExecutor, new GitRepositoryLocator(gitExecutor),
                mock(GitWorktreePaths.class),
                new GitCwdSessionAdapter(new CwdSessionPurger(sessionRepository, guard, aggregate)));
    }

    @AfterEach
    void tearDown() throws IOException {
        if (database != null) {
            database.shutdown();
        }
        if (root != null && Files.exists(root)) {
            try (Stream<Path> paths = Files.walk(root)) {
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
    @DisplayName("连带删除：工作树移除成功后，绑在该工作树上的会话一并清掉，别处会话不受影响")
    void removalWithDeleteSessionsPurgesBoundSessions() {
        String worktreePath = addWorktree("feat-purge");
        long boundId = insertRootSession(4001L, worktreePath);
        long otherId = insertRootSession(4002L, repo.toString());

        service.remove(new GitWorktreeRemoveCommand(repo.toString(), worktreePath, false, true));

        assertFalse(worktreePaths().contains(worktreePath), "工作树应已移除");
        assertNull(sessionMapper.selectById(boundId), "绑在该工作树上的会话应随工作树一起删除");
        assertNotNull(sessionMapper.selectById(otherId), "仓库根目录下的会话不受影响");
    }

    @Test
    @DisplayName("不连带删除：用户选择保留会话时，工作树走了会话原样留下")
    void removalKeepingSessionsLeavesThemUntouched() {
        String worktreePath = addWorktree("feat-keep");
        long boundId = insertRootSession(4051L, worktreePath);

        service.remove(new GitWorktreeRemoveCommand(repo.toString(), worktreePath, false, false));

        assertFalse(worktreePaths().contains(worktreePath), "工作树应已移除");
        assertNotNull(sessionMapper.selectById(boundId), "用户选了保留，会话就不能删");
    }

    @Test
    @DisplayName("移除被 git 拒绝时会话一行都不动（先移除工作树，再清会话）")
    void failedRemovalLeavesSessionsUntouched() throws IOException {
        String worktreePath = addWorktree("feat-dirty");
        long boundId = insertRootSession(4101L, worktreePath);
        Files.writeString(Path.of(worktreePath).resolve("dirty.txt"), "uncommitted");

        assertThrows(ClientException.class,
                () -> service.remove(new GitWorktreeRemoveCommand(repo.toString(), worktreePath, false, true)));

        assertNotNull(sessionMapper.selectById(boundId), "工作树没删成，会话必须原样保留");
        assertTrue(worktreePaths().contains(worktreePath), "工作树应还在");
    }

    @Test
    @DisplayName("挂起待审批的会话在动 git 之前就拦住：工作树原处不动，用户处理完执行还能重试")
    void pendingExecutionRejectsBeforeTheWorktreeIsTouched() {
        String worktreePath = addWorktree("feat-pending");
        long boundId = insertRootSession(4151L, worktreePath);
        insertExecution(4152L, boundId, ExecutionStatusCodes.SUSPENDED);

        ClientException error = assertThrows(ClientException.class,
                () -> service.remove(new GitWorktreeRemoveCommand(repo.toString(), worktreePath, true, true)));

        assertTrue(error.getMessage().contains("执行未结束"), "拒绝文案要说清原因: " + error.getMessage());
        assertTrue(worktreePaths().contains(worktreePath), "拒绝时工作树必须还在，否则用户无处可退");
        assertNotNull(sessionMapper.selectById(boundId), "拒绝时会话一行不动");
    }

    @Test
    @DisplayName("被锁定的工作树：不强制时拒绝，强制时连移除加清会话一起做完")
    void lockedWorktreeNeedsForceAndForceRemovesIt() {
        String worktreePath = addWorktree("feat-locked");
        long boundId = insertRootSession(4251L, worktreePath);
        gitExecutor.executeOrThrow(GitCommand.local(repo, "worktree", "lock", worktreePath));

        assertThrows(ClientException.class,
                () -> service.remove(new GitWorktreeRemoveCommand(repo.toString(), worktreePath, false, true)));
        assertNotNull(sessionMapper.selectById(boundId), "被拒时连带的会话也不能动");

        service.remove(new GitWorktreeRemoveCommand(repo.toString(), worktreePath, true, true));

        assertFalse(worktreePaths().contains(worktreePath), "强制移除后工作树应已移除");
        assertNull(sessionMapper.selectById(boundId), "强行移除成功后会话随工作树一起清掉");
    }

    @Test
    @DisplayName("扫描受影响会话：只认登记在册的工作树，侧栏会话不单列，返回会话名供确认弹窗指名道姓")
    void scanListsBoundSessionsAndRejectsForeignPaths() {
        String worktreePath = addWorktree("feat-scan");
        insertRootSession(4201L, worktreePath);
        // 侧栏会话 root_session_id 同样是 0 且继承来源 cwd：它是依附关系，随来源树带走，不能当成一条独立会话。
        sessionMapper.insert(SessionPO.builder().id(4202L).name("会话4201 · 旁路(10:00:00)")
                .cwd(realPath(Path.of(worktreePath))).rootSessionId(SessionPO.ROOT_SESSION_ID)
                .source(SessionSource.SIDE.name()).sideSourceSessionId(4201L).build());

        GitWorktreeSessionsVO affected = service.affectedSessions(
                new GitWorktreeSessionsQuery(repo.toString(), worktreePath));

        assertEquals(List.of("会话4201"),
                affected.items().stream().map(GitWorktreeSessionsVO.SessionRef::title).toList(),
                "侧栏会话依附来源会话，不能在弹窗里当成独立会话列出来");
        assertEquals("4201", affected.items().get(0).id(), "会话 id 按字符串下发，避免雪花 id 丢精度");
        assertThrows(ClientException.class, () -> service.affectedSessions(
                new GitWorktreeSessionsQuery(repo.toString(), repo.resolve("nowhere").toString())),
                "不在册的目录不能换来一份会话清单");
        assertThrows(ClientException.class, () -> service.affectedSessions(
                new GitWorktreeSessionsQuery(repo.toString(), repo.toString())),
                "主工作树不可移除，它的会话清单也不给");
    }

    /** 真 git 命令执行器：可执行文件取本机 git，与生产同一条启动路径。 */
    private GitCommandExecutor newGitCommandExecutor() {
        Path executable = HostCommandResolver.ofProcess().resolve("git")
                .orElseThrow(() -> new IllegalStateException("本机没有可用的 git，无法验证工作树链路"));
        GitExecutableResolver resolver = mock(GitExecutableResolver.class);
        when(resolver.resolve()).thenReturn(new GitExecutableResolver.ResolvedGit(executable, List.of()));
        return new GitCommandExecutor(resolver, new FrameworkHostProcessRunner());
    }

    /** 用真 git 建一个工作树，返回它的真实路径（会话落库的 cwd 也是这个形态）。 */
    private String addWorktree(String branch) {
        Path path = root.resolve("wt-" + branch);
        gitExecutor.executeOrThrow(GitCommand.local(repo, "worktree", "add", "-b", branch, path.toString()));
        return realPath(path);
    }

    private long insertRootSession(long id, String cwd) {
        sessionMapper.insert(SessionPO.builder().id(id).name("会话" + id)
                .cwd(realPath(Path.of(cwd))).rootSessionId(SessionPO.ROOT_SESSION_ID).build());
        return id;
    }

    private void insertExecution(long id, long sessionId, int status) {
        ExecutionPO row = new ExecutionPO();
        row.setId(id);
        row.setSessionId(sessionId);
        row.setStatus(status);
        executionMapper.insert(row);
    }

    private List<String> worktreePaths() {
        return service.list(repo.toString()).items().stream()
                .map(item -> realPath(Path.of(item.path())))
                .toList();
    }

    /** 落库与比较都用真实路径：父目录是联接点或大小写不同时，字面路径与 git 回报的不一致。 */
    private static String realPath(Path path) {
        try {
            return path.toRealPath().toString();
        } catch (IOException missing) {
            return path.toAbsolutePath().normalize().toString();
        }
    }
}
