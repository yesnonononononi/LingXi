package com.summit.lx.workflow.infrastructure.harness;

import com.summit.core.runtime.ProcessCommand;
import com.summit.core.runtime.ProcessRunner;
import com.summit.core.runtime.workspace.WorkspaceCommands.CommandResult;
import com.summit.lx.shared.host.HostProcessRequest;
import com.summit.lx.shared.host.HostProcessResult;
import com.summit.lx.shared.host.HostProcessRunner;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 宿主进程端口的框架适配：把业务侧请求交给框架进程层执行。
 *
 * <p>选它而不是各处手写 {@code ProcessBuilder} 的原因都在框架层：输出由它流式读完
 * （子进程把管道填满也不会卡住），超时后连同子进程树一起停掉。业务模块只认
 * {@link HostProcessRunner}，框架运行时对象只在工作流层出现（架构门禁要求）。</p>
 */
@Component
public class FrameworkHostProcessRunner implements HostProcessRunner {

    @Override
    public HostProcessResult run(HostProcessRequest request) throws IOException, InterruptedException {
        ProcessCommand.Builder builder = ProcessCommand.builder(request.command())
                .charset(StandardCharsets.UTF_8)
                .timeout(request.timeout())
                .maxOutputChars(request.maxOutputChars());
        if (request.workDir() != null) {
            builder.workDir(request.workDir().toString());
        }
        if (!request.environment().isEmpty()) {
            builder.environment(request.environment());
        }
        CommandResult result = ProcessRunner.run(builder.build());
        return new HostProcessResult(result.exitCode(), result.output(), result.truncated(), result.timedOut());
    }
}
