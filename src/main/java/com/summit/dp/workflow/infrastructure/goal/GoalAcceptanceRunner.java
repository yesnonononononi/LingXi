package com.summit.dp.workflow.infrastructure.goal;

import com.summit.core.agent.Execution;
import com.summit.core.runtime.OutputRetention;
import com.summit.core.runtime.workspace.CommandRequest;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.runtime.workspace.WorkspaceCommands;
import com.summit.dp.workflow.application.decision.ApprovalWorkspaceResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;

/**
 * 执行目标验收命令。
 *
 * <p>判定必须落在确定性证据上：退出码为 0 才算达成，不看模型自述。
 * 命令只来自目标配置，绝不接受模型现场拼的字符串——否则等于给模型开了一条
 * 绕过审批策略的后门。</p>
 */
@Component
@RequiredArgsConstructor
public class GoalAcceptanceRunner {

    /** 单次验收的硬上限：长阻塞点在执行线程上，没有中途取消检查点。 */
    private static final long TIMEOUT_SECONDS = 600L;

    /** 回灌给模型的输出上限，超出只留尾巴，避免每轮把整段构建日志重复计费。 */
    private static final long MAX_OUTPUT_CHARS = 4_000L;

    private final ApprovalWorkspaceResolver workspaces;

    /** 判定结果：是否通过 + 给模型看的失败摘要。 */
    public record Acceptance(boolean passed, String gap) { }

    public Acceptance run(Execution execution, String command) {
        Workspace workspace;
        try {
            workspace = workspaces.resolve(execution);
        } catch (RuntimeException failure) {
            return new Acceptance(false, "验收命令无法执行：工作空间解析失败（" + failure.getMessage() + "）");
        }
        if (workspace == null) {
            return new Acceptance(false, "验收命令无法执行：当前执行没有关联工作空间");
        }
        try {
            WorkspaceCommands.CommandResult result = workspace.bridge().commands().execute(
                    CommandRequest.builder(command)
                            .workDir(workspace.workDir())
                            .charset(workspace.runtimeEnvironment().charset())
                            .timeout(Duration.ofSeconds(TIMEOUT_SECONDS))
                            .maxOutputChars(MAX_OUTPUT_CHARS)
                            .outputRetention(OutputRetention.tail())
                            .build());
            if (result.timedOut()) {
                return new Acceptance(false, "验收命令超过 " + TIMEOUT_SECONDS + " 秒仍未结束，已终止");
            }
            if (result.isSuccess()) {
                return new Acceptance(true, null);
            }
            return new Acceptance(false, "验收命令退出码 " + result.exitCode() + "：\n" + result.output());
        } catch (InterruptedException interrupted) {
            // 打断来自框架停止执行：保留标记，交由上层按取消处理，不伪装成普通失败。
            Thread.currentThread().interrupt();
            return new Acceptance(false, "验收命令被中断");
        } catch (IOException failure) {
            return new Acceptance(false, "验收命令无法启动：" + failure.getMessage());
        }
    }
}
