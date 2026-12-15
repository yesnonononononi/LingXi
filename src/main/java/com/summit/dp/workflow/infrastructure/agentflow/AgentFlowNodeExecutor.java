package com.summit.dp.workflow.infrastructure.agentflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.event.TokenInfo;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.dp.agent.application.service.AgentService;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.agentflow.application.vo.WorkflowNodeRunVO;
import com.summit.dp.agentflow.application.vo.WorkflowRunVO;
import com.summit.dp.toolcall.domain.model.ToolCall;
import com.summit.dp.toolcall.domain.repo.ToolCallRepository;
import com.summit.dp.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.dp.workflow.infrastructure.harness.agent.SubAgent;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 执行一个冻结节点：把节点正文交给它绑定的 Agent 跑一轮独立子执行，再把结论原样带回给调度方。
 *
 * <p><b>这里不抛异常</b>：节点执行的任何失败（Agent 没了、模型不可用、执行崩了、需要人工审批而挂起）
 * 都收成一份失败结论交回调度方 —— 失败是业务分支的正常输入，抛出去只会让整条运行莫名收场。</p>
 *
 * <p><b>为什么复用 {@link SubAgent} 这个框架入口</b>：节点执行与委派子执行是同一类东西
 * （独立子会话、独立执行行、共享会话的工作区与档位）。节点执行不写 {@code ROOT_EXECUTION_ID}，
 * 因此不会被当成协作子代理去发「成员已完成」的邮件、也不会占住任何根执行的收尾。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentFlowNodeExecutor {

    private static final Set<String> FILE_TOOLS = Set.of("write_file", "edit_file", "delete_file");
    private static final String COMMAND_TOOL = "execute_command";
    private static final int EXCERPT_CHARS = 200;
    /** 命令退出码：`raw_output` 里可能是 JSON 字段，也可能只是一段终端文本。 */
    private static final Pattern EXIT_CODE = Pattern.compile("(?i)exit\\w*\\s*(?:code)?[\\s:=]*(-?\\d+)");

    private final SubAgent subAgent;
    private final AgentFlowNodeRequestFactory requestFactory;
    private final AgentService agentService;
    private final SessionExecutionRegistry registry;
    private final ToolCallRepository toolCalls;
    private final ObjectMapper objectMapper;

    /**
     * 执行一个节点。
     *
     * @param run      所属运行实例
     * @param node     本次执行的冻结节点
     * @param taskText 组装好的节点输入正文
     */
    public AgentFlowNodeResult execute(WorkflowRunVO run, WorkflowNodeRunVO node, String taskText) {
        AgentVO agent = agentService.findById(node.agentId()).getData();
        if (agent == null) {
            return failed("节点绑定的 Agent 不存在: " + node.agentId(), null, 0L);
        }
        long startedAt = System.currentTimeMillis();
        AgentRequest request;
        try {
            request = requestFactory.build(run, node, agent, taskText);
        } catch (RuntimeException error) {
            log.warn("节点执行请求组装失败: runId={}, node={}, reason={}", run.id(), node.title(), error.toString());
            return failed("节点执行请求组装失败: " + error.getMessage(), agent.getModelId(), 0L);
        }
        Execution created;
        try {
            created = subAgent.createExecution(request);
        } catch (RuntimeException error) {
            log.warn("节点执行未能建立: runId={}, node={}", run.id(), node.title(), error);
            return failed("节点执行未能建立: " + error.getMessage(), agent.getModelId(), 0L);
        }
        Execution finished;
        try {
            finished = subAgent.execute(created);
        } catch (RuntimeException error) {
            registry.forceRelease(created.getId());
            log.warn("节点执行失败: runId={}, node={}", run.id(), node.title(), error);
            // 框架入口与 loop 内的失败已自行落终态，这里只把原因带回去，不再重复收口。
            return failed("节点执行失败: " + error.getMessage(), agent.getModelId(),
                    System.currentTimeMillis() - startedAt);
        } catch (Error error) {
            registry.forceRelease(created.getId());
            throw error;
        }
        long durationMs = System.currentTimeMillis() - startedAt;
        TokenInfo usage = TokenInfo.from(finished.getTokenUsage());
        long inputTokens = toLong(usage == null ? null : usage.inputTokenCount());
        long outputTokens = toLong(usage == null ? null : usage.outputTokenCount());
        String output = outputText(finished);
        String evidence = evidenceSummary(finished.getId());
        return switch (finished.getExecutionState()) {
            case COMPLETED -> new AgentFlowNodeResult(true, output, null, inputTokens, outputTokens,
                    durationMs, agent.getModelId(), evidence);
            case SUSPENDED -> new AgentFlowNodeResult(false, output, "节点执行需人工审批而挂起，挂起续跑尚未接入",
                    inputTokens, outputTokens, durationMs, agent.getModelId(), evidence);
            case CANCELLED -> new AgentFlowNodeResult(false, output, "节点执行被取消",
                    inputTokens, outputTokens, durationMs, agent.getModelId(), evidence);
            default -> new AgentFlowNodeResult(false, output, failureText(finished),
                    inputTokens, outputTokens, durationMs, agent.getModelId(), evidence);
        };
    }

    private AgentFlowNodeResult failed(String errMsg, Long modelId, long durationMs) {
        return new AgentFlowNodeResult(false, null, errMsg, 0L, 0L, durationMs, modelId, "无工具调用记录");
    }

    private static String failureText(Execution execution) {
        String message = execution.getErrorMessage();
        return message == null || message.isBlank() ? "节点执行失败" : message;
    }

    /** 只取最终答复正文：停在工具轮次时的中间回复不是交付物。 */
    private static String outputText(Execution execution) {
        AiMessageEntity reply = execution.getAiMessage();
        if (reply == null) {
            return null;
        }
        boolean endedOnToolCall = reply.getToolCalls() != null && !reply.getToolCalls().isEmpty();
        return endedOnToolCall ? null : reply.text();
    }

    /**
     * 客观工具事实摘要：这一轮真实改过哪些文件、跑过哪些命令与真实退出码。
     *
     * <p>只读裁判判「做到了没有」不能只看模型自己写的完工报告，这两个列表是模型改写不了的证据面。
     * 取不到工具行时如实写「无工具调用记录」，不拿正文里的话冒充实测事实。</p>
     */
    private String evidenceSummary(String executionId) {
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

    private static long toLong(Integer value) {
        return value == null ? 0L : value.longValue();
    }

    private static String cap(String value) {
        if (value == null) {
            return "";
        }
        String flat = value.strip().replaceAll("\\s+", " ");
        return flat.length() <= EXCERPT_CHARS ? flat : flat.substring(0, EXCERPT_CHARS) + "…";
    }
}
