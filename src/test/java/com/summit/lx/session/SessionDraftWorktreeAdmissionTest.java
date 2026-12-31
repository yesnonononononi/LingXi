package com.summit.lx.session;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.ContextSpec;
import com.summit.core.agent.Execution;
import com.summit.core.agent.ExecutionState;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.ExecutionControl;
import com.summit.lx.execution.application.service.ExecutionQueryService;
import com.summit.lx.git.application.port.CwdSessionPort;
import com.summit.lx.git.application.service.GitBranchService;
import com.summit.lx.git.application.service.GitRepositoryService;
import com.summit.lx.git.application.service.GitWorktreePaths;
import com.summit.lx.git.application.service.GitWorktreeService;
import com.summit.lx.git.infrastructure.process.GitCommand;
import com.summit.lx.git.infrastructure.process.GitCommandExecutor;
import com.summit.lx.workflow.infrastructure.harness.FrameworkHostProcessRunner;
import com.summit.lx.git.infrastructure.process.GitExecutableResolver;
import com.summit.lx.git.infrastructure.process.GitRepositoryLocator;
import com.summit.lx.session.application.port.SessionDraftStore;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.session.application.service.SessionAggregateService;
import com.summit.lx.session.application.service.SessionExternalAgentResolver;
import com.summit.lx.session.application.service.SessionMessageQueryService;
import com.summit.lx.session.application.service.TurnViewService;
import com.summit.lx.session.application.service.impl.SessionServiceImpl;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.lx.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.host.HostCommandResolver;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.shared.model.WorkspaceType;
import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.turn.application.convert.ChatTurnConverter;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.application.chat.AgentWorkflowOrchestrator;
import com.summit.lx.workflow.application.chat.ChatCommand;
import com.summit.lx.workflow.application.chat.DraftWorktreeInitializer;
import com.summit.lx.workflow.application.chat.ExecutionContext;
import com.summit.lx.workflow.application.chat.PreparedChatExecutor;
import com.summit.lx.workflow.application.chat.RequestPreparer;
import com.summit.lx.workflow.application.chat.RequestPreparerTestSupport;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import com.summit.lx.workflow.application.lifecycle.StartupFailureCloser;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.workspace.application.convert.WorkspaceConverter;
import com.summit.lx.workspace.application.policy.SandboxPolicyFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 草稿会话按项目目录唯一 + 首条命令在新工作树中启动（建树、迁 cwd、转正、回滚补偿）。
 *
 * <p><b>为什么要打真 git 与真库</b>：本链路的两个承诺都只在真实资源上成立 ——
 * 「工作树真的建出来了且会话 cwd 指向它」、「受理事务回滚时数据库原封不动且磁盘上的
 * 工作树（与新建分支）被清掉」。mock 掉 git 或事务，前者证明不了目录存在，后者证明不了补偿。</p>
 */
class SessionDraftWorktreeAdmissionTest {

    private static final String DEFAULT_NAME = "新会话";
    private static final String EXECUTION_ID = "900001";
    private static final long TURN_ID = 778L;
    private static final String NEW_BRANCH = "lx-worktree-feature";

    @TempDir
    Path tempRoot;

    private H2TestDatabase database;
    private GitCommandExecutor gitExecutor;
    private Path repository;
    private String projectDir;
    private String otherPhysicalDir;
    private SessionRepositoryImpl sessionRepository;
    private SessionServiceImpl sessions;
    private PreparedChatExecutor executor;
    private TransactionTemplate transaction;

    @BeforeEach
    void setup() {
        database = H2TestDatabase.create("SessionDraftWorktreeAdmissionTest");
        SqlSessionTemplate sqlSession = H2TestDatabase.sqlSession(database.sessionFactory(SessionMapper.class));
        SessionMapper sessionMapper = sqlSession.getMapper(SessionMapper.class);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(database));

        sessionRepository = new SessionRepositoryImpl(sessionMapper);
        SessionAggregateService aggregate = new SessionAggregateService(sessionRepository, null, null, null, null,
                mock(ApplicationEventPublisher.class));
        ExecutionQueryService executions = mock(ExecutionQueryService.class);
        when(executions.latestStatesBySession(any())).thenReturn(Map.of());
        sessions = new SessionServiceImpl(aggregate, sessionRepository,
                mock(SessionMessageQueryService.class), executions, mock(TeamService.class),
                RequestPreparerTestSupport.defaultAgentRepository(), mock(ChatTurnService.class),
                new ChatTurnConverter(), mock(TurnViewService.class), mock(SessionExternalAgentResolver.class));

        repository = createDirectory("demo-repo");
        projectDir = realPath(repository);
        otherPhysicalDir = realPath(createDirectory("another-checkout"));
        gitExecutor = newGitCommandExecutor();
        initializeGitRepository();

