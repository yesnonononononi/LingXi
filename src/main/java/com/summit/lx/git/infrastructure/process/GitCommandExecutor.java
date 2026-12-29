package com.summit.lx.git.infrastructure.process;

import com.summit.core.runtime.ProcessCommand;
import com.summit.core.runtime.ProcessRunner;
import com.summit.core.runtime.workspace.WorkspaceCommands.CommandResult;
import com.summit.lx.shared.exception.ClientException;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 后端唯一的 git 子进程入口：解析可执行文件、装配固定参数与环境、落实超时，再交给框架进程层执行。
 *
 * <p>所有 git 调用都经这里，因此三条约束只在一处成立，调用方无法漏掉：</p>
 * <ul>
 *   <li>{@code GIT_TERMINAL_PROMPT=0}：git 绝不会停下来等交互式凭据，否则后端线程被挂死到超时；</li>
 *   <li>{@code -c core.quotepath=false} 与 {@code LC_ALL=C}：中文路径不转义、文案不随系统语言漂移；</li>
 *   <li>套件运行时把其目录前置进 PATH：git 拉起的辅助程序与动态库才找得到。</li>
 * </ul>
 */
@Component
public class GitCommandExecutor {

    /** 单次调用保留的输出上限：diff / log 可能很大，超出即截断并在结果上标注。 */
    private static final long MAX_OUTPUT_CHARS = 4L * 1024 * 1024;

    private final GitExecutableResolver resolver;

    public GitCommandExecutor(GitExecutableResolver resolver) {
        this.resolver = resolver;
    }

    /**
     * 执行一条 git 命令，无论成败都返回结果。
     *
     * @param command 参数、工作目录与超时
     * @return 退出码、合并输出与截断/超时标记
     * @throws ClientException git 无法启动（未安装、可执行文件不可用）或执行被中断
     */
    public GitCommandResult execute(GitCommand command) {
        GitExecutableResolver.ResolvedGit git = resolver.resolve();
        List<String> argv = new ArrayList<>(command.args().size() + 3);
        argv.add(git.executable().toString());
        argv.add("-c");
        argv.add("core.quotepath=false");
        argv.addAll(command.args());

        ProcessCommand process = ProcessCommand.builder(argv)
                .workDir(command.workDir().toString())
                .charset(StandardCharsets.UTF_8)
                .timeout(command.timeout())
                .maxOutputChars(MAX_OUTPUT_CHARS)
                .environment(environment(git))
                .build();
        try {
            CommandResult result = ProcessRunner.run(process);
            return new GitCommandResult(result.exitCode(), result.output(), result.truncated(), result.timedOut());
        } catch (IOException failure) {
            throw new ClientException("Git 命令无法启动: " + failure.getMessage(), failure);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ClientException("Git 命令被中断", interrupted);
        }
    }

    /**
     * 执行一条必须成功的 git 命令。
     *
     * @param command 参数、工作目录与超时
     * @return 合并后的输出
     * @throws ClientException 命令失败，消息为 git 自身的输出
     */
    public String executeOrThrow(GitCommand command) {
        GitCommandResult result = execute(command);
        if (!result.isSuccess()) {
            throw new ClientException(result.failureReason());
        }
        return result.output();
    }

    /** 子进程环境：在继承环境之上覆盖固定变量，套件运行时另把其目录前置进 PATH。 */
    private Map<String, String> environment(GitExecutableResolver.ResolvedGit git) {
        Map<String, String> environment = new LinkedHashMap<>();
        environment.put("GIT_TERMINAL_PROMPT", "0");
        environment.put("LC_ALL", "C");
        if (!git.pathPrefixes().isEmpty()) {
            StringBuilder path = new StringBuilder();
            for (Path prefix : git.pathPrefixes()) {
                path.append(prefix).append(File.pathSeparator);
            }
            environment.put("PATH", path + inheritedPath());
        }
        return environment;
    }

    /** 读取当前进程继承到的 PATH：Windows 上的键名常写作 {@code Path}。 */
    private String inheritedPath() {
        String direct = System.getenv("PATH");
        if (direct != null) {
            return direct;
        }
        for (Map.Entry<String, String> entry : System.getenv().entrySet()) {
            if ("PATH".equalsIgnoreCase(entry.getKey())) {
                return entry.getValue();
            }
        }
        return "";
    }
}
