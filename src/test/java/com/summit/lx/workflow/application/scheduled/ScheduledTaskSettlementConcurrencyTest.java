package com.summit.lx.workflow.application.scheduled;

import com.summit.lx.shared.event.ScheduledTaskNotificationEvent;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.workflow.domain.scheduled.model.FixedIntervalSchedule;
import com.summit.lx.workflow.domain.scheduled.model.ScheduledTask;
import com.summit.lx.workflow.domain.scheduled.model.ScheduledTaskStatus;
import com.summit.lx.workflow.domain.scheduled.repo.ScheduledTaskRepository;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 结算与并发修改的竞争语义。
 *
 * <p>守一件事：<b>结算不能覆盖同一窗口里用户提交的暂停</b>。结算是「读快照 → 算新态 → 写全行」三段，
 * 旧实现直接 {@code updateById}，只要用户在 RUNNING 期间点了暂停并且先提交，结算就会把
 * 快照里的 ACTIVE 连同 nextRunAt 一起写回去 —— 暂停白点、任务继续跑。</p>
 */
class ScheduledTaskSettlementConcurrencyTest {

    private static final long TASK_ID = 1001L;
    private static final long EXECUTION_ID = 9001L;
    private static final long SESSION_ID = 8001L;
    private static final Instant STARTED_AT = Instant.parse("2026-11-27T10:00:00Z");
    private static final Instant FINISHED_AT = Instant.parse("2026-11-27T10:02:30Z");

    private final InMemoryScheduledTaskRepository repository = new InMemoryScheduledTaskRepository();
    private final List<ScheduledTaskNotificationEvent> events = new ArrayList<>();
    private final ScheduledTaskSettlementService service = new ScheduledTaskSettlementService(
            repository,
            new ScheduledTaskExecutionTracker(),
            new CapturingEventPublisher(events),
            com.summit.lx.workflow.domain.scheduled.CronTriggerTestSupport.SPRING);

    @Test
    void pauseCommittedDuringSettlementWindowIsNotOverwritten() {
        repository.stored = runningTask();
        // 第一次条件写时，用户暂停已经先提交：状态在库里已变成 PAUSED。
        repository.injectPauseBeforeNextWrite();

        service.settleSuccess(TASK_ID, EXECUTION_ID, FINISHED_AT);

        assertEquals(ScheduledTaskStatus.PAUSED, repository.stored.getStatus());
        assertNull(repository.stored.getNextRunAt());
        assertEquals(1, repository.stored.getSuccessCount());
        assertEquals(2, repository.writeAttempts, "第一次冲突后必须重读重算，而不是放弃");
    }

    @Test
    void settlementConvergesToActiveWhenNoConcurrentWriteHappens() {
        repository.stored = runningTask();

        service.settleSuccess(TASK_ID, EXECUTION_ID, FINISHED_AT);

        assertEquals(ScheduledTaskStatus.ACTIVE, repository.stored.getStatus());
        assertEquals(FINISHED_AT.plusMillis(600_000L), repository.stored.getNextRunAt());
        assertEquals(1, repository.writeAttempts);
        assertEquals(1, events.size());
        assertEquals("SUCCEEDED", events.get(0).phase());
        assertEquals(SESSION_ID, events.get(0).sessionId());
    }

    @Test
    void repeatedConflictsGiveUpWithoutClobberingTheRow() {
        repository.stored = runningTask();
        repository.rejectEveryWrite();

        service.settleSuccess(TASK_ID, EXECUTION_ID, FINISHED_AT);

        assertEquals(ScheduledTaskStatus.ACTIVE, repository.stored.getStatus());
        assertEquals(EXECUTION_ID, repository.stored.getCurrentExecutionId());
        assertEquals(3, repository.writeAttempts);
        assertEquals(List.of(), events, "没有写回就不该对外宣称已结算");
    }

    @Test
    void staleExecutionIdNeverTouchesTheRow() {
        repository.stored = runningTask();

        service.settleSuccess(TASK_ID, 777L, FINISHED_AT);

        assertEquals(0, repository.writeAttempts);
        assertEquals(ScheduledTaskStatus.ACTIVE, repository.stored.getStatus());
    }

    @Test
    void crashRecoveryAlsoRespectsConcurrentPause() {
        repository.stored = runningTask();
        repository.injectPauseBeforeNextWrite();

        service.recoverCrash(TASK_ID, FINISHED_AT);

        assertEquals(ScheduledTaskStatus.PAUSED, repository.stored.getStatus());
        assertNull(repository.stored.getNextRunAt());
    }

