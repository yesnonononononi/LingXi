package com.summit.dp.workflow.application.scheduled;

import com.summit.dp.agent.application.service.AgentService;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.chat.ChatInputRules;
import com.summit.dp.workflow.domain.scheduled.model.FixedIntervalSchedule;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTask;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskStatus;
import com.summit.dp.workflow.domain.scheduled.repo.ScheduledTaskRepository;
import com.summit.dp.workspace.application.service.WorkspaceService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * 定时任务删除的级联口径：审计会话只挂在这个任务上（侧栏按 {@code source} 屏蔽），
 * 任务一删就再没有入口能打开它们，因此必须随任务一起删掉，且顺序在任务行之前。
 */
class ScheduledTaskDeletionCascadeTest {

    private final ScheduledTaskRepository repository = mock(ScheduledTaskRepository.class);
    private final ScheduledTaskAttachmentStore attachmentStore = mock(ScheduledTaskAttachmentStore.class);
    private final SessionService sessionService = mock(SessionService.class);
    private final ScheduledTaskService service = new ScheduledTaskService(repository,
            attachmentStore,
            sessionService,
            mock(com.summit.dp.workspace.application.policy.WorkspaceDirResolver.class),
            mock(ModelService.class),
            mock(AgentService.class),
            new ChatInputRules(4000),
            mock(ApplicationEventPublisher.class));

    @Test
    @DisplayName("删除任务：先删它派生的审计会话，再删任务行与磁盘附件")
    void deleteCascadesAuditSessions() {
        when(repository.findById(7L)).thenReturn(Optional.of(task(7L, null)));

        service.delete(7L);

        InOrder order = inOrder(sessionService, repository, attachmentStore);
        order.verify(sessionService).deleteByScheduledTask(7L);
        order.verify(repository).deleteById(7L);
        order.verify(attachmentStore).deleteTask(7L);
    }

    @Test
    @DisplayName("本轮还在跑：拒绝删除，会话与任务行都不动")
    void runningTaskRejectsDeletion() {
        when(repository.findById(8L)).thenReturn(Optional.of(task(8L, 900L)));

        assertThrows(ClientException.class, () -> service.delete(8L));

        verifyNoInteractions(sessionService, attachmentStore);
        verify(repository, never()).deleteById(anyLong());
    }

    private static ScheduledTask task(long id, Long currentExecutionId) {
        return ScheduledTask.builder()
                .id(id).title("巡检").inputText("汇总 git 状态")
                .schedule(new FixedIntervalSchedule(300_000L))
                .permissionMode(AgentPermissionMode.DELEGATED_APPROVAL)
                .status(ScheduledTaskStatus.ACTIVE)
                .currentExecutionId(currentExecutionId)
                .build();
    }
}
