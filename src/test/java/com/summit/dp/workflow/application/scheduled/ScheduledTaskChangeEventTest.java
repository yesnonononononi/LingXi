package com.summit.dp.workflow.application.scheduled;

import com.summit.dp.shared.event.ScheduledTaskChangedEvent;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.chat.ChatInputRules;
import com.summit.dp.workflow.domain.scheduled.model.FixedIntervalSchedule;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTask;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskStatus;
import com.summit.dp.workflow.domain.scheduled.repo.ScheduledTaskRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.*;

/**
 * 任务定义变更事件：每个会改定义的入口都必须推一次，否则界面上的列表永远停在打开那一刻。
 *
 * <p>只锁「动作码与任务 ID」：漏挂一个入口（例如只给 create 加、忘了 pause）就会红。</p>
 */
class ScheduledTaskChangeEventTest {

    private final ScheduledTaskRepository repository = mock(ScheduledTaskRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ScheduledTaskService service = new ScheduledTaskService(repository,
            mock(ScheduledTaskAttachmentStore.class),
            mock(com.summit.dp.session.application.service.SessionService.class),
            mock(com.summit.dp.workspace.application.policy.WorkspaceDirResolver.class),
            mock(com.summit.dp.model.application.service.ModelService.class),
            mock(com.summit.dp.agent.application.service.AgentService.class),
            new ChatInputRules(4000), events);

    @Test
    @DisplayName("创建任务：推 CREATED，带任务 ID 与名称")
    void createPublishesCreated() {
        service.create(new ScheduledTaskCommand("巡检", "汇总 git 状态", null, null, null,
                "DELEGATED_APPROVAL", "FIXED_INTERVAL", 300_000L, null, null, 10, null, 0, false));

        ScheduledTaskChangedEvent event = published();
        assertEquals(ScheduledTaskChangedEvent.CREATED, event.action());
        assertEquals("巡检", event.taskTitle());
        assertNotNull(event.taskId());
    }

    @Test
    @DisplayName("暂停推 PAUSED、恢复推 RESUMED，两者都不能漏")
    void pauseAndResumePublishTheirOwnActions() {
        when(repository.findById(7L)).thenReturn(Optional.of(activeTask()));

        service.pause(7L);
        assertEquals(ScheduledTaskChangedEvent.PAUSED, published().action());

        clearInvocations(events);
        service.resume(7L, false);
        assertEquals(ScheduledTaskChangedEvent.RESUMED, published().action());
    }

    @Test
    @DisplayName("删除推 DELETED，名称取自删除前的那份快照")
    void deletePublishesDeletedWithTitle() {
        when(repository.findById(7L)).thenReturn(Optional.of(activeTask()));

        service.delete(7L);

        ScheduledTaskChangedEvent event = published();
        assertEquals(ScheduledTaskChangedEvent.DELETED, event.action());
        assertEquals("巡检", event.taskTitle());
        verify(repository).deleteById(7L);
    }

    @Test
    @DisplayName("编辑推 UPDATED")
    void updatePublishesUpdated() {
        when(repository.findById(7L)).thenReturn(Optional.of(activeTask()));

        service.update(7L, new ScheduledTaskCommand("巡检", "换成汇总 TODO", null, null, null,
                "DELEGATED_APPROVAL", "FIXED_INTERVAL", 600_000L, null, null, 10, null, 0, false));

        assertEquals(ScheduledTaskChangedEvent.UPDATED, published().action());
    }

    private ScheduledTaskChangedEvent published() {
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(events, atLeastOnce()).publishEvent(captor.capture());
        return captor.getAllValues().stream()
                .filter(ScheduledTaskChangedEvent.class::isInstance)
                .map(ScheduledTaskChangedEvent.class::cast)
                .findFirst()
                .orElseThrow(() -> new AssertionError("没有推送任务变更事件: " + captor.getAllValues()));
    }

    private static ScheduledTask activeTask() {
        return ScheduledTask.builder()
                .id(7L).title("巡检").inputText("汇总 git 状态")
                .schedule(new FixedIntervalSchedule(300_000L))
                .permissionMode(AgentPermissionMode.DELEGATED_APPROVAL)
                .status(ScheduledTaskStatus.ACTIVE)
                .build();
    }
}

