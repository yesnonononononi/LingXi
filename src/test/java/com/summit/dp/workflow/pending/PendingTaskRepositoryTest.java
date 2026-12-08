package com.summit.dp.workflow.pending;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.shared.persistence.MyBatisTypeHandlers;
import com.summit.dp.shared.support.H2TestDatabase;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.chat.ExecutionContext;
import com.summit.dp.workflow.application.chat.PreparedChatExecutor;
import com.summit.dp.workflow.application.chat.RuntimeContext;
import com.summit.dp.workflow.application.chat.RuntimeContextTestSupport;
import com.summit.dp.session.domain.model.MessageAttachment;
import com.summit.dp.workflow.application.pending.PendingTaskAdmission;
import com.summit.dp.workflow.domain.pending.model.PendingTask;
import com.summit.dp.workflow.domain.pending.model.PendingTaskStatus;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.dp.workflow.infrastructure.persistence.mapper.PendingTaskMapper;
import com.summit.dp.workflow.infrastructure.persistence.repository.PendingTaskRepositoryImpl;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * pending_task 的真实库往返，以及**删行必须和新轮次落库同一事务**这条赌注。
 *
 * <p>用真实 H2 文件库而不是内存替身：本任务要验的恰好是 CLOB 落盘形态、雪花 id 的排序、
 * 以及事务边界 —— 内存替身在这三点上都只会给自己发合格证。</p>
 */
class PendingTaskRepositoryTest {

    private static final long SESSION = 700L;
    private static final String EXECUTION_ID = "2107000000000000001";

    private H2TestDatabase database;
    private PendingTaskRepositoryImpl repository;
    private TransactionTemplate transaction;
    private long nextTaskId;

