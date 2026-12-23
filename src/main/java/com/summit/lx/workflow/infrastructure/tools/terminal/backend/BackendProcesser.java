package com.summit.lx.workflow.infrastructure.tools.terminal.backend;

import cn.hutool.core.util.IdUtil;
import com.summit.core.runtime.CommandHandler;
import com.summit.core.runtime.OutputBudget;
import com.summit.core.runtime.workspace.CommandRequest;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.task.domain.model.Task;
import com.summit.lx.task.domain.model.Task.TaskStatus;
import com.summit.lx.task.domain.repository.TaskRepository;
import com.summit.lx.turn.domain.model.ChatTurn;
import com.summit.lx.turn.domain.repo.ChatTurnRepository;
import com.summit.lx.workflow.infrastructure.tools.terminal.output.TerminalOutputFormatter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Objects;

/** 先保存任务身份，再启动命令，失败时保留可查询的执行事实。 */
@Component
@RequiredArgsConstructor
public class BackendProcesser {
    private final TaskRepository repository;
    private final ChatTurnRepository turns;
    private final BackendProcessManager manager;
    private final BackgroundTaskCompletion completion;

    /**
     * 一次后台命令登记：任务的归属身份 + 要执行的命令。
     *
     * @param sessionId   会话标识，查询与停止都按它鉴权
     * @param turnId      所属轮次，必须属于 {@code sessionId}
     * @param executionId 所属执行，必须为正数
     * @param intention   用途说明，展示在任务列表；可为 {@code null}
     * @param workspace   执行环境，命令的解释器、工作目录与沙箱都取自它
     * @param command     命令文本与执行策略（shell、工作目录、字符集、时限、输出预算）
     */
    public record Submission(long sessionId, long turnId, long executionId, String intention,
                             Workspace workspace, CommandRequest command) {
    }

    /**
     * 登记并启动一条后台命令。
     *
     * <p>顺序不可交换：先落库任务身份，再启动进程，最后登记句柄。启动失败时任务以 FAILED/LOST
     * 落定，调用方拿到的异常与任务记录同时存在，不会出现「进程没了、也查不到」。</p>
     *
     * @param submission 任务归属与要执行的命令
     * @return 后台任务标识，可用于 manage_command 查询与停止
     * @throws IOException          命令无法启动
     * @throws InterruptedException 准备命令时被中断；已启动的进程会先被停止
     */
    public Long submit(Submission submission) throws IOException, InterruptedException {
        Objects.requireNonNull(submission, "submission must not be null");
        CommandRequest command = submission.command();
        throwIf(command == null, "后台命令不能为空");
        throwIf(submission.intention() != null && submission.intention().length() > Task.MAX_INTENTION,
                "后台任务用途不能超过 " + Task.MAX_INTENTION + " 字符");
        throwIf(submission.workspace() == null, "后台任务缺少执行环境");
        throwIf(submission.executionId() <= 0, "后台任务缺少有效执行标识");

        ChatTurn turn = turns.findById(submission.turnId()).orElseThrow(ClientException::new);
        throwIf(!Objects.equals(turn.getSessionId(), submission.sessionId()), "轮次不属于当前会话");

        Task task = Task.builder().id(IdUtil.getSnowflakeNextId())
                .sessionId(submission.sessionId()).turnId(submission.turnId())
                .executionId(submission.executionId())
                .command(command.command()).intention(submission.intention()).build();
        repository.save(task);
        manager.notifyTaskChanged(task);

        CommandHandler handle = null;
        BackgroundTaskOutputSink output = manager.openOutputStream(task);
        try {
            // 后台任务保留输出的上限由任务域字符上限定义，超限时采用首 20% + 尾 80% 保留策略；
            // 同时以增量形式推给界面，快照仍留给 manage_command。
            long charLimit = command.outputBudget() instanceof OutputBudget.Chars chars
                    ? Math.min(chars.maxChars(), Task.MAX_OUTPUT)
                    : Task.MAX_OUTPUT;
            handle = submission.workspace().bridge().commands()
                    .startCommand(command
                            .withOutputBudget(OutputBudget.chars(charLimit))
                            .withOutputRetention(TerminalOutputFormatter.TERMINAL_RETENTION)
                            .withOutputListener(output));
            manager.registerBackendProcess(new BackendProcess(task, handle));
            return task.getId();
        } catch (IOException | InterruptedException | RuntimeException failure) {
            boolean stopped = true;
            if (handle != null) {
                try { handle.stop(); }
                catch (Exception cleanup) {
                    stopped = false;
                    failure.addSuppressed(cleanup);
                    if (cleanup instanceof InterruptedException) Thread.currentThread().interrupt();
                }
            }
            manager.closeOutputStream(task.getId());
            task.finish(stopped ? TaskStatus.FAILED : TaskStatus.LOST,
                    "后台任务启动登记失败：" + failure.getMessage(), null, false);
            completion.save(task);
            manager.notifyTaskChanged(task);
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            throw failure;
        }
    }

    private void throwIf(boolean condition, String err) { if (condition) throw new ClientException(err); }
}