    private static ScheduledTask runningTask() {
        return ScheduledTask.builder()
                .id(TASK_ID)
                .title("巡检")
                .inputText("检查日报")
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW)
                .schedule(new FixedIntervalSchedule(600_000L))
                .retryIntervalPercent(10)
                .successCount(0)
                .maxConsecutiveRetries(2)
                .consecutiveRetryCount(0)
                .status(ScheduledTaskStatus.ACTIVE)
                .currentExecutionId(EXECUTION_ID)
                .currentSessionId(SESSION_ID)
                .nextRunAt(STARTED_AT)
                .lastStartedAt(STARTED_AT)
                .createdAt(STARTED_AT)
                .updatedAt(STARTED_AT)
                .build();
    }

    /**
     * 只实现结算路径用到的读写：「暂停先提交」用 {@link #injectPauseBeforeNextWrite()} 表达，
     * 「写入被并发拒绝」用 {@link #rejectEveryWrite()} 表达 —— 都是真实数据库条件更新会给出的结果。
     */
    private static final class InMemoryScheduledTaskRepository implements ScheduledTaskRepository {

        private ScheduledTask stored;
        private int writeAttempts;
        private boolean pausePending;
        private boolean rejectAll;

        void injectPauseBeforeNextWrite() {
            this.pausePending = true;
        }

        void rejectEveryWrite() {
            this.rejectAll = true;
        }

        @Override
        public Optional<ScheduledTask> findById(long id) {
            return stored != null && stored.getId() == id
                    ? Optional.of(stored.toBuilder().build())
                    : Optional.empty();
        }

        @Override
        public boolean applySettlement(long id, Long expectedExecutionId, ScheduledTaskStatus expectedStatus,
                                       ScheduledTask settled) {
            writeAttempts++;
            if (pausePending) {
                pausePending = false;
                // 模拟「另一条事务先把 status 改成 PAUSED 并提交」：本次条件写因 status 不匹配而落空。
                stored = stored.toBuilder().status(ScheduledTaskStatus.PAUSED).nextRunAt(null).build();
                return false;
            }
            if (rejectAll) {
                return false;
            }
            if (!Objects.equals(stored.getCurrentExecutionId(), expectedExecutionId)
                    || stored.getStatus() != expectedStatus) {
                return false;
            }
            stored = settled;
            return true;
        }

        @Override
        public void save(ScheduledTask task) {
            stored = task;
        }

        @Override
        public void update(ScheduledTask task) {
            stored = task;
        }

        @Override
        public void deleteById(long id) {
            stored = null;
        }

        @Override
        public List<ScheduledTask> findAll() {
            return stored == null ? List.of() : List.of(stored);
        }

        @Override
        public List<ScheduledTask> findDue(Instant now, int limit) {
            return List.of();
        }

        @Override
        public List<ScheduledTask> findInFlight() {
            return stored == null ? List.of() : List.of(stored);
        }

        @Override
        public Optional<ScheduledTask> findByCurrentExecutionId(long executionId) {
            return stored != null && Objects.equals(stored.getCurrentExecutionId(), executionId)
                    ? Optional.of(stored)
                    : Optional.empty();
        }

        @Override
        public boolean claimForRun(long id, long executionId, Instant now) {
            return false;
        }

        @Override
        public boolean bindClaimedSession(long id, long executionId, long sessionId) {
            if (!Objects.equals(stored.getCurrentExecutionId(), executionId)) {
                return false;
            }
            stored = stored.toBuilder().currentSessionId(sessionId).build();
            return true;
        }
    }

    /** 只收业务通知事件：{@code publishEvent(ApplicationEvent)} 默认委托到本方法。 */
    private static final class CapturingEventPublisher implements ApplicationEventPublisher {

        private final List<ScheduledTaskNotificationEvent> sink;

        private CapturingEventPublisher(List<ScheduledTaskNotificationEvent> sink) {
            this.sink = sink;
        }

        @Override
        public void publishEvent(Object event) {
            if (event instanceof ScheduledTaskNotificationEvent notice) {
                sink.add(notice);
            }
        }

        @Override
        public void publishEvent(ApplicationEvent event) {
            publishEvent((Object) event);
        }
    }
}
