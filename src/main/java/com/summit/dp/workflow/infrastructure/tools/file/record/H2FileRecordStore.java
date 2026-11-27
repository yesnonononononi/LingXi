package com.summit.dp.workflow.infrastructure.tools.file.record;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.summit.dp.execution.application.port.FileRecordMaintenance;
import com.summit.dp.workflow.application.filerecord.BranchFileRecordScope;
import com.summit.dp.workflow.infrastructure.tools.file.record.persistence.FileRecordMapper;
import com.summit.dp.workflow.infrastructure.tools.file.record.persistence.FileRecordPO;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.Serializable;
import java.time.Instant;
import java.util.*;

/**
 * 记录落 H2：库表存元数据与差异，基线正文落文件系统、库内只留绝对路径。
 *
 * <p>换存储只为「活过重启」，重建算法一个字没动。</p>
 *
 * <p>三条约束：顺序由库承担（{@code ORDER BY seq}）；「链是否还连着」的判定只读
 * {@code id + content_digest} 两列，不 list 全量（那会把每条基线读进内存）、也不拖 CLOB；
 * 基线读不出来时整条跳过，不当成空文件。</p>
 */
@Slf4j
@RequiredArgsConstructor
@Component
public class H2FileRecordStore implements FileRecordStore, FileRecordMaintenance {

    /** 单批 IN 的执行数：长会话的执行可能上千，分批避免超长 SQL。 */
    private static final int EXECUTION_DELETE_BATCH = 500;

    private final FileRecordMapper mapper;
    private final BaselineFileStore baselines;

    @Override
    public FileRecord put(@NonNull FileRecord record) {
        String executionId = String.valueOf(record.executionId());
        String id = record.id() == null ? String.valueOf(this.generateId()) : String.valueOf(record.id());
        // 基线先落盘再登记：登记成功却引用不到基线，比重放失败更隐蔽。
        String baselinePath = record.baseline() == null ? null
                : this.baselines.write(executionId, id, record.baseline());
        return this.persistRecord(record, executionId, id, baselinePath);
    }

    @Override
    public String stageBaseline(@NonNull Serializable executionId, @NonNull Serializable recordId,
                                @NonNull String content) {
        return this.baselines.write(String.valueOf(executionId), String.valueOf(recordId), content);
    }

    @Override
    public FileRecord putStaged(@NonNull FileRecord record, String stagedBaselinePath) {
        if (record.baseline() != null && (stagedBaselinePath == null || stagedBaselinePath.isBlank())) {
            throw new IllegalArgumentException("预写基线路径不能为空: executionId=" + record.executionId()
                    + ", recordId=" + record.id());
        }
        String executionId = String.valueOf(record.executionId());
        String id = record.id() == null ? String.valueOf(this.generateId()) : String.valueOf(record.id());
        return this.persistRecord(record, executionId, id, stagedBaselinePath);
    }

    @Override
    public void discardStagedBaselines(@NonNull Collection<String> executionIds) {
        if (executionIds.isEmpty()) {
            return;
        }
        this.baselines.deleteExecutions(executionIds);
    }

    private FileRecord persistRecord(FileRecord record, String executionId, String id, String baselinePath) {
        String filePath = record.filePath();
        FileRecordPO po = new FileRecordPO();
        po.setId(id);
        po.setExecutionId(executionId);
        po.setTurnId(record.turnId() == null ? null : String.valueOf(record.turnId()));
        po.setFilePath(filePath);
        po.setBaselinePath(baselinePath);
        po.setDiff(record.diff());
        po.setPlusLines(record.plusLines());
        po.setMinusLines(record.minusLines());
        po.setContentDigest(record.contentDigest());
        po.setSegmentStart(record.segmentStart());
        po.setCreateAt(record.createAt() == null ? Instant.now() : record.createAt());
        po.setRolledBackAt(record.rolledBackAt());
        this.insertWithAllocatedVersion(po);

        return FileRecord.builder()
                .id(id).executionId(record.executionId()).turnId(record.turnId())
                .version(po.getVersion()).filePath(filePath).baseline(record.baseline())
                .diff(record.diff()).plusLines(record.plusLines()).minusLines(record.minusLines())
                .contentDigest(record.contentDigest()).segmentStart(record.segmentStart())
                .createAt(po.getCreateAt())
                .rolledBackAt(record.rolledBackAt())
                .build();
    }

    /**
     * 分配同文件的下一个版本号并插入。
     *
     * <p>「先查 MAX 再插入」有竞争窗口，但重复版本由 {@code (execution_id, file_path, version)}
     * 的唯一索引在库侧挡住 —— 不加约束时这里是同版本双写（静默错），加了就变成显式失败。
     * 不做重试：同一文件的两次编辑本来就是顺序发生的（真要并行，文件内容早就写坏了），
     * 为不存在的并发加补偿循环只会多一条永远进不去的分支。</p>
     */
    private void insertWithAllocatedVersion(FileRecordPO po) {
        po.setVersion(this.mapper.maxVersion(po.getExecutionId(), po.getFilePath()) + 1);
        this.mapper.insert(po);
    }

