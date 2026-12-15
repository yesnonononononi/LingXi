package com.summit.dp.workflow.infrastructure.agentflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.toolcall.domain.model.ToolCall;
import com.summit.dp.toolcall.domain.repo.ToolCallRepository;
import com.summit.dp.workflow.infrastructure.harness.ExecutionIdentity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 客观工具事实摘要：这一轮真实改过哪些文件、跑过哪些命令与真实退出码。
 *
 * <p>只读裁判判「做到了没有」不能只看模型自己写的完工报告，这两个列表是模型改写不了的证据面。
 * 工作流节点与目标验收共用同一份口径 —— 两边各写一份，裁判看到的证据就会随调用方漂移。</p>
 *
 * <p>取不到工具行时如实写「无工具调用记录」，不拿正文里的话冒充实测事实。</p>
 */
@Component
@RequiredArgsConstructor
public class ReviewEvidenceCollector {

    private static final Set<String> FILE_TOOLS = Set.of("write_file", "edit_file", "delete_file");
    private static final String COMMAND_TOOL = "execute_command";
    private static final int EXCERPT_CHARS = 200;
    /** 命令退出码：`raw_output` 里可能是 JSON 字段，也可能只是一段终端文本。 */
    private static final Pattern EXIT_CODE = Pattern.compile("(?i)exit\\w*\\s*(?:code)?[\\s:=]*(-?\\d+)");

    private final ToolCallRepository toolCalls;
    private final ObjectMapper objectMapper;

    /**
     * 摘要一次执行留下的客观工具事实。
     *
     * @param executionId 承载这次执行的执行标识
     * @return 改动文件与命令退出码的清单文本
     */
    public String collect(String executionId) {
        Long numericId = ExecutionIdentity.numericOrNull(executionId);
        List<ToolCall> calls = numericId == null ? List.of() : toolCalls.listByExecutionId(numericId);
        if (calls.isEmpty()) {
            return "无工具调用记录";
        }
        Set<String> paths = new LinkedHashSet<>();
        List<String> commands = new ArrayList<>();
        for (ToolCall call : calls) {
            String name = call.getToolName();
            if (name == null) {
                continue;
            }
            if (FILE_TOOLS.contains(name)) {
                String path = firstText(call.getRawInput(), "path", "filePath", "file", "target");
                if (path != null) {
                    paths.add(path);
                }
            } else if (COMMAND_TOOL.equals(name)) {
                String command = firstText(call.getRawInput(), "command", "cmd", "script");
                commands.add("- " + cap(command == null ? "（命令正文缺失）" : command)
                        + " => " + exitCode(call.getRawOutput()));
            }
        }
        StringBuilder summary = new StringBuilder();
        summary.append("改动/新增文件:\n");
        if (paths.isEmpty()) {
            summary.append("- 无\n");
        }
        paths.forEach(path -> summary.append("- ").append(path).append('\n'));
        summary.append("命令执行:\n");
        if (commands.isEmpty()) {
            summary.append("- 无\n");
        }
        commands.forEach(command -> summary.append(command).append('\n'));
        return summary.toString();
    }

    /** 从工具入参 JSON 里取第一个非空字段。 */
    private String firstText(String rawInput, String... keys) {
        if (rawInput == null || rawInput.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(rawInput);
            for (String key : keys) {
                JsonNode value = node.get(key);
                if (value != null && !value.isNull() && !value.asText().isBlank()) {
                    return value.asText();
                }
            }
        } catch (Exception ignored) {
            // 入参不是 JSON（例如模型给了裸文本）：没有路径可摘，按无事实处理。
            return null;
        }
        return null;
    }

    /** 退出码：优先读结构化字段，读不到再从终端文本里找；都没有就如实写未知。 */
    private String exitCode(String rawOutput) {
        if (rawOutput == null || rawOutput.isBlank()) {
            return "退出码未知";
        }
        try {
            JsonNode node = objectMapper.readTree(rawOutput);
            for (String key : List.of("exitCode", "exit_code", "code")) {
                JsonNode value = node.get(key);
                if (value != null && !value.isNull()) {
                    return String.valueOf(value.asText());
                }
            }
        } catch (Exception ignored) {
            // 不是 JSON 的终端输出：走下面的文本匹配。
        }
        Matcher matcher = EXIT_CODE.matcher(rawOutput);
        if (matcher.find()) {
            return matcher.group(1);
        }
        return "退出码未知（输出节选: " + cap(rawOutput.strip()) + "）";
    }

    private static String cap(String value) {
        if (value == null) {
            return "";
        }
        String flat = value.strip().replaceAll("\\s+", " ");
        return flat.length() <= EXCERPT_CHARS ? flat : flat.substring(0, EXCERPT_CHARS) + "…";
    }
}
