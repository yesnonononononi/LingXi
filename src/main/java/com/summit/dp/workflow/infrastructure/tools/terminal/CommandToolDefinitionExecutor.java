package com.summit.dp.workflow.infrastructure.tools.terminal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.compact.Tokenizer;
import com.summit.core.runtime.OutputBudget;
import com.summit.core.runtime.OutputRetention;
import com.summit.core.runtime.workspace.CommandRequest;
import com.summit.core.runtime.workspace.ShellType;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.runtime.workspace.WorkspaceCommands;
import com.summit.core.tool.*;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.execution.ExecutionEventMetadata;
import com.summit.dp.sandbox_security.application.TerminalSecurityPolicy;
import com.summit.dp.sandbox_security.domain.model.SecurityAction;
import com.summit.dp.sandbox_security.domain.model.SecurityDecision;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.task.domain.model.Task;
import com.summit.dp.toolcall.domain.model.ToolCallKeys;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.shared.model.AgentPermissionMode;
import com.summit.dp.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.dp.workflow.infrastructure.tools.arguments.ExecuteCommandRequest;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentException;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.dp.workflow.infrastructure.tools.config.properties.CommandToolProperties;
import com.summit.dp.workflow.infrastructure.tools.terminal.backend.BackendProcesser;
import com.summit.dp.workflow.infrastructure.tools.terminal.output.MergedOutputSink;
import com.summit.dp.workflow.infrastructure.tools.terminal.output.TerminalOutputBroadcaster;
import com.summit.dp.workflow.infrastructure.tools.terminal.output.TerminalOutputFormatter;
import com.summit.runtime.conversation.DefaultTokenizer;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@Getter
@Component
@Tool(
    id = ToolCatalog.EXECUTE_COMMAND,
    name = ToolCatalog.EXECUTE_COMMAND,
    executor = CommandToolDefinitionExecutor.class,
    description = """
        Execute a terminal command in the assigned workspace environment.
        Before writing command, explicitly set shell on every call, including calls in the same batch. Each call starts a fresh process: it does not inherit shell selection or directory changes from previous calls. Repeat shell and any needed directory change in each call.
        On Windows, prefer shell=pwsh for PowerShell scripts; use shell=powershell for Windows PowerShell. PowerShell statement separators (;), $variables, Set-Location and PowerShell pipelines require one of these shells. Use shell=cmd for CMD syntax such as cd /d, %VARIABLE% and CMD command chains. Do not mix CMD and PowerShell syntax: ; is not a CMD statement separator.
        Set shell to cmd, pwsh or powershell on Windows, or bash, sh or pwsh on Linux. If shell is omitted, the workspace default applies (cmd on Windows, bash on Linux), NOT the shell from the previous call or your interactive terminal; explicitly select shell for new calls. The runtime does not infer the interpreter from command text. JavaScript inside a quoted node -e argument does not select the outer shell; choose shell for the surrounding cd, separators and quoting.
        If parsing or path syntax fails, first check shell on the failing call before changing paths or embedded JavaScript.
        PowerShell example:
        ```json
        {"shell":"pwsh","command":"Set-Location -LiteralPath 'D:/repo'; node -e \\"console.log(process.cwd())\\"","description":"Inspect the repository working directory"}
        ```
        CMD example:
        ```json
        {"shell":"cmd","command":"cd /d \\"D:/repo\\" && node -e \\"console.log(process.cwd())\\"","description":"Inspect the repository working directory"}
        ```
        The command is handed as-is to the chosen shell inside the same sandbox under the same approvals, timeout, cancellation and permission limits. An unsupported, missing or denied shell fails explicitly; it is never replaced by another shell. Output is decoded as UTF-8 and may be truncated according to the configured maximum.
        Set background=true to return a persisted taskId immediately. Nothing is pushed to you when such a task ends; inspect, wait for or stop it with manage_command, and tell the user it is still running when you do not need the result.
        Always fill description with one short sentence saying why this command is needed: it is displayed to the user next to the command, so make it specific and human-readable instead of repeating the command text.
        """,
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "command", value = @Value(
                type = ValueType.STRING,
                description = "Raw command text for the explicitly selected shell. The runtime does not detect script languages. Match the outer script syntax to shell: PowerShell uses Set-Location and ; while CMD uses cd /d and &&. Quote embedded node -e JavaScript for that shell; semicolons inside its quoted argument are not outer shell separators. Directory changes last only for this call.")),
            @ToolProperty(key = "shell", value = @Value(
                type = ValueType.STRING,
                description = "Explicitly set shell on every call; it is not remembered between calls, including calls in the same batch. Choose pwsh or powershell for PowerShell syntax, cmd for CMD, or bash/sh for POSIX scripts on Linux. Omission uses the workspace default (cmd on Windows, bash on Linux), not the previously selected shell. Unsupported, missing or denied shells fail without fallback.",
                stringValue = @StringValue(enums = {"cmd", "pwsh", "powershell", "bash", "sh", "zsh"}))),
            @ToolProperty(key = "description", value = @Value(
                type = ValueType.STRING,
                description = "One short sentence saying why this command is needed and what it is expected to show. It is shown to the user in the UI next to the command, so make it specific and understandable without reading the command itself.")),
            @ToolProperty(key = "background", value = @Value(
                type = ValueType.BOOLEAN,
                description = "Return a taskId immediately while the command runs in the background; omitted means false. The result is never delivered to you automatically: when your answer depends on it, wait with manage_command read; otherwise say it keeps running. The configured background timeout and the same output limit apply.")),
            @ToolProperty(key = "timeout", value = @Value(
                type = ValueType.INTEGER,
                description = "Foreground execution deadline in seconds; omitted means the calibrated maximum. Only 1 to "
                    + ExecuteCommandRequest.FOREGROUND_TIMEOUT_SECONDS
                    + " are legal; a larger value is capped to that maximum rather than rejected, and the timeout receipt names the seconds actually used. Not applicable to background=true, whose deadline comes from configuration.",
                integerValue = @IntegerValue(minimum = 1)))
        },
        required = {"command", "description"}),
    concurrentPolicy = ConcurrentPolicy.SERIAL,
    hasSideEffects = true,
    maxOutput = 10_000,
    truncationMode = OutputTruncationMode.HEAD_TAIL,
    timeout = ExecuteCommandRequest.FOREGROUND_TOOL_TIMEOUT_MILLIS)
