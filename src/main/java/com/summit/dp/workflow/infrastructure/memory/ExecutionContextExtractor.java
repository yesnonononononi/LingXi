package com.summit.dp.workflow.infrastructure.memory;

import com.summit.core.agent.Execution;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.SystemMessageEntity;
import com.summit.core.conversation.message.ToolMessageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.dp.workflow.infrastructure.tools.file.record.FileRecord;
import com.summit.dp.workflow.infrastructure.tools.file.record.FileRecordManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 只读检查点上下文提取器：从执行快照提取**本轮增量**对话切片（最后一条用户消息之后），并关联本轮真实修改文件清单。
 *
 * <p>独立提取供旁路记忆沉淀只读消费，不触发或修改任何执行状态。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ExecutionContextExtractor {

    private static final int MAX_CONVERSATION_CHARS = 16_000;
    private static final int MAX_TOOL_OUTPUT_CHARS = 600;
    private static final int MAX_TOOL_ARGS_CHARS = 300;
    private static final int MAX_USER_OR_AI_CHARS = 3_000;

    private final ExecutionRepository executionRepository;
    private final FileRecordManager fileRecordManager;

    /**
     * 按执行 ID 提取本轮客观上下文：最后一条用户消息起的提问、工具调用摘要/输出、AI 回复以及真实修改的文件清单。
     */
    public Optional<ExtractedExecution> extract(String executionId) {
        if (executionId == null || executionId.isBlank()) {
            return Optional.empty();
        }
        Execution execution = executionRepository.findById(executionId).orElse(null);
        if (execution == null) {
            log.debug("记忆沉淀跳过：未找到执行快照 executionId={}", executionId);
            return Optional.empty();
        }
        List<Message> messages = sliceCurrentTurn(execution.getMessages());

        List<String> segments = new ArrayList<>();
        int toolCallCount = 0;
        for (Message message : messages) {
            if (message == null || message instanceof SystemMessageEntity) {
                continue;
            }
            if (message instanceof UserMessageEntity user) {
                String text = clip(user.text(), MAX_USER_OR_AI_CHARS);
                if (!text.isEmpty()) {
                    segments.add("【用户】\n" + text);
                }
            } else if (message instanceof AiMessageEntity ai) {
                List<ToolCallRequest> calls = ai.getToolCalls();
                if (calls != null && !calls.isEmpty()) {
                    toolCallCount += calls.size();
                    StringBuilder callSummary = new StringBuilder();
                    for (ToolCallRequest call : calls) {
                        if (call == null) continue;
                        if (!callSummary.isEmpty()) callSummary.append('\n');
                        callSummary.append("- 调用工具 ").append(call.name())
                                .append(" 参数: ").append(clip(call.arguments(), MAX_TOOL_ARGS_CHARS));
                    }
                    if (!callSummary.isEmpty()) {
                        segments.add("【助手调用】\n" + callSummary);
                    }
                }
                String text = clip(ai.text(), MAX_USER_OR_AI_CHARS);
                if (!text.isEmpty()) {
                    segments.add("【助手】\n" + text);
                }
            } else if (message instanceof ToolMessageEntity tool) {
                String status = tool.isError() ? "失败" : "成功";
                String output = clip(tool.getToolOutput(), MAX_TOOL_OUTPUT_CHARS);
                segments.add("【工具结果 " + tool.getName() + " (" + status + ")】\n" + output);
            }
        }

        String conversation = joinTailWithinBudget(segments);
        List<String> editedFiles = collectEditedFiles(executionId);
        return Optional.of(new ExtractedExecution(editedFiles, toolCallCount, conversation));
    }

    /**
     * 只截取最后一条真实用户消息及之后的增量，防止同会话前序轮次的旧结论与旧工具调用反复进入沉淀池。
     *
     * <p>跳过框架或拦截器注入的合成用户消息（{@code pendingCompaction} / {@code contextContract}），
     * 避免收尾轻提醒、清单通知等反过来截断本轮消息范围。</p>
     */
    static List<Message> sliceCurrentTurn(List<Message> messages) {
        if (messages == null || messages.isEmpty()) {
            return List.of();
        }
        int fallbackUserIndex = -1;
        for (int index = messages.size() - 1; index >= 0; index--) {
            if (messages.get(index) instanceof UserMessageEntity user) {
                if (!user.hasCompactionMarker() && !user.hasContextContract()) {
                    return messages.subList(index, messages.size());
                }
                if (fallbackUserIndex < 0) {
                    fallbackUserIndex = index;
                }
            }
        }
        return fallbackUserIndex >= 0 ? messages.subList(fallbackUserIndex, messages.size()) : messages;
    }

    private List<String> collectEditedFiles(String executionId) {
        try {
            List<FileRecord> records = fileRecordManager.listRecords(executionId);
            if (records == null || records.isEmpty()) {
                return List.of();
            }
            Set<String> paths = new LinkedHashSet<>();
            for (FileRecord record : records) {
                if (record != null && record.filePath() != null && !record.filePath().isBlank()) {
                    paths.add(record.filePath());
                }
            }
            return List.copyOf(paths);
        } catch (Exception error) {
            log.warn("读取执行修改文件清单失败: executionId={}, reason={}", executionId, error.getMessage());
            return List.of();
        }
    }

    /** 预算受限时优先保留尾部最新轮次对话与纠偏信息。 */
    private String joinTailWithinBudget(List<String> segments) {
        if (segments.isEmpty()) {
            return "";
        }
        List<String> kept = new ArrayList<>();
        int used = 0;
        for (int index = segments.size() - 1; index >= 0; index--) {
            String segment = segments.get(index);
            int cost = segment.length() + 2;
            if (!kept.isEmpty() && used + cost > MAX_CONVERSATION_CHARS) {
                break;
            }
            kept.add(segment);
            used += cost;
        }
        java.util.Collections.reverse(kept);
        return String.join("\n\n", kept);
    }

    private String clip(String text, int maxChars) {
        if (text == null) return "";
        String trimmed = text.strip();
        if (trimmed.length() <= maxChars) return trimmed;
        return trimmed.substring(0, maxChars) + "...[已截断]";
    }

    public record ExtractedExecution(List<String> editedFiles, int toolCallCount, String conversationText) {
    }
}