    @Override
    public Optional<FileRecord> get(@NonNull Serializable executionId, @NonNull Serializable recordId) {
        FileRecordPO po = this.mapper.selectByExecutionAndId(String.valueOf(executionId), String.valueOf(recordId));
        return po == null ? Optional.empty() : Optional.of(this.toRecord(po));
    }

    @Override
    public void clearByExecutionId(@NonNull Serializable executionId) {
        String key = String.valueOf(executionId);
        this.mapper.delete(new LambdaQueryWrapper<FileRecordPO>().eq(FileRecordPO::getExecutionId, key));
        // 基线只可能落在这个执行的目录下，整棵删掉即可；逐文件再删一遍是冗余步骤。
        this.baselines.deleteExecution(key);
    }

    /**
     * 按执行批量回收记录，并在提交后删掉各自的基线目录。
     *
     * <p>只按 {@code execution_id} 删，不逐条比对 {@code baseline_path}：基线只会落在
     * {@code file-records/<executionId>/} 下，整目录删掉比逐文件删更省事，也顺带带走
     * 上次删除失败留下的孤儿基线文件。</p>
     */
    @Override
    public int deleteByExecutionIds(Collection<String> executionIds) {
        List<String> keys = executionIds == null ? List.of()
                : executionIds.stream().filter(Objects::nonNull).distinct().toList();
        if (keys.isEmpty()) {
            return 0;
        }
        int deleted = 0;
        for (int start = 0; start < keys.size(); start += EXECUTION_DELETE_BATCH) {
            List<String> batch = keys.subList(start, Math.min(start + EXECUTION_DELETE_BATCH, keys.size()));
            deleted += this.mapper.delete(new LambdaQueryWrapper<FileRecordPO>()
                    .in(FileRecordPO::getExecutionId, batch));
        }
        scheduleBaselineCleanup(keys);
        log.info("回收执行的文件编辑记录: executionCount={}, deletedRecords={}", keys.size(), deleted);
        return deleted;
    }

    @Override
    public int deleteByBranchTurnIds(Collection<Long> turnIds) {
        if (turnIds == null || turnIds.isEmpty()) {
            return 0;
        }
        List<String> keys = turnIds.stream()
                .filter(Objects::nonNull)
                .map(BranchFileRecordScope::executionKey)
                .toList();
        return this.deleteByExecutionIds(keys);
    }