        ChatTurnService turns = mock(ChatTurnService.class);
        when(turns.acceptTurn(anyLong(), anyLong(), any(), anyLong(), any(), any(), any())).thenReturn(TURN_ID);
        RequestPreparer preparer = RequestPreparerTestSupport.builder()
                .sessionService(sessions)
                .sessionRepository(sessionRepository)
                .chatTurnService(turns)
                .sessionDraftStore(mock(SessionDraftStore.class))
                .build();
        executor = preparedExecutor(preparer, draftWorktreeInitializer());
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    @Test
    @DisplayName("同一项目目录下不同物理工作目录命中同一条草稿：草稿按项目目录唯一")
    void sameProjectDifferentPhysicalCwdHitsTheSameDraft() {
        long first = sessions.ensureDraft(DEFAULT_NAME, projectDir, projectDir, null).getData().getId();
        long second = sessions.ensureDraft(DEFAULT_NAME, otherPhysicalDir, projectDir, null).getData().getId();

        assertEquals(first, second, "同一项目的另一物理目录必须复用同一条草稿，不能再造一条空会话");
        assertEquals("1", database.queryString("select count(*) from session"), "库里只能有一条草稿");
        assertEquals(projectDir, database.queryString("select project_dir from session where id = " + first));
    }

    @Test
    @DisplayName("首条命令带工作树意图：建出工作树、cwd 迁到工作树、project_dir 不变、草稿转正")
    void firstCommandWithWorktreeIntentRelocatesCwdAndPromotesDraft() {
        long sessionId = sessions.ensureDraft(DEFAULT_NAME, projectDir, projectDir, null).getData().getId();

        RuntimeContext committed = transaction.execute(status -> executor.admit(
                context(sessionId, projectDir, new ChatCommand.WorktreeIntent(NEW_BRANCH, true)), "cmd-1"));

        String worktreePath = committed.executionContext().cwd();
        assertNotNull(worktreePath, "受理后的上下文必须带工作树目录");
        assertNotEquals(projectDir, worktreePath, "cwd 必须迁到新建的工作树，而不是留在原项目目录");
        assertTrue(Files.isDirectory(Path.of(worktreePath)), "工作树目录必须真的建在磁盘上: " + worktreePath);
        assertEquals(worktreePath, committed.session().getCwd(), "会话绑定视图同步指向工作树");
        assertEquals(worktreePath, committed.workspace().workDir(), "工作区规格同步指向工作树");

        assertEquals(worktreePath, database.queryString("select cwd from session where id = " + sessionId),
                "库里记录的物理目录必须是工作树路径");
        assertEquals(projectDir, database.queryString("select project_dir from session where id = " + sessionId),
                "逻辑归属项目目录不随迁移变化，否则侧栏项目分组与工作区级联清理会丢历史");
        assertEquals("0", database.queryString(
                        "select count(*) from session where id = " + sessionId + " and draft_key is not null"),
                "首条消息受理即转正，草稿键必须清空");
        assertEquals(TURN_ID, committed.turnId(), "受理必须产出轮次");
    }

    @Test
    @DisplayName("受理事务回滚：草稿原封不动，刚建的工作树与新建分支被补偿清理")
    void rollbackCleansUpCreatedWorktreeAndBranch() {
        long sessionId = sessions.ensureDraft(DEFAULT_NAME, projectDir, projectDir, null).getData().getId();

        assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(status -> {
            RuntimeContext relocated = draftWorktreeInitializer().relocate(
                    context(sessionId, projectDir, new ChatCommand.WorktreeIntent(NEW_BRANCH, true)));
            assertTrue(Files.isDirectory(Path.of(relocated.executionContext().cwd())), "建树发生在事务内部");
            // 受理链后面的任何一步失败（模型校验、执行登记）都要把整轮连工作树一起收掉。
            throw new IllegalStateException("模拟受理失败");
        }));

