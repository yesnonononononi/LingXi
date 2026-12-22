package com.summit.dp.workflow.application.scheduled;

import com.summit.core.agent.Image;
import com.summit.dp.shared.model.WorkspaceType;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.workflow.application.chat.ChatCommand;
import com.summit.dp.workflow.application.chat.ExecutionOverrides;
import com.summit.dp.workflow.application.chat.RequestPreparer;
import com.summit.dp.workflow.application.chat.RuntimeContext;
import com.summit.dp.workflow.application.image.ModelImageEncoder;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTask;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskAttachment;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 把一次定时任务运行翻译成一次聊天请求：图片取任务附件、档位取任务配置、工作区强制本地且不开沙箱。
 *
 * <p>单独成类的原因：这段逻辑原先长在派发器里，和「扫表、抢占、结算」混在一起，
 * 导致看派发器的人分不清哪些是调度职责、哪些是请求装配职责。</p>
 */
@Component
@RequiredArgsConstructor
public class ScheduledTaskRunPreparer {

    private final ScheduledTaskAttachmentStore attachmentStore;
    private final RequestPreparer requestPreparer;

    /**
     * @param executionId 已抢占的执行标识，直接作为本次执行的 id 下传，保证与抢占登记的是同一个值
     */
    public PreparedRun prepare(ScheduledTask task, long sessionId, String executionId) {
        ChatCommand command = new ChatCommand(
                task.getInputText(),
                sessionId,
                task.getModelId(),
                task.getCwd(),
                null,
                task.getAgentId(),
                SubmitMode.AUTO,
                List.of(),
                List.of(),
                "sched:" + task.getId() + ":" + executionId
        );
        ExecutionOverrides overrides = new ExecutionOverrides(
                task.getPermissionMode(),
                task.getCwd() != null && !task.getCwd().isBlank() ? WorkspaceType.LOCAL : WorkspaceType.NONE,
                true,
                task.getId()
        );
        RuntimeContext context = requestPreparer.prepareForScheduled(command, loadImages(task), overrides, executionId);
        return new PreparedRun(context, command.commandId());
    }

    /** 装配结果：受理时要用命令身份做轮次归属，不能只用执行标识代替。 */
    public record PreparedRun(RuntimeContext context, String commandId) {
    }

    private List<Image> loadImages(ScheduledTask task) {
        List<ScheduledTaskAttachment> stored = task.getAttachments();
        if (stored == null || stored.isEmpty()) {
            return List.of();
        }
        List<Image> images = new ArrayList<>(stored.size());
        for (ScheduledTaskAttachment attachment : stored) {
            images.add(ModelImageEncoder.encode(attachmentStore.read(attachment), attachment.mime()));
        }
        return images;
    }
}