public class CommandToolDefinitionExecutor implements ToolExecutor {

    /**
     * 退出码行的固定语义后缀：回执里的 {@code Exiting code} 是外壳进程的退出码，不是命令成败的结论。
     *
     * <p>cmd/bash 的管道取末段退出码、脚本内的失败会被后续成功语句接走，都会让失败照样报告成 0；
     * 而「有没有管道」只能读命令文本猜（引号、转义还剩更多掩盖写法），所以改成每条回执无条件说明。</p>
     */
    private static final String EXIT_CODE_SEMANTICS =
            " (shell exit code; pipelines and scripts can mask failures)";

    private final ObjectMapper objectMapper;
    private final TerminalSecurityPolicy security;
    private final BackendProcesser background;
    private final CommandToolProperties properties;
    private final TerminalOutputBroadcaster outputBroadcaster;
    private final Tokenizer tokenizer;

    /**
     * 生产装配：注入终端安全策略、后台任务服务、流式输出广播器与 token 估算器。
     */
    @Autowired
    public CommandToolDefinitionExecutor(ObjectMapper objectMapper,
                                         TerminalSecurityPolicy security,
                                         BackendProcesser background,
                                         CommandToolProperties properties,
                                         TerminalOutputBroadcaster outputBroadcaster,
                                         Tokenizer tokenizer) {
        this.objectMapper = objectMapper;
        this.security = security;
        this.background = background;
        this.properties = properties;
        this.outputBroadcaster = outputBroadcaster;
        this.tokenizer = tokenizer == null ? new DefaultTokenizer() : tokenizer;
    }

