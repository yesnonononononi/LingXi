package com.summit.dp.workflow.domain.scheduled.repo;

import com.summit.dp.workflow.domain.scheduled.model.ScheduledTask;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 定时任务仓储接口。
 */
public interface ScheduledTaskRepository {

    void save(ScheduledTask task);

    void update(ScheduledTask task);

    void deleteById(long id);

    Optional<ScheduledTask> findById(long id);

    List<ScheduledTask> findAll();

    /** 查询到期的激活任务（{@code status = ACTIVE AND next_run_at <= now}），按到期时间升序。 */
    List<ScheduledTask> findDue(Instant now, int limit);

    /** 查询所有处于 RUNNING 态的任务（供启动收尸用）。 */
    List<ScheduledTask> findRunning();

    Optional<ScheduledTask> findByCurrentExecutionId(long executionId);

    /**
     * 原子抢占执行权：仅当 {@code status = ACTIVE AND next_run_at <= now} 时置为 RUNNING 并绑定本次执行与会话。
     */
    boolean claimForRun(long id, long executionId, long sessionId, Instant startedAt, Instant now);

    /**
     * 条件写回结算结果：仅当 {@code current_execution_id}（可为 null 表示未抢占）与 {@code expectedStatus}
     * 都仍是读取时的值才生效。
     *
     * <p>返回 {@code false} 说明这段结算窗口内任务被并发修改（典型是用户点了暂停、或另一条结算先跑完），
     * 调用方必须重读重算，不能拿旧快照覆盖别人的写入。</p>
     */
    boolean applySettlement(long id, Long expectedExecutionId, ScheduledTaskStatus expectedStatus,
                            ScheduledTask settled);
}
