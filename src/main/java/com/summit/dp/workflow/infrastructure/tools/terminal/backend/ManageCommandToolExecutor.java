package com.summit.dp.workflow.infrastructure.tools.terminal.backend;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.compact.Tokenizer;
import com.summit.core.tool.*;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.task.application.vo.TaskVO;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.dp.workflow.infrastructure.tools.terminal.output.TerminalOutputFormatter;
import com.summit.runtime.conversation.DefaultTokenizer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** 查询与停止始终使用发起工具调用的会话身份。 */
@Component
@Tool(
    id = ToolCatalog.MANAGE_COMMAND,
    name = ToolCatalog.MANAGE_COMMAND,
    executor = ManageCommandToolExecutor.class,
    description = "Manage background commands in the current session. This is the only way to obtain a background task's result: nothing is pushed to you when a task ends. List returns task summaries. Snapshot returns current output immediately. Read waits for completion up to the tool timeout and returns the final status, output and exit code; interrupting the wait does not stop the task. Stop waits for confirmed termination.",
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "action", value = @Value(
                type = ValueType.STRING,
                stringValue = @StringValue(enums = {"list", "read", "stop", "snapshot"}))),
            @ToolProperty(key = "taskId", value = @Value(
                type = ValueType.STRING,
                description = "Exact taskId returned by execute_command; required for read, snapshot and stop."))
        },
        required = {"action"}),
    concurrentPolicy = ConcurrentPolicy.SERIAL,
    hasSideEffects = true,
    maxOutput = 55_000,
    truncationMode = OutputTruncationMode.HEAD_TAIL,
    timeout = 300_000L)
public class ManageCommandToolExecutor implements ToolExecutor {

    /** 给模型读取后台任务正文时的默认 token 预算，与前台命令输出预算保持一致。 */
    private static final int BACKGROUND_OUTPUT_TOKEN_BUDGET = 10_000;

    private final ObjectMapper mapper;
    private final BackendProcessManager manager;
    private final Tokenizer tokenizer;

    @Autowired
    public ManageCommandToolExecutor(ObjectMapper mapper, BackendProcessManager manager, Tokenizer tokenizer) {
        this.mapper = mapper;
        this.manager = manager;
        this.tokenizer = tokenizer == null ? new DefaultTokenizer() : tokenizer;
    }

    /** 兼容未注入 {@link Tokenizer} 的测试构造方式。 */
    public ManageCommandToolExecutor(ObjectMapper mapper, BackendProcessManager manager) {
        this(mapper, manager, new DefaultTokenizer());
    }

    @Override public boolean requiresWorkspace() { return false; }

    @Override public ToolExecuteResult execute(ToolExecution execution) {
        try {
            Request request = ToolArgumentReader.read(execution.getArgs(), Request.class);
            Long sessionId = ExecutionAttributes.readLong(execution.getAttributes(), ExecutionAttributes.SESSION_ID);
            throwIf(sessionId == null, "Background task operation is missing session ID");
            throwIf(request == null || request.action() == null, "Background task action is required");
            Object result;
            if ("list".equals(request.action())) result = manager.listTasks(sessionId);
            else {
                throwIf(request.taskId() == null || request.taskId() <= 0, "taskId is required and must be a positive integer");
                result = switch (request.action()) {
                    case "snapshot" -> manager.read(sessionId, request.taskId(), false);
                    case "stop" -> manager.stop(sessionId, request.taskId());
                    case "read" -> manager.read(sessionId, request.taskId(), true);
                    default -> throw new ClientException("Background task action only supports list, read, snapshot, or stop");
                };
            }
            if (result instanceof TaskVO view) {
                return serializeTaskView(view, execution);
            }
            return ToolExecuteResult.success(mapper.writeValueAsString(result));
        } catch (Exception failure) { return ToolExecuteResult.err("Background task operation failed: " + failure.getMessage()); }
    }

    private ToolExecuteResult serializeTaskView(TaskVO view, ToolExecution execution) throws Exception {
        ToolDefinition<?> definition = execution.getToolDefinition();
        int toolLimit = definition == null ? 55_000 : Math.max(1, definition.maxOutput());
        OutputTruncation truncation = definition == null ? OutputTruncation.HEAD_TAIL : definition.outputTruncation();
        int bodyBudget = Math.min(BACKGROUND_OUTPUT_TOKEN_BUDGET, toolLimit);

        boolean hasOutput = view.getOutput() != null && !view.getOutput().isEmpty();
        boolean clippedOutput = false;
        if (hasOutput || view.isTruncated()) {
            TerminalOutputFormatter.FormattedTerminalOutput formatted = TerminalOutputFormatter.truncateBody(
                    tokenizer, view.getOutput(), view.isTruncated(), bodyBudget, truncation);
            view.setOutput(formatted.text());
            view.setTruncated(formatted.truncated());
            clippedOutput = formatted.truncated();
        }

        String json = mapper.writeValueAsString(view);
        // 若工具本身设置了极小 maxOutput（如测试场景），或转义字符膨胀导致 JSON 整体超限，
        // 在此处继续收紧 output 字段而非放任外层拦截器把 JSON 截成半个对象。
        int pass = 0;
        while (tokenizer.countText(json) > toolLimit && hasOutput && pass < 4) {
            int excess = tokenizer.countText(json) - toolLimit + 16;
            int currentOutputTokens = tokenizer.countText(view.getOutput());
            int nextBudget = Math.max(1, currentOutputTokens - excess);
            if (nextBudget >= currentOutputTokens) {
                nextBudget = Math.max(1, currentOutputTokens / 2);
            }
            TerminalOutputFormatter.FormattedTerminalOutput shrunk = TerminalOutputFormatter.truncateBody(
                    tokenizer, view.getOutput(), true, nextBudget, truncation);
            view.setOutput(shrunk.text());
            view.setTruncated(true);
            clippedOutput = true;
            json = mapper.writeValueAsString(view);
            pass++;
        }

        return ToolExecuteResult.builder()
                .code(1)
                .toolResultType(ToolResultType.NORMAL)
                .toolOutput(json)
                .outputTruncated(clippedOutput)
                .build();
    }

    public record Request(String action, @JsonAlias("task_id") Long taskId) { }
    private void throwIf(boolean condition, String err) { if (condition) throw new ClientException(err); }
}