    @BeforeEach
    void setup() throws Exception {
        database = H2TestDatabase.create("PendingTaskRepositoryTest");
        MybatisConfiguration configuration = new MybatisConfiguration();
        MyBatisTypeHandlers.registerAll(configuration);
        configuration.setMapUnderscoreToCamelCase(false);
        configuration.addMapper(PendingTaskMapper.class);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(configuration);
        SqlSessionFactory sessionFactory = factory.getObject();
        PendingTaskMapper mapper = H2TestDatabase.sqlSession(sessionFactory).getMapper(PendingTaskMapper.class);
        repository = new PendingTaskRepositoryImpl(mapper, new ObjectMapper());
        transaction = new TransactionTemplate(new DataSourceTransactionManager(database));
        nextTaskId = 2107000000000000100L;
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    private long saveTask(String input, List<MessageAttachment> attachments) {
        long taskId = nextTaskId++;
        repository.save(PendingTask.enqueue(taskId, SESSION, input, attachments,
                7L, 9L, 3L, SubmitMode.PLAN, null, Instant.now()));
        return taskId;
    }

    private long savePending() {
        return saveTask("排队里的一句话", List.of());
    }

    private static RuntimeContext context() {
        ExecutionContext executionContext = ExecutionContext.root(SESSION, EXECUTION_ID,
                null, 7L, AgentPermissionMode.FULL_ACCESS);
        return RuntimeContextTestSupport.beforeAdmission(executionContext, null, null,
                SessionVO.builder().id(SESSION).build(), List.of(), null, null,
                AgentPermissionMode.FULL_ACCESS, SubmitMode.AUTO, null);
    }

    @Test
    void roundTripKeepsLongInputAndAttachments() {
        String longInput = "长".repeat(5000);
        List<MessageAttachment> attachments = List.of(
                new MessageAttachment("a1b2c3d4e5f607189999000011112222", "x.png", "png",
                        "image", "image/png", 3, null));
        long taskId = saveTask(longInput, attachments);

        PendingTask loaded = repository.findById(taskId).orElseThrow();

        assertEquals(longInput, loaded.getInput(), "输入列必须是 CLOB，不能被 4000 字符截断");
        assertEquals(1, loaded.getAttachments().size());
        assertEquals("a1b2c3d4e5f607189999000011112222", loaded.getAttachments().getFirst().id());
        assertEquals("image/png", loaded.getAttachments().getFirst().mime());
        assertEquals(7L, loaded.getModelId(), "恢复时配置不能丢，否则重启后接力会换模型");
        assertEquals(9L, loaded.getAgentId());
        assertEquals(3L, loaded.getWorkspaceId());
        assertEquals(SubmitMode.PLAN, loaded.getMode());
        assertEquals(PendingTaskStatus.PENDING, loaded.getStatus());
    }

    /**
     * 编辑能真的把配置改掉，**包括把模型/执行体清回「不指定」**。
     *
     * <p>这条必须走真库：`updateById` 的空值策略是「非 null 才写」，用它实现编辑时
     * 「清空模型」永远落不了库，而内存替身整对象替换，根本察觉不到 —— 那正是假绿现场。</p>
     */
    @Test
    void updateEditableWritesClearedModelAndAgentAsNull() {
        long taskId = saveTask("待编辑", List.of());
        PendingTask task = repository.findById(taskId).orElseThrow();

        Instant now = Instant.now();
        task.changeMode(SubmitMode.ASK, now);
        task.changeModel(null, now);
        task.changeAgent(11L, now);
        repository.updateEditable(task);

        PendingTask reloaded = repository.findById(taskId).orElseThrow();
        assertEquals(SubmitMode.ASK, reloaded.getMode(), "发送意图必须真的被写回");
        assertNull(reloaded.getModelId(), "清回「不指定」必须落成 NULL，不能被非 null 策略跳过");
        assertEquals(11L, reloaded.getAgentId());
        assertEquals("待编辑", reloaded.getInput(), "整笔覆盖不能把正文弄丢");
    }

    @Test
    void updateEditableRejectsMissingRow() {
        PendingTask ghost = PendingTask.enqueue(2107000000000000999L, SESSION, "不存在的行",
                List.of(), 7L, 9L, 3L, SubmitMode.AUTO, null, Instant.now());
        assertThrows(RuntimeException.class, () -> repository.updateEditable(ghost));
    }

    /**
     * 派发只认队头：队头不可派发就整队停摆，绝不向后跳。
     *
     * <p>跳过队头有两种坏结果：用户排的顺序被打乱（第 2 条先于第 1 条发出），
     * 或者「暂停」形同虚设 —— 队头停着等用户确认，后面的消息却自己发了出去。</p>
     */
    @Test
    void dispatchingStopsAtTheQueueHeadInsteadOfSkippingIt() {
        long first = savePending();
        long second = savePending();
        Optional<PendingTask> head = repository.findDispatchableHead(SESSION);
        assertTrue(head.isPresent());
        assertEquals(first, head.orElseThrow().getId(), "派发按 id 升序，不能靠时间戳分先后");

        PendingTask waiting = repository.findById(first).orElseThrow();
        waiting.markAwaitingConfirm(Instant.now());
        repository.updateById(waiting);

        assertTrue(repository.findDispatchableHead(SESSION).isEmpty(),
                "队头待确认时整队停摆：不能把第二条顶上来");

        PendingTask pausedHead = repository.findById(first).orElseThrow();
        pausedHead.fail("上一条消息执行失败", Instant.now());
        repository.updateById(pausedHead);

        assertTrue(repository.findDispatchableHead(SESSION).isEmpty(),
                "队头失败暂停同样挡住整队，后面的消息必须出现在失败那条之后");
        assertEquals(second, repository.findBySession(SESSION).getLast().getId());
    }

    @Test
    void markLegacyAwaitingConfirmOnlyTouchesPendingRows() {
        long pending = savePending();
        long paused = saveTask("失败过的一条", List.of());
        PendingTask pausedTask = repository.findById(paused).orElseThrow();
        pausedTask.fail("模型调用失败", Instant.now());
        repository.updateById(pausedTask);

        int changed = repository.markLegacyAwaitingConfirm();

        assertEquals(1, changed, "只刷 PENDING：已经停在别处的行不该被再改一次");
        assertEquals(PendingTaskStatus.AWAITING_CONFIRM, repository.findById(pending).orElseThrow().getStatus());
        assertEquals(PendingTaskStatus.PAUSED, repository.findById(paused).orElseThrow().getStatus());
    }

    /**
     * 删行必须在受理事务里。
     *
     * <p>判据不是「删得快」，而是**外层事务回滚时行必须回来**：撤成两个事务后只有两种结局，
     * 用户输入凭空消失，或者同一句话跑两轮 —— 两种都不能接受。</p>
     */
    @Test
    void deletesTheRowInsideTheAdmissionTransaction() {
        long taskId = savePending();
        PreparedChatExecutor chatExecutor = mock(PreparedChatExecutor.class);
        RuntimeContext context = context();
        when(chatExecutor.admit(context)).thenReturn(context.withTurnId(11L));
        PendingTaskAdmission admission = new PendingTaskAdmission(chatExecutor, repository,
                new SessionExecutionRegistry(), new PendingTaskTestSupport.RecordingEvents());

        transaction.execute(status -> {
            admission.admit(context, taskId);
            assertTrue(repository.findById(taskId).isEmpty(), "受理事务内删行必须当场生效");
            status.setRollbackOnly();
            return null;
        });

        assertTrue(repository.findById(taskId).isPresent(),
                "回滚后行必须回来：删行若跑到受理事务之外，这里就永久补不回来了");
    }

    /**
     * 重排必须真的改派发顺序，并且**不能被后续的普通更新还原**。
     *
     * <p>后半句是这次改动的关键赌注：{@code updateById} 会把整份 PO 回写一遍，
     * 顺序列若跟着写，「暂停 / 继续 / 失败」任意一次落库都会把顺序按 id 还原回去 ——
     * 用户看到的是「刚拖完就自己跳回原位」，而且只有真库能验出来。</p>
     */
    @Test
    void reorderChangesDispatchOrderAndSurvivesOrdinaryUpdates() {
        long first = savePending();
        long second = savePending();
        long third = savePending();

        repository.renumber(SESSION, List.of(third, first, second));

        List<Long> reordered = repository.findBySession(SESSION).stream().map(PendingTask::getId).toList();
        assertEquals(List.of(third, first, second), reordered, "快照顺序必须跟着重排走");
        assertEquals(third, repository.findDispatchableHead(SESSION).orElseThrow().getId(),
                "派发只认队头，队头必须换成重排后的第一条");

        PendingTask head = repository.findById(third).orElseThrow();
        head.fail("模型调用失败", Instant.now());
        repository.updateById(head);

        assertEquals(List.of(third, first, second),
                repository.findBySession(SESSION).stream().map(PendingTask::getId).toList(),
                "普通更新不能把顺序按 id 还原：顺序列必须排除在 updateById 之外");
    }
}