    /**
     * 基线目录在提交后删：行已删，目录里的文件全部失去引用，不必逐文件比对。
     *
     * <p>没有活动事务（直连调用、用例）时行已落库，直接同步删。</p>
     */
    private void scheduleBaselineCleanup(List<String> executionIds) {
        Runnable cleanup = () -> this.baselines.deleteExecutions(executionIds);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            cleanup.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                cleanup.run();
            }
        });
    }

    @Override
    public List<FileRecord> listByExecution(@NonNull Serializable executionId) {
        List<FileRecordPO> rows = this.mapper.listByExecution(String.valueOf(executionId));
        List<FileRecord> records = new ArrayList<>(rows.size());
        for (FileRecordPO row : rows) {
            records.add(this.toRecord(row));
        }
        return records;
    }

    /** 窄查询：只取一轮的行，不把其它轮次的基线读进内存。 */
    @Override
    public List<FileRecord> listByTurn(@NonNull Serializable executionId, Serializable turnId) {
        List<FileRecordPO> rows = this.mapper.listByTurn(String.valueOf(executionId),
                turnId == null ? null : String.valueOf(turnId));
        List<FileRecord> records = new ArrayList<>(rows.size());
        for (FileRecordPO row : rows) {
            records.add(this.toRecord(row));
        }
        return records;
    }

    /** 跨轮次定位：作用域内该文件最新的一条记录，顺序与「最新」判定都由 SQL 的 seq 承担。 */
    @Override
    public Optional<FileRecord> findLatestRecord(@NonNull String filePath, @NonNull Collection<String> turnIds) {
        if (turnIds.isEmpty()) {
            return Optional.empty();
        }
        FileRecordPO po = this.mapper.selectLatestRecord(filePath, turnIds);
        return po == null ? Optional.empty() : Optional.of(this.toRecord(po));
    }

    /**
     * 本轮这个文件最后一条记录的标识与末态摘要。
     *
     * <p>{@code turnId} 为 {@code null} 也要当作「同一轮」去匹配：工具在正常链路之外被调用时
     * 拿不到轮次元数据，这些记录本身就归在 {@code null} 名下。这里若直接返回空，同一文件在
     * 之后的编辑就会被当成「第一段」重新保留一份全文基线。</p>
     */
    @Override
    public List<FileRecord> earliestPerFile(@NonNull Serializable executionId) {
        List<FileRecordPO> rows = this.mapper.selectEarliestPerFile(String.valueOf(executionId));
        List<FileRecord> records = new ArrayList<>(rows.size());
        for (FileRecordPO row : rows) {
            records.add(this.toRecord(row));
        }
        return records;
    }

    @Override
    public Optional<RecordTail> findFileTail(@NonNull Serializable executionId, @NonNull String filePath) {
        FileRecordPO po = this.mapper.selectFileTail(String.valueOf(executionId), filePath);
        return po == null ? Optional.empty()
                : Optional.of(new RecordTail(po.getId(), po.getContentDigest(), po.getRolledBackAt()));
    }

    @Override
    public Optional<RecordTail> findTurnFileTail(@NonNull Serializable executionId, Serializable turnId,
                                                 @NonNull String filePath) {
        FileRecordPO po = this.mapper.selectTurnFileTail(String.valueOf(executionId),
                turnId == null ? null : String.valueOf(turnId), filePath);
        return po == null ? Optional.empty()
                : Optional.of(new RecordTail(po.getId(), po.getContentDigest(), po.getRolledBackAt()));
    }

    /**
     * 给每个文件的末条记录打回滚标记。
     *
     * <p>只标末条：历史记录不可变，回滚判定与清单展示看的都是「这个文件现在的状态」。
     * 逐文件一次 {@code UPDATE}：一个执行的改动文件数是个位到几十，比在 SQL 里写同表子查询稳。</p>
     */
    @Override
    public int markRolledBack(@NonNull Serializable executionId, @NonNull Collection<String> filePaths,
                              @NonNull Instant at) {
        int marked = 0;
        for (String filePath : filePaths) {
            Optional<RecordTail> tail = this.findFileTail(executionId, filePath);
            if (tail.isEmpty()) {
                continue;
            }
            marked += this.mapper.update(null, new LambdaUpdateWrapper<FileRecordPO>()
                    .eq(FileRecordPO::getId, String.valueOf(tail.get().id()))
                    .set(FileRecordPO::getRolledBackAt, at));
        }
        log.info("标记文件改动已回滚: executionId={}, files={}, marked={}",
                executionId, filePaths.size(), marked);
        return marked;
    }

    /** 过期记录条数：预览用，不读 diff 与基线。 */
    @Override
    public long countBefore(@NonNull Instant cutoff) {
        return this.mapper.countCreatedBefore(cutoff);
    }

    /**
     * 回收 {@code cutoff} 之前建立的记录（连同基线文件）。
     *
     * <p>条数以一次条件删的影响行为准，不再「先查出来自己数」。</p>
     *
     * @return 实际删除的记录条数
     */
    @Override
    public int purgeBefore(@NonNull Instant cutoff) {        // 先取基线路径再删行：行没了就再也找不到这些文件，会变成永久孤儿。
        List<FileRecordPO> expired = this.mapper.listCreatedBefore(cutoff);
        int deleted = this.mapper.delete(new LambdaQueryWrapper<FileRecordPO>()
                .lt(FileRecordPO::getCreateAt, cutoff));
        for (FileRecordPO po : expired) {
            this.baselines.delete(po.getBaselinePath());
        }
        return deleted;
    }

    /** 清空全部记录：仅测试与本地重置使用，生产不做全表删除。 */
    @Override
    public void clear() {
        List<String> executions = this.mapper.selectList(null).stream()
                .map(FileRecordPO::getExecutionId).distinct().toList();
        this.mapper.delete(new LambdaQueryWrapper<>());
        for (String executionId : executions) {
            this.baselines.deleteExecution(executionId);
        }
    }

    /** 库行 → 领域记录：基线按需从文件读回；读不到就打上「基线缺失」，不编造空文件。 */
    private FileRecord toRecord(FileRecordPO po) {
        String baseline = this.baselines.read(po.getBaselinePath()).orElse(null);
        return FileRecord.builder()
                .id(po.getId()).executionId(po.getExecutionId()).turnId(po.getTurnId())
                .version(po.getVersion()).filePath(po.getFilePath())
                .baseline(baseline)
                // 有路径却没内容 = 基线丢了；没有路径才是「这一段从空文件开始」。
                .baselineMissing(po.getBaselinePath() != null && baseline == null)
                .diff(po.getDiff()).plusLines(po.getPlusLines()).minusLines(po.getMinusLines())
                .contentDigest(po.getContentDigest()).segmentStart(po.isSegmentStart())
                .createAt(po.getCreateAt())
                .rolledBackAt(po.getRolledBackAt())
                .build();
    }
}