    /**
     * 兼容历史构造签名：未传 {@link Tokenizer} 时使用默认估算器。
     */
    public CommandToolDefinitionExecutor(ObjectMapper objectMapper,
                                         TerminalSecurityPolicy security,
                                         BackendProcesser background,
                                         CommandToolProperties properties,
                                         TerminalOutputBroadcaster outputBroadcaster) {
        this(objectMapper, security, background, properties, outputBroadcaster, new DefaultTokenizer());
    }

    /**
     * 只装配 JSON 映射：没有安全检查、没有后台服务，用于本地覆盖与 schema 契约测试。
     * 生产装配走 {@link #CommandToolDefinitionExecutor(ObjectMapper, TerminalSecurityPolicy, BackendProcesser, CommandToolProperties, TerminalOutputBroadcaster, Tokenizer)}。
     */
    public CommandToolDefinitionExecutor(ObjectMapper mapper) {
        this(mapper, null, null, new CommandToolProperties(), null, new DefaultTokenizer());
    }

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        ExecuteCommandRequest request = null;
        try {
            // resolve args
            request = resolveArgs(toolExecution);

            if (request.getCommand() == null || request.getCommand().isBlank())
                return ToolExecuteResult.err("command cannot be empty", ToolResultType.NORMAL, buildMetadata(request));

            Workspace workspace = toolExecution.getWorkspace();
            ShellType shellType;
            try {
                // 本次调用实际使用的解释器只解析一次，检查、审批、执行都用它。
                shellType = CommandShell.resolve(request, workspace);
            } catch (IllegalArgumentException unsupported) {
                return ToolExecuteResult.err(unsupported.getMessage(), ToolResultType.NORMAL, buildMetadata(request));
            }
            // 审批后再次执行也走这里，最新禁止规则不能被旧审批绕过。
            AgentPermissionMode permissionMode = AgentPermissionMode.from(toolExecution.getAttributes());
            if (!permissionMode.allowsTerminalTools()) {
                return ToolExecuteResult.err("Terminal commands are prohibited in Read-Only Review mode");
            }
            SecurityDecision decision = security == null ? null : security.evaluate(request.getCommand(), permissionMode);
            if (decision != null && decision.action() == SecurityAction.DENY) {
                return ToolExecuteResult.err(decision.describe());
            }
            if (request.isBackground()) {
                throwIf(background == null, "Background command service is not configured");
                Long sessionId = ExecutionAttributes.readLong(toolExecution.getAttributes(), ExecutionAttributes.SESSION_ID);
                Long turnId = ExecutionEventMetadata.turnId(toolExecution.getEventMetaData());
                throwIf(turnId == null, "Background task is missing turn ID");
                Long executionId = ExecutionIdentity.numericOrNull(toolExecution.getExecutionId());
                throwIf(executionId == null || executionId <= 0, "Background task is missing a valid execution ID");
                throwIf(sessionId == null, "Background task is missing session ID");
                CommandRequest command = commandRequest(request, shellType, workspace,
                        properties.getBackgroundTimeout(), OutputBudget.chars(Task.MAX_OUTPUT),
                        TerminalOutputFormatter.TERMINAL_RETENTION);
                Long taskId = background.submit(new BackendProcesser.Submission(sessionId, turnId, executionId,
                        request.getDescription(), workspace, command));
                // 模型显式声明了 timeout 但走了后台：后台时限是进程寿命口径，与工具调用时限无关，
                // 不能静默丢掉——否则模型会以为自己把默认值改成了 60 秒。
                String message = "Background task registered; results are not pushed automatically—use manage_command to inspect, wait for, or stop it";
                if (request.getTimeout() != null) {
                    message += "; timeout does not apply when background=true—using configured background timeout of "
                            + properties.getBackgroundTimeout().toSeconds() + "s";
                }
                return ToolExecuteResult.success(objectMapper.writeValueAsString(Map.of("taskId", taskId.toString(),
                        "message", message)), ToolResultType.NORMAL, buildMetadata(request));
            }
            int captureTokens = foregroundCaptureTokens(toolExecution.getToolDefinition().maxOutput(), tokenizer);
            return process(commandRequest(request, shellType, workspace,
                    effectiveTimeout(request, toolExecution.getToolDefinition().timeout()),
                    OutputBudget.tokens(captureTokens, tokenizer),
                    TerminalOutputFormatter.TERMINAL_RETENTION), request, workspace, toolExecution);

        } catch (InterruptedException e) {
            // 打断来自框架的停止执行（或工具超时后的 future.cancel）：进程已由 ProcessCoordinator
            // 强杀回收。这里必须保留打断标记并给出「已中断」的明确回执，不能伪装成普通执行失败，
            // 否则上层会把「用户主动停的命令」当成模型该重试的故障。
            Thread.currentThread().interrupt();
            return ToolExecuteResult.err("command interrupted before it completed",
                    ToolResultType.NORMAL, buildMetadata(request));
        } catch (ToolArgumentException e) {
            // 参数不合 schema：回一句能自愈的中文，不把 Java 堆栈丢给模型。
            return ToolExecuteResult.err(e.getMessage(), ToolResultType.NORMAL, buildMetadata(request));
        } catch (Exception e) {
            return ToolExecuteResult.err("tool execute failed : " + e);
        }
    }

    /** 拼一条带语义后缀的退出码行；负数占位（如 {@code -999}）只用于估算预算。 */
    private static String exitCodeLine(int exitCode) {
        return "Exiting code :" + exitCode + EXIT_CODE_SEMANTICS;
    }

    /** 计算扣除尾部退出码回执开销后的前台进程采集 token 预算。 */
    public static int foregroundCaptureTokens(int maxOutputTokens, Tokenizer tokenizer) {
        int maxTokens = Math.max(1, maxOutputTokens);
        int exitReserve = tokenizer.countText("\n" + exitCodeLine(-999)) + 2;
        return Math.max(1, maxTokens - exitReserve);
    }

    /**
     * 把一次调用收敛成框架认的命令请求：命令文本只解析一次 shell，工作目录与字符集取自工作空间，
     * 时限与输出预算由工具定义（前台 token 口径）或后台配置（后台字符口径）给出。
     *
     * @param request   模型下发的参数
     * @param shell     本次调用解析出的解释器
     * @param workspace 目标工作空间
     * @param timeout   本次执行的时限
     * @param budget    本次保留的输出预算（token 或字符口径）
     * @param retention 超限时在进程层的保留策略
     * @return 交给 {@link WorkspaceCommands#execute} 的命令请求
     */
    private CommandRequest commandRequest(ExecuteCommandRequest request, ShellType shell, Workspace workspace,
                                          Duration timeout, OutputBudget budget, OutputRetention retention) {
        return CommandRequest.builder(request.getCommand())
                .shell(shell)
                .workDir(workspace.workDir())
                .charset(workspace.runtimeEnvironment().charset())
                .timeout(timeout)
                .outputBudget(budget)
                .outputRetention(retention)
                .build();
    }

    /**
     * 收口本次前台命令的实际时限：{@code min(模型声明值, 标定上限)}。
     *
     * <p>标定上限由 {@code @Tool.timeout} 减去框架余量算出，因此模型传满分时进程侧仍比框架
     * 硬闸早 {@link ExecuteCommandRequest#TIMEOUT_GUARD_SECONDS} 秒收尾 —— 保住已捕获输出才算拿到了超时现场。</p>
     *
     * @param request     模型下发的参数，其 {@code timeout} 可为 {@code null}
     * @param toolTimeout 本次工具定义声明的注解时限（毫秒，含框架余量）
     * @return 实际生效的时限
     * @throws ToolArgumentException {@code timeout} 小于 1 秒
     */
    public static Duration effectiveTimeout(ExecuteCommandRequest request, long toolTimeout) {
        long ceiling = Math.max(1L, toolTimeout / 1_000L - ExecuteCommandRequest.TIMEOUT_GUARD_SECONDS);
        Integer declared = request.getTimeout();
        if (declared == null) return Duration.ofSeconds(ceiling);
        if (declared < 1) {
            throw new ToolArgumentException("timeout must be an integer >= 1 second; omit to use the default cap of " + ceiling + "s");
        }
        return Duration.ofSeconds(Math.min(declared, ceiling));
    }

    /**
     * 把模型声明值与实际生效值的关系说成一句话；未声明时不咐。
     *
     * @param request 原始参数
     * @param applied 实际生效的时限
     * @return 形如 {@code ( requested 600s, capped at 240s)} 的后缀，或空串
     */
    private String timeoutOrigin(ExecuteCommandRequest request, Duration applied) {
        Integer declared = request.getTimeout();
        if (declared == null) return "";
        long wanted = declared;
        long got = applied.toSeconds();
        return wanted > got
                ? " ( requested " + wanted + "s, capped at " + got + "s)"
                : " ( requested " + wanted + "s)";
    }

    /**
     * 前台执行一条命令并把结果翻译成工具回执。
     *
     * <p>超时、截断、非零退出码的文案都在这里定型：模型只需要知道「失败原因」和「还能怎么做」。</p>
     *
     * <p>运行期间把输出增量推给界面：合并与预算由 {@link MergedOutputSink} 负责，收口必须在
     * 命令结束后立即执行，否则最后一段停留在缓冲区里，界面看不到命令的结尾。</p>
     *
     * @param command   命令请求
     * @param request   原始参数，用于回填意图元数据
     * @param workspace 目标工作空间
     * @return 工具回执
     * @throws IOException          命令无法启动或 I/O 失败
     * @throws InterruptedException 等待过程被中断，进程已由框架回收
     */
    private ToolExecuteResult process(CommandRequest command, ExecuteCommandRequest request, Workspace workspace,
                                      ToolExecution toolExecution)
            throws IOException, InterruptedException {

        MergedOutputSink sink = openOutputStream(command, toolExecution);
        WorkspaceCommands.CommandResult result;
        try {
            // 原始命令连同本次解析出的 shell 交给框架，shell 的启动参数由 ShellType 构造。
            result = workspace.bridge().commands().execute(
                    sink == null ? command : command.withOutputListener(sink));
        } finally {
            if (sink != null) sink.close();
        }

        ToolDefinition<?> definition = toolExecution.getToolDefinition();
        int maxOutputTokens = Math.max(1, definition.maxOutput());
        OutputTruncation truncation = definition.outputTruncation();

        if (result.timedOut()) {
            // 超时不是「跑完了」：不给 commandOutput，前端不会把缺失的退出码误读成 0。
            // 已捕获的输出必须带回：超时现场多在结尾，按首尾保留能兼顾启动上下文与卡死现场。
            String header = "process timeout after "
                    + command.timeout().toSeconds() + 's'
                    + timeoutOrigin(request, command.timeout());
            String footer = "\nPass a smaller timeout if below the cap; for longer commands, use background=true and read results with manage_command";
            StringBuilder receipt = new StringBuilder(header);
            if (result.output() != null && !result.output().isBlank()) {
                int overheadTokens = tokenizer.countText(header + "\n" + footer) + 4;
                TerminalOutputFormatter.FormattedTerminalOutput formatted = TerminalOutputFormatter.truncateBody(
                        tokenizer, result.output(), result.truncated(), maxOutputTokens - overheadTokens, truncation);
                receipt.append('\n').append(formatted.text());
            }
            receipt.append(footer);
            return ToolExecuteResult.err(receipt.toString(), ToolResultType.NORMAL, buildMetadata(request));
        }

        String rawOutput = result.output() == null ? "" : result.output();
        String exitLine = exitCodeLine(result.exitCode());
        int exitOverheadTokens = tokenizer.countText("\n" + exitLine) + 2;
        TerminalOutputFormatter.FormattedTerminalOutput formatted = TerminalOutputFormatter.truncateBody(
                tokenizer, rawOutput, result.truncated(), maxOutputTokens - exitOverheadTokens, truncation);
        String body = formatted.text();
        String processResult = body.isEmpty()
                ? exitLine
                : (body.endsWith("\n") ? body + exitLine : body + "\n" + exitLine);

        // 退出码与截断标记只走工具元数据通道：输出文本是给模型读的，改成 JSON 会让换行变成转义序
        // 列，反而更难读；而退出码到不了前端（ToolExecuteResult.exitCode 只停在框架层）。
        Map<String, Object> metadata = buildMetadata(request, result.exitCode(), formatted.truncated());
        return result.exitCode() == 0
                ? ToolExecuteResult.builder()
                        .code(1)
                        .exitCode(result.exitCode())
                        .toolResultType(ToolResultType.NORMAL)
                        .toolOutput(processResult)
                        .outputTruncated(formatted.truncated())
                        .toolMetaData(metadata)
                        .build()
                : ToolExecuteResult.builder()
                        .code(0)
                        .exitCode(result.exitCode())
                        .toolResultType(ToolResultType.NORMAL)
                        .toolOutput(processResult)
                        .outputTruncated(formatted.truncated())
                        .toolMetaData(metadata)
                        .build();
    }

    /**
     * 为本条前台命令开一条输出流，界面据此增量渲染。
     *
     * <p>没有广播器（测试装配）或拿不到工具身份时返回 {@code null}，调用方按「不流式」处理：
     * 流式只是展示增强，缺它不能让命令执行失败。</p>
     *
     * @param command  命令请求，取其输出预算与界面保持一致
     * @param toolCall 本次工具调用，提供身份与路由用的会话属性
     * @return 输出流，或 {@code null} 表示本次不推送增量
     */
    private MergedOutputSink openOutputStream(CommandRequest command, ToolExecution toolCall) {
        if (outputBroadcaster == null || toolCall.getId() == null || toolCall.getId().isBlank()) {
            return null;
        }
        long uiCharBudget = command.outputBudget() instanceof OutputBudget.Chars chars
                ? Math.min(chars.maxChars(), Task.MAX_OUTPUT)
                : Task.MAX_OUTPUT;
        return new MergedOutputSink(
                (offset, chunk) -> outputBroadcaster.publishOutput(toolCall.getAttributes(),
                        toolCall.getId(), offset, chunk),
                uiCharBudget, MergedOutputSink.DEFAULT_FLUSH_MILLIS);
    }

    /**
     * 工具自声明元数据：意图随返回值进 {@code ToolCallEndEvent.metaData}（与命令级 eventMetaData 合并），
     * 供监听器与前端结构化读取；模型未填时省略键，不放 null 值。
     */
    private Map<String, Object> buildMetadata(ExecuteCommandRequest request) {
        return buildMetadata(request, null, null);
    }

    /**
     * 工具自声明元数据（含命令执行摘要）。
     *
     * <p>两个顺序参数都可为 {@code null}：{@code exitCode} / {@code truncated} 全为 {@code null} 时
     * 不建 {@code commandOutput} 节点，元数据里不会出现半截摘要。</p>
     *
     * @param request   原始参数，用于回填意图元数据
     * @param exitCode  进程退出码；超时等「没跑完」的路径传 {@code null}
     * @param truncated 输出是否被预算截断；同上
     * @return 工具元数据；没有任何可写项时返回空 Map（不是 null）
     */
    private Map<String, Object> buildMetadata(ExecuteCommandRequest request, Integer exitCode, Boolean truncated) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (request != null && request.getDescription() != null && !request.getDescription().isBlank()) {
            metadata.put(ExecuteCommandRequest.META_INTENTION, request.getDescription());
        }
        if (exitCode != null || truncated != null) {
            Map<String, Object> commandOutput = new LinkedHashMap<>();
            if (exitCode != null) {
                commandOutput.put("exitCode", exitCode);
            }
            if (truncated != null) {
                commandOutput.put("truncated", truncated);
            }
            metadata.put(ToolCallKeys.COMMAND_OUTPUT, commandOutput);
        }
        return metadata.isEmpty() ? Map.of() : metadata;
    }

    private ExecuteCommandRequest resolveArgs(ToolExecution toolExecution) {
        return ToolArgumentReader.read(toolExecution.getArgs(), ExecuteCommandRequest.class);
    }

    private void throwIf(boolean condition, String err) { if (condition) throw new ClientException(err); }

}