        assertEquals(projectDir, database.queryString("select cwd from session where id = " + sessionId),
                "事务回滚后 cwd 必须回到原项目目录");
        assertEquals("1", database.queryString(
                        "select count(*) from session where id = " + sessionId + " and draft_key is not null"),
                "事务回滚后仍是待发草稿");
        assertEquals(1, worktreeCount(), "回滚后磁盘上不得留下本次新建的工作树");
        assertEquals("", branchListing(NEW_BRANCH), "回滚后本次新建的空分支也要删掉");
    }

    @Test
    @DisplayName("已转正会话带工作树意图：明确拒绝且不建工作树")
    void promotedSessionWithWorktreeIntentIsRejectedWithoutCreatingWorktree() {
        long sessionId = sessions.ensureDraft(DEFAULT_NAME, projectDir, projectDir, null).getData().getId();
        sessionRepository.promoteDraft(sessionId, "已经聊过的会话");

        assertThrows(ClientException.class,
                () -> transaction.executeWithoutResult(status -> executor.admit(
                        context(sessionId, projectDir, new ChatCommand.WorktreeIntent(NEW_BRANCH, true)), "cmd-2")));

        assertEquals(1, worktreeCount(), "被拒的请求不得留下工作树");
        assertEquals("", branchListing(NEW_BRANCH), "被拒的请求不得留下分支");
        assertEquals(projectDir, database.queryString("select cwd from session where id = " + sessionId),
                "被拒的请求不得改会话的 cwd");
    }

    /** 建一个独立工作树根目录的设置提供方：工作树落点在临时目录里，绝不碰用户主目录。 */
    private SettingsProvider settingsProvider() {
        SettingsProvider provider = mock(SettingsProvider.class);
        SettingsView view = SettingsView.builder()
                .teamSize(1)
                .workspaceType(WorkspaceType.LOCAL)
                .gitWorktreePath(tempRoot.resolve("worktrees").toString())
                .build();
        when(provider.current()).thenReturn(Optional.of(view));
        return provider;
    }

    /** 真 git 命令执行器：可执行文件取本机 git，与生产同一条启动路径。 */
    private GitCommandExecutor newGitCommandExecutor() {
        Path executable = HostCommandResolver.ofProcess().resolve("git")
                .orElseThrow(() -> new IllegalStateException("本机没有可用的 git，无法验证工作树链路"));
        GitExecutableResolver resolver = mock(GitExecutableResolver.class);
        when(resolver.resolve()).thenReturn(new GitExecutableResolver.ResolvedGit(executable, List.of()));
        return new GitCommandExecutor(resolver, new FrameworkHostProcessRunner());
    }

    /** 仓库要有一次提交才有 HEAD，否则 {@code worktree add -b} 无处分支。 */
    private void initializeGitRepository() {
        gitExecutor.executeOrThrow(GitCommand.local(repository, "init"));
        gitExecutor.executeOrThrow(GitCommand.local(repository,
                "-c", "user.email=test@example.com", "-c", "user.name=tester", "-c", "commit.gpgsign=false",
                "commit", "--allow-empty", "-m", "init"));
    }

    private DraftWorktreeInitializer draftWorktreeInitializer() {
        SettingsProvider provider = settingsProvider();
        GitRepositoryLocator locator = new GitRepositoryLocator(gitExecutor);
        return new DraftWorktreeInitializer(sessionRepository,
                new GitWorktreeService(gitExecutor, locator, new GitWorktreePaths(provider), mock(CwdSessionPort.class)),
                new GitBranchService(gitExecutor, locator, mock(GitRepositoryService.class)),
                new WorkspaceConverter(provider, mock(SandboxPolicyFactory.class)));
    }

    /** 受理器按生产构造装配，工作树初始化器通过承诺好的 ObjectProvider 注入。 */
    private PreparedChatExecutor preparedExecutor(RequestPreparer preparer, DraftWorktreeInitializer initializer) {
        AgentWorkflowOrchestrator orchestrator = mock(AgentWorkflowOrchestrator.class);
        ExecutionControl control = mock(ExecutionControl.class);
        when(orchestrator.createExecution(any(RuntimeContext.class))).thenReturn(Execution.builder()
                .id(EXECUTION_ID)
                .agentRequest(AgentRequest.builder().executionId(EXECUTION_ID)
                        .contextSpec(ContextSpec.builder().context(List.of(UserMessageEntity.from("你好"))).build())
                        .build())
                .executionState(ExecutionState.CREATED)
                .messages(List.of())
                .build());
        PreparedChatExecutor prepared = new PreparedChatExecutor(orchestrator, preparer,
                mock(ModelContextService.class),
                mock(SessionExecutionRegistry.class), control, new StartupFailureCloser(control));
        ReflectionTestUtils.setField(prepared, "draftWorktrees",
                new StaticListableBeanFactory(Map.of("draftWorktrees", initializer))
                        .getBeanProvider(DraftWorktreeInitializer.class));
        return prepared;
    }

    /** 组装一次受理所需的上下文：只填受理链真正会读的字段。 */
    private RuntimeContext context(long sessionId, String cwd, ChatCommand.WorktreeIntent intent) {
        SessionVO session = sessions.findById(sessionId).getData();
        return new RuntimeContext(
                ExecutionContext.root(sessionId, EXECUTION_ID, cwd, null, AgentPermissionMode.FULL_ACCESS),
                new RuntimeContext.AgentSelection(null, null),
                RuntimeContext.SessionBinding.beforeAdmission(session, null),
                new RuntimeContext.RunProfile(
                        new RuntimeContext.RunProfile.ModelBinding(null, false),
                        new RuntimeContext.RunProfile.IntentProfile(AgentPermissionMode.FULL_ACCESS, false, intent),
                        RuntimeContext.RunProfile.ScheduleBinding.interactive()),
                new RuntimeContext.ContextPayload(List.of(), UserMessageEntity.from("在新工作树里开始"), null, List.of()));
    }

    private Path createDirectory(String name) {
        try {
            return Files.createDirectories(tempRoot.resolve(name));
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static String realPath(Path path) {
        try {
            return path.toRealPath().toString();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** 仓库当前登记的工作树条数（主工作树恒占一条）。 */
    private int worktreeCount() {
        return (int) gitExecutor.executeOrThrow(
                        GitCommand.local(repository, "worktree", "list", "--porcelain")).lines()
                .filter(line -> line.startsWith("worktree "))
                .count();
    }

    private String branchListing(String branch) {
        return gitExecutor.executeOrThrow(GitCommand.local(repository, "branch", "--list", branch)).trim();
    }
}
