package com.summit.dp.workflow.infrastructure.lifecycle;

import com.summit.dp.workflow.application.filerecord.ExecutionFileChange;
import com.summit.dp.workflow.application.filerecord.TurnFileEditSummaryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 将子代理本次委派登记到的文件改动格式化为通知正文中的摘要段。
 *
 * <p>读取或格式化失败时记录告警并返回空结果，绝不向调用方抛出异常：
 * 上游 {@code SubExecutionLifecycle#onFinished} 捕获异常后会提前返回，
 * 跳过子执行注销与根执行唤醒。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SubAgentChangeDigest {

    /** 单个通知最多列出的文件数，避免大范围改动撑爆主会话上下文。 */
    static final int MAX_FILES = 30;
    /** 改动摘要段字符硬上限，按整行不截断的方式停止追加。 */
    static final int MAX_CHARS = 2000;

    private static final String HEADER = "本次委派登记到以下文件改动（来自文件工具记录，命令行写入不在其中）：";

    private final TurnFileEditSummaryService summaryService;

    /**
     * 生成指定子执行的文件改动清单文案。
     *
     * @param childExecutionId 子执行 ID
     * @return 无记录、参数为空或查询失败时返回 {@link Optional#empty()}
     */
    public Optional<String> digest(String childExecutionId) {
        if (childExecutionId == null || childExecutionId.isBlank()) {
            return Optional.empty();
        }
        try {
            List<ExecutionFileChange> changes = summaryService.summarizeExecution(childExecutionId);
            if (changes == null || changes.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(format(changes));
        } catch (RuntimeException error) {
            log.warn("读取子代理文件改动清单失败，忽略改动段继续发送终结提醒: childExecutionId={}", childExecutionId, error);
            return Optional.empty();
        }
    }

    private static String format(List<ExecutionFileChange> changes) {
        StringBuilder builder = new StringBuilder(HEADER);
        int total = changes.size();
        int limit = Math.min(total, MAX_FILES);
        int listed = 0;
        for (int i = 0; i < limit; i++) {
            String line = formatLine(changes.get(i));
            int remaining = total - (i + 1);
            int reserved = remaining > 0 ? 1 + overflowLine(remaining).length() : 0;
            if (builder.length() + 1 + line.length() + reserved > MAX_CHARS) {
                break;
            }
            builder.append('\n').append(line);
            listed++;
        }
        int omitted = total - listed;
        if (omitted > 0) {
            builder.append('\n').append(overflowLine(omitted));
        }
        return builder.toString();
    }

    private static String formatLine(ExecutionFileChange change) {
        StringBuilder detail = new StringBuilder("改 ").append(change.edits()).append(" 次");
        List<String> flags = new ArrayList<>(3);
        if (change.created()) {
            flags.add("新建");
        }
        if (change.deleted()) {
            flags.add("已删除");
        }
        if (change.rolledBack()) {
            flags.add("已回滚");
        }
        if (!flags.isEmpty()) {
            detail.append('，').append(String.join("、", flags));
        }
        return "- " + change.filePath() + "（" + detail + "）";
    }

    private static String overflowLine(int omitted) {
        return "- 另有 " + omitted + " 个文件未列出";
    }
}
