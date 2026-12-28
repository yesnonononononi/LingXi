package com.summit.lx.execution.application.service;

import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.execution.domain.model.Execution;
import com.summit.lx.execution.domain.repository.ExecutionRepository;
import com.summit.lx.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

/**
 * 检查点元数据以版本条件写入，运行时适配不直接访问持久化对象。
 *
 * <p><b>正文不在本服务里</b>：这里只处理「文件标识 + 状态 + resume_generation + 时间」这些
 * 数据库列。正文的流式写入、发布与删除全部在 {@code ExecutionCheckpointStore} 内完成，
 * 调用方（{@code LocalExecutionRepository}）负责把两边按「先发布文件、再提交元数据」的顺序编排。</p>
 */
@Service
@RequiredArgsConstructor
public class ExecutionCheckpointService {
    private final ExecutionRepository repository;
    private final ApplicationEventPublisher events;

    /**
     * 保存检查点元数据（文件已发布之后的那个事务）。
     *
     * <p><b>终态与「待收口」由同一条 UPDATE 写入</b>：{@link Execution#changeCheckpoint} 里按目标状态
     * 维护 {@code closure_pending}，于是不存在「已终结但没人知道要收口」的行 —— 这正是崩溃窗口
     * 可恢复的前提（见 {@code V5__execution_closure_pending.sql}）。</p>
     *
     * <p><b>状态变更即发布 {@link SessionExecutionStateChanged}</b>：这是执行状态落库的唯一入口，
     * 本地框架运行时与外部 ACP 执行都从这里写状态。会话运行登记、已读投影等下游一律订阅该事件，
     * 不在各自的执行链路里再补一次 —— 谁漏调一次，登记表就留一个永远收不掉的槽位。</p>
     *
     * @param write 一次检查点写入（状态、正文文件标识与三个时间点）
     * @return 首次失败标记 + 被替换掉的旧文件标识（提交后由调用方删除，回滚时删除新文件）
     */
    @Transactional
    public SaveOutcome save(CheckpointWrite write) {
        long executionId = write.executionId();
        int status = write.status();
        if (status == ExecutionStatusCodes.CREATED && repository.findById(executionId).isEmpty()) {
            throwIf(write.sessionId() == null, "执行请求缺少会话标识");
            Execution checkpoint = Execution.createCheckpoint(executionId, write.sessionId(), status,
                    write.snapshotFile(),
                    toLocalTime(write.createdAt() == null ? Instant.now() : write.createdAt()),
                    toLocalTime(write.startedAt()), toLocalTime(write.completedAt()));
            repository.save(checkpoint);
            publishStateChanged(write.sessionId(), executionId, status);
            return new SaveOutcome(false, null, ExecutionStatusCodes.isTerminal(status), false);
        }
        Execution checkpoint = repository.findCheckpointSummary(executionId).orElseThrow(ClientException::new);
        boolean firstFailure = status == ExecutionStatusCodes.FAILED
                && (checkpoint.getStatus() == null || checkpoint.getStatus() != ExecutionStatusCodes.FAILED);
        boolean stateChanged = !Integer.valueOf(status).equals(checkpoint.getStatus());
        boolean closureWasPending = Integer.valueOf(1).equals(checkpoint.getClosurePending());
        String previousFile = checkpoint.getSnapshotFile();
        checkpoint.changeCheckpoint(status, write.snapshotFile(),
                toLocalTime(write.startedAt()), toLocalTime(write.completedAt()));
        repository.updateById(checkpoint);
        if (stateChanged) {
            publishStateChanged(checkpoint.getSessionId(), executionId, status);
        }
        return new SaveOutcome(firstFailure, previousFile, ExecutionStatusCodes.isTerminal(status), closureWasPending);
    }

    /** 状态变更与检查点同事务发布，订阅方按提交后回调同步运行登记。 */
    private void publishStateChanged(Long sessionId, long executionId, int status) {
        events.publishEvent(new SessionExecutionStateChanged(sessionId, String.valueOf(executionId),
                ExecutionStatusCodes.isTerminal(status)));
    }

    /**
     * 清掉待收口位（收口脚本全部成功之后调用）。
     *
     * <p>独立小事务、按 id 条件更新：只把 1 改成 0，不碰业务状态与版本，
     * 也不会把别处刚置上的待办事实一起抹掉。</p>
     *
     * @param executionId 执行 id
     * @return 是否真的清掉了一行
     */
    @Transactional
    public boolean clearClosurePending(long executionId) {
        return repository.clearClosurePending(executionId);
    }

    /** 只读数据库里的权威引用；正文由调用方按这个标识去文件里流式读取。 */
    public Optional<StoredCheckpoint> find(long executionId) {
        return repository.findById(executionId)
                .map(execution -> new StoredCheckpoint(execution.getSnapshotFile(), execution.getStatus(),
                        execution.getCompletedAt(), execution.getSessionId()));
    }

    private static LocalDateTime toLocalTime(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }

    /** 数据库里的检查点引用（文件标识、状态、结束时间、所属会话）；正文不在其中。 */
    public record StoredCheckpoint(String snapshotFile, Integer status, LocalDateTime completedAt,
                                   Long sessionId) { }

    /**
     * 一次检查点写入：状态列、正文文件标识与三个时间点。
     *
     * <p>外部 ACP 执行没有检查点正文，{@code snapshotFile} 恒为 {@code null}；
     * 此时状态列是唯一权威，取消与收口都按它落库。</p>
     *
     * @param executionId  执行标识
     * @param sessionId    所属会话；建行（CREATED）时必须提供
     * @param status       {@link ExecutionStatusCodes} 的状态编码
     * @param snapshotFile 本次发布的检查点正文文件标识；无正文为 {@code null}
     * @param createdAt    首次建行时间；更新路径不使用
     * @param startedAt    首次开始时间；{@code null} 表示不覆盖
     * @param completedAt  进入终态的时间；{@code null} 表示不覆盖
     */
    public record CheckpointWrite(long executionId, Long sessionId, int status, String snapshotFile,
                                  Instant createdAt, Instant startedAt, Instant completedAt) {

        /** 无正文写入：外部 ACP 执行只有状态列，没有检查点文件。 */
        public static CheckpointWrite withoutBody(long executionId, Long sessionId, int status,
                                                  Instant createdAt, Instant startedAt, Instant completedAt) {
            return new CheckpointWrite(executionId, sessionId, status, null, createdAt, startedAt, completedAt);
        }
    }

    /**
     * 保存结果。
     *
     * @param firstFailure    本次是否为「首次落为 FAILED」（启动失败收口的判据之一）
     * @param previousFile    本次被替换掉的旧文件标识，提交后删除
     * @param terminal        本次写入的状态是否终态（终态即有待收口的活）
     * @param closureWasPending 本次更新之前该行是否已带待收口标记（重试判据）
     */
    public record SaveOutcome(boolean firstFailure, String previousFile, boolean terminal,
                              boolean closureWasPending) { }
}
