package com.summit.lx.execution;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.summit.lx.execution.application.service.ExecutionCheckpointService;
import com.summit.lx.execution.domain.model.Execution;
import com.summit.lx.execution.infrastructure.persistence.mapper.ExecutionMapper;
import com.summit.lx.execution.infrastructure.persistence.po.ExecutionPO;
import com.summit.lx.execution.infrastructure.repository.ExecutionRepositoryImpl;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.persistence.MyBatisTypeHandlers;
import com.summit.lx.shared.support.H2TestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** 真实持久化守住迁移后的回滚、挂起代际、终态与版本竞争。 */
class ExecutionCheckpointMigrationTest {
    private H2TestDatabase database;
    private ExecutionMapper mapper;
    private ExecutionRepositoryImpl repository;
    private ExecutionCheckpointService checkpoints;
    private TransactionTemplate transactions;

    @BeforeEach
    void setup() throws Exception {
        database = H2TestDatabase.create("ExecutionCheckpointMigrationTest");
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);

        MyBatisTypeHandlers.registerAll(configuration);
        configuration.addMapper(ExecutionMapper.class);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(configuration);
        mapper = H2TestDatabase.sqlSession(factory.getObject()).getMapper(ExecutionMapper.class);
        repository = new ExecutionRepositoryImpl(mapper);
        checkpoints = new ExecutionCheckpointService(repository, mock(ApplicationEventPublisher.class));
        transactions = new TransactionTemplate(new DataSourceTransactionManager(database));
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    @Test
    void repeatedSuspendedWritesPreserveGenerationAndOwnership() {
        Instant createdAt = Instant.parse("2026-10-01T00:00:00Z");
        save(305L, 405L, ExecutionStatusCodes.CREATED, "created", createdAt, null, null);
        save(305L, 999L, ExecutionStatusCodes.RUNNING, "running", null, createdAt, null);
        save(305L, 999L, ExecutionStatusCodes.SUSPENDED, "suspended", null, null, null);
        save(305L, 999L, ExecutionStatusCodes.SUSPENDED, "decision", null, null, null);
        ExecutionPO row = mapper.selectById(305L);
        assertEquals(1L, row.getResumeGeneration());
        assertEquals(4L, row.getVersion());
        assertEquals(405L, row.getSessionId());
        assertEquals(createdAt, row.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant());
        assertEquals(createdAt, row.getStartedAt().atZone(ZoneId.systemDefault()).toInstant());
        save(305L, null, ExecutionStatusCodes.RUNNING, "resumed", null, null, null);
        save(305L, null, ExecutionStatusCodes.SUSPENDED, "next", null, null, null);
        assertEquals(2L, mapper.selectById(305L).getResumeGeneration());
    }

    @Test
    void rollbackRemovesCheckpointAndDoesNotConsumeGeneration() {
        transactions.executeWithoutResult(status -> {
            save(305L, 405L, ExecutionStatusCodes.CREATED, "created", null, null, null);
            save(305L, null, ExecutionStatusCodes.SUSPENDED, "suspended", null, null, null);
            status.setRollbackOnly();
        });
        assertNull(mapper.selectById(305L));
        save(305L, 405L, ExecutionStatusCodes.CREATED, "retry", null, null, null);
        assertEquals(0L, mapper.selectById(305L).getResumeGeneration());
    }

    @Test
    void terminalCheckpointCannotBeReopened() {
        save(305L, 405L, ExecutionStatusCodes.CREATED, "created", null, null, null);
        save(305L, null, ExecutionStatusCodes.FAILED, "failed", null, null, Instant.now());
        assertThrows(IllegalStateException.class, () -> save(305L, null,
                ExecutionStatusCodes.SUSPENDED, "stale", null, null, null));
        assertEquals("failed", mapper.selectById(305L).getSnapshotFile());
        assertEquals(2L, mapper.selectById(305L).getVersion());
    }

    @Test
    void concurrentUpdatesAllowOnlyOneVersionToCommit() throws Exception {
        save(305L, 405L, ExecutionStatusCodes.CREATED, "created", null, null, null);
        Execution first = repository.findCheckpointSummary(305L).orElseThrow(ClientException::new);
        Execution second = repository.findCheckpointSummary(305L).orElseThrow(ClientException::new);
        first.changeCheckpoint(ExecutionStatusCodes.SUSPENDED, "first", null, null);
        second.changeCheckpoint(ExecutionStatusCodes.SUSPENDED, "second", null, null);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
            Future<Boolean> firstResult = workers.submit(() -> updateAfterSignal(first, start));
            Future<Boolean> secondResult = workers.submit(() -> updateAfterSignal(second, start));
            start.countDown();
            assertNotEquals(firstResult.get(5, TimeUnit.SECONDS), secondResult.get(5, TimeUnit.SECONDS));
        }
        assertEquals(2L, mapper.selectById(305L).getVersion());
        assertEquals(1L, mapper.selectById(305L).getResumeGeneration());
    }

    private boolean updateAfterSignal(Execution execution, CountDownLatch start) throws InterruptedException {
        if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("并发测试启动超时");
        try {
            repository.updateById(execution);
            return true;
        } catch (ClientException conflict) {
            return false;
        }
    }

    /** 检查点写入的用例口径：一次写入的全部字段都在调用点写明，不做隐式默认。 */
    private void save(long executionId, Long sessionId, int status, String snapshotFile,
                      Instant createdAt, Instant startedAt, Instant completedAt) {
        checkpoints.save(new ExecutionCheckpointService.CheckpointWrite(executionId, sessionId, status,
                snapshotFile, createdAt, startedAt, completedAt));
    }
}
