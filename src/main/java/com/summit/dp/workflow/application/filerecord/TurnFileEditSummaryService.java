package com.summit.dp.workflow.application.filerecord;

import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.block.TurnFileChangeVO;
import com.summit.dp.turn.application.port.TurnFileChangeQuery;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.turn.domain.repo.ChatTurnRepository;
import com.summit.dp.workflow.infrastructure.tools.file.record.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 单轮文件改动汇总：同一文件在本轮内的多次编辑合并成一条「净改动」。
 *
 * <p><b>为什么必须重算而不是累加</b>：记录里的 {@code +N/−M} 是每次编辑的独立统计，
 * 同一行被改两次就会记成两次增删。正确做法是把各次差异依次重放回基线得到末态，
 * 再与基线做一次完整差异 —— 那才是这个文件真实的净变化量。</p>
 *
 * <p><b>契约</b>：清单只给增删行数与定位，差异正文不进视图（会击穿单帧预算），由预览面板现取。
 * 「这一轮改了什么」与「这个文件最新长什么样」是两件事：前者由 {@link #diffOf} 按记录重放，
 * 后者由 {@link #latestDiffOf} 按文件名找最新记录。任何一轮只要有可重放的记录就能点开，
 * 不再只给最新轮次开绿灯。</p>
 *
 * <p><b>已不在磁盘上的文件照旧列在清单里，并标注「已删除」</b>：记录不随文件被删而消失，
 * 本轮删掉的文件正是要看得出删了多少的那一行，所以汇总不按磁盘存在性过滤，只把存在性结果
 * 如实带到清单上（{@code deleted}）。
 *
 * <p><b>它同时是 {@link TurnFileChangeQuery} 的实现</b>：轮次视图装配只要「这轮改了哪些文件、
 * 多少行」，不该依赖本类的记录与重放细节。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TurnFileEditSummaryService implements TurnFileChangeQuery {

    /** 差异文本上限：与前端预览面板对齐，超出部分截断并显式标记。 */
    private static final int MAX_DIFF_CHARS = 256 * 1024;

    private final FileRecordManager records;
    private final ChatTurnRepository turns;
    private final FileEditSceneScope scenes;
    private final Differ differ;
    private final FilePresenceProbe files;

    /**
     * 汇总一轮内所有文件净改动。
     *
     * <p>顺序仍按文件首次出现排列；每个文件花一次磁盘探测问「还在不在」，答案直接进
     * {@code deleted}，不丢行也不重放两次。</p>
     *
     * @param turnId 业务轮次 ID
     * @return 按文件首次出现顺序排列的净改动；轮次不存在时返回空列表
     */
    @Override
    public List<TurnFileChangeVO> summarize(long turnId) {
        ChatTurn turn = turns.findById(turnId).orElse(null);
        if (turn == null) {
            return List.of();
        }
        String executionKey = BranchFileRecordScope.resolveExecutionKey(turn);
        String turnKey = String.valueOf(turnId);
        Map<String, List<FileRecord>> byFile = this.groupByFile(executionKey, turnKey);
        List<TurnFileChangeVO> summary = new ArrayList<>(byFile.size());
        byFile.forEach((path, fileRecords) ->
                summary.add(this.summarizeFile(executionKey, turnKey, path, fileRecords)));
        return summary;
    }

    /**
     * 汇总一次执行内登记到的文件改动（轻量视图）：不做基线重放、不重算增删行数，
     * 避免在缺少连续重放链时编造行数；顺序按文件首次出现排列。
     *
     * @param executionId 执行 ID
     * @return 按文件首次出现顺序排列的文件改动摘要；标识为空或无记录时返回空列表
     */
    public List<ExecutionFileChange> summarizeExecution(String executionId) {
        if (executionId == null || executionId.isBlank()) {
            return List.of();
        }
        List<FileRecord> executionRecords = records.listRecords(executionId);
        if (executionRecords == null || executionRecords.isEmpty()) {
            return List.of();
        }
        Map<String, List<FileRecord>> byFile = new LinkedHashMap<>();
        for (FileRecord record : executionRecords) {
            if (record.filePath() == null || record.filePath().isBlank()) {
                continue;
            }
            byFile.computeIfAbsent(record.filePath(), path -> new ArrayList<>()).add(record);
        }
        if (byFile.isEmpty()) {
            return List.of();
        }
        List<ExecutionFileChange> summary = new ArrayList<>(byFile.size());
        byFile.forEach((path, fileRecords) -> {
            FileRecord first = fileRecords.getFirst();
            FileRecord last = fileRecords.getLast();
            summary.add(new ExecutionFileChange(
                    path,
                    fileRecords.size(),
                    this.createdInTurn(first),
                    last.rolledBackAt() != null,
                    !files.exists(path)));
        });
        return summary;
    }

    /**
     * 一条记录的差异视图：查记录、重建差异、按上限截断。
     *
     * <p>截断与「记录不存在」「基线过期」都是业务口径，属于应用层，不该散在接口层里 ——
     * 接口层只做转发。</p>
     *
     * @throws ClientException 记录不存在，或基线已过期导致差异重建不出来
     */
    public FileEditDiff diffOf(String executionId, String recordId) {
        FileRecord target = records.getRecord(executionId, recordId)
                .orElseThrow(() -> new ClientException("文件编辑记录不存在或已失效"));
        return this.toDiff(target, this.requireDiff(target));
    }

    /**
     * 一条记录**自身那一次改动**的差异：不重放、不比基线，直接取记录里存的那份 hunk。
     *
     * <p><b>与 {@link #diffOf} 是两个问题</b>：{@code diffOf} 回答「到这条记录为止累积改成了什么」
     * （基线 → 该条末态），用于预览面板的「本次改动」；这里回答「这一次调用改了什么」，
     * 用于工具卡片正文 —— 卡片头部的 {@code +N −M} 就是这一次调用的统计，正文必须同口径，
     * 否则同一个文件改两次后，第二条卡片会重放出一份含第一次改动的叠加差异。
     *
     * @throws ClientException 记录不存在，或登记时差异生成失败（记录里没有 hunk）
     */
    public FileEditDiff patchOf(String executionId, String recordId) {
        FileRecord target = records.getRecord(executionId, recordId)
                .orElseThrow(() -> new ClientException("文件编辑记录不存在或已失效"));
        if (target.diff() == null) {
            throw new ClientException("这条编辑记录的差异登记失败，无法读取");
        }
        // 空串是「内容没变」，不是失败：原样写回时实现本来就不会产出 hunk，
        // 前端据此不画正文（头部也是 +0 −0），不能当成读不到。
        return this.toDiff(target, target.diff());
    }

    /**
     * 这个文件在整棵会话树里最新的一份差异。
     *
     * <p>按文件名定位、不认轮次：从任何一轮的产物清单点开「最新改动」，看到的都该是这个文件
     * 此刻最后一次改动，而不是那条记录所属轮次的中间状态。</p>
     *
     * @throws ClientException 文件没有编辑记录，或作用域内的记录已过期
     */
    public FileEditDiff latestDiffOf(long sessionId, String filePath) {
        List<String> turnIds = scenes.resolveSceneTurnIds(sessionId);
        FileRecord target = records.findLatestRecord(filePath, turnIds)
                .orElseThrow(() -> new ClientException("这个文件还没有编辑记录，看不到差异"));
        return this.toDiff(target, this.requireDiff(target));
    }

    /** 差异给不出来时一律抛业务异常：空串会被前端当成功渲染成一份空差异。 */
    private String requireDiff(FileRecord target) {
        List<FileRecord> upToTarget = this.recordsUpTo(target);
        if (upToTarget.isEmpty()) {
            throw new ClientException("这条编辑记录不在本轮的重放链上，差异无法重建");
        }
        List<FileRecord> segment = this.latestSegment(upToTarget);
        FileRecord head = segment.getFirst();
        if (head.baselineMissing()) {
            throw new ClientException("这条编辑记录的基线已过期，差异无法重建");
        }
        Optional<String> rebuilt = this.rebuildDiff(target, segment);
        if (rebuilt.isEmpty()) {
            if (this.isLegacyBranchWithoutBaseline(String.valueOf(target.executionId()), head)) {
                throw new ClientException("这条历史分叉记录缺少基线，差异无法重建");
            }
            throw new ClientException("该文件的编辑链被工具外的修改打断，这条记录的差异无法重建");
        }
        return rebuilt.get();
    }

    /** 截断口径只有一处：超过上限切掉并显式标记，同时带上记录定位供前端比对。 */
    private FileEditDiff toDiff(FileRecord target, String diff) {
        boolean truncated = diff.length() > MAX_DIFF_CHARS;
        return new FileEditDiff(target.filePath(),
                truncated ? diff.substring(0, MAX_DIFF_CHARS) : diff, truncated,
                String.valueOf(target.executionId()), String.valueOf(target.id()));
    }

    /** 从最近的分段起点重放到目标记录为止：它表达「这条记录当时的文件状态」。 */
    private List<FileRecord> recordsUpTo(FileRecord target) {
        // 只重放到目标记录为止：目标之后的内容不能提前出现。
        // 取的是「这一轮 + 这个文件」的窄查询，不是整执行全量 —— 后者会连其它轮次的基线一起读。
        List<FileRecord> upToTarget = new ArrayList<>();
        for (FileRecord record : records.listTurnRecords(target.executionId(), target.turnId())) {
            if (!Objects.equals(record.filePath(), target.filePath())) {
                continue;
            }
            upToTarget.add(record);
            if (Objects.equals(record.id(), target.id())) {
                break;
            }
        }
        return upToTarget;
    }

    /** 按文件分组，跳过缺少路径的记录；行只来自本轮，故不再按轮次过滤。 */
    private Map<String, List<FileRecord>> groupByFile(String executionKey, String turnKey) {
        Map<String, List<FileRecord>> byFile = new LinkedHashMap<>();
        for (FileRecord record : records.listTurnRecords(executionKey, turnKey)) {
            if (record.filePath() == null) {
                continue;
            }
            byFile.computeIfAbsent(record.filePath(), path -> new ArrayList<>()).add(record);
        }
        return byFile;
    }

    /**
     * 单个文件的净改动：从最近的分段起点重放到末态，再与那段基线比一次。
     *
     * <p>重放不出来时不编数字：行数给 0、差异标记为不可用。宁可显示「算不出来」，
     * 也不要把逐次累加值伪装成净改动 —— 那正是这条链路最容易骗人的地方。</p>
     *
     * <p>链被工具外的修改打断时，这里的数字是「断点之后那一段」的净改动，
     * 不是从本轮开始算的 —— 断点之前的状态已经没有可信的还原路径了。</p>
     *
     * <p>文件已不在磁盘上时仍算得出来：删除本身也被记成「旧内容 → 空」的一条差异，
     * 重放得出的净改动就是删掉了多少行。存在性只影响 {@code deleted} 标记，不影响数字。</p>
     */
    private TurnFileChangeVO summarizeFile(String executionKey, String turnKey, String path,
                                           List<FileRecord> fileRecords) {
        FileRecord first = fileRecords.getFirst();
        List<FileRecord> segment = this.latestSegment(fileRecords);
        String segmentBaseline = segment.getFirst().baseline();
        Optional<String> finalContent = this.replaySegment(executionKey, turnKey, path, segment);
        DiffResult combined = finalContent.isEmpty() ? null
                : differ.diff(path, segmentBaseline == null ? "" : segmentBaseline, finalContent.get());
        int plusLines = combined == null ? 0 : combined.plusLines();
        int minusLines = combined == null ? 0 : combined.minusLines();
        // 记录里的路径就是绝对路径，直接问盘：这一行还列在清单上，但前端要能看出文件已经没了。
        boolean deleted = !files.exists(path);
        return new TurnFileChangeVO(path, plusLines, minusLines, fileRecords.size(),
                combined != null && this.createdInTurn(first), executionKey, String.valueOf(fileRecords.getLast().id()),
                combined != null, this.rolledBack(executionKey, path), deleted);
    }

    /**
     * 该文件在这次执行里是否已被回滚过。
     *
     * <p>看末条记录的标记，不看磁盘内容：内容可能被用户在回滚之后又改掉，那时清单仍然应该
     * 承认「这次执行的回填发生过了」。</p>
     */
    private boolean rolledBack(String executionKey, String path) {
        return this.records.findFileTail(executionKey, path)
                .map(tail -> tail.rolledBackAt() != null)
                .orElse(false);
    }

    /**
     * 本轮是否新建了这个文件。
     *
     * <p>首条记录没有基线有两种原因：本轮开始时文件不存在，或者基线已被回收 ——
     * 后者不能标成「新建」，那是我们自己把数据弄丢了，不是用户的改动。</p>
     */
    private boolean createdInTurn(FileRecord first) {
        return first.baseline() == null && !first.baselineMissing();
    }

    /** 重放该文件各次差异并生成「分段基线 → 末态」的统一差异（差异视图专用）。 */
    private Optional<String> rebuildDiff(FileRecord target, List<FileRecord> segment) {
        Optional<String> finalContent = this.replaySegment(String.valueOf(target.executionId()),
                String.valueOf(target.turnId()), target.filePath(), segment);
        if (finalContent.isEmpty()) {
            return Optional.empty();
        }
        String segmentBaseline = segment.getFirst().baseline();
        DiffResult result = differ.diff(target.filePath(), segmentBaseline == null ? "" : segmentBaseline,
                finalContent.get());
        return result.isSuccess() ? Optional.of(result.unifiedDiff()) : Optional.empty();
    }

    /**
     * 从最近的分段起点重放这一段的差异。
     *
     * <p>链断过一次就只重放断点之后那一段：少一截历史的差异仍然能看，比整份差异报废有用。
     * 断链的成因是「有修改没经过文件工具」（shell 直写、绕过工具的删除重建），那一段的上下文
     * 永远不会再对上，重试也没有意义。</p>
     */
    private Optional<String> replaySegment(String executionKey, String turnKey, String path,
                                           List<FileRecord> segment) {
        FileRecord head = segment.getFirst();
        if (head.baseline() == null && head.baselineMissing()) {
            return Optional.empty();
        }
        Optional<String> replayed = UnifiedDiffReplayer.replay(head.baseline(),
                segment.stream().map(FileRecord::diff).toList());
        // 重放器只知道「对不上」，不知道是哪个文件 —— 定位信息必须在这里补齐，否则
        // 线上只能靠接口把记录全刷一遍才找得到断点。
        if (replayed.isEmpty()) {
            if (this.isLegacyBranchWithoutBaseline(executionKey, head)) {
                log.debug("历史分叉记录缺少基线，跳过差异重建: executionId={}, turnId={}, filePath={}, 分段记录数={}",
                        executionKey, turnKey, path, segment.size());
            } else {
                log.warn("文件差异重建失败: executionId={}, turnId={}, filePath={}, 分段记录数={}",
                        executionKey, turnKey, path, segment.size());
            }
        }
        return replayed;
    }

    /** 早期分叉未复制基线文件（{@code baseline == null} 但 diff 基于存量文件生成），失败属既成历史缺失，不应重复刷 WARN。 */
    private boolean isLegacyBranchWithoutBaseline(String executionKey, FileRecord head) {
        return BranchFileRecordScope.isBranchKey(executionKey) && head.baseline() == null;
    }

    /** 最近的分段：分段起点自带基线，链断过就只从断点之后重放。 */
    private List<FileRecord> latestSegment(List<FileRecord> records) {
        int start = 0;
        for (int index = 0; index < records.size(); index++) {
            if (this.startsSegment(records.get(index))) {
                start = index;
            }
        }
        return records.subList(start, records.size());
    }

    /** 新记录看 {@code segmentStart}；V16 之前的记录没有这个标记，只有首条带基线，等价于分段起点。 */
    private boolean startsSegment(FileRecord record) {
        return record.segmentStart() || record.baseline() != null;
    }
}
