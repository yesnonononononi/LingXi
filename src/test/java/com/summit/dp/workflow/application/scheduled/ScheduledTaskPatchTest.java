package com.summit.dp.workflow.application.scheduled;

import com.summit.dp.agent.application.service.AgentService;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.chat.ChatInputRules;
import com.summit.dp.workflow.domain.scheduled.model.CronSchedule;
import com.summit.dp.workflow.domain.scheduled.model.FixedIntervalSchedule;
import com.summit.dp.workflow.domain.scheduled.model.ScheduleSpec;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTask;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskStatus;
import com.summit.dp.workflow.domain.scheduled.repo.ScheduledTaskRepository;
import com.summit.dp.workspace.application.service.WorkspaceService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.time.ZoneId;
import java.util.Optional;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * 补丁式修改的合并口径：{@code null} 一律保持现值，只有在真的换了调度时才动调度参数。
 *
 * <p>这是编辑工具唯一的实质风险面 —— 合并一旦写错，模型「只改个标题」就会把用户配好的
 * 权限档位与调度节奏一起抹掉，而接口仍然返回成功。</p>
 */
class ScheduledTaskPatchTest {

    private final ScheduledTaskRepository repository = mock(ScheduledTaskRepository.class);
    private final ScheduledTaskService service = new ScheduledTaskService(repository,
            mock(ScheduledTaskAttachmentStore.class),
            mock(SessionService.class),
            mock(WorkspaceService.class),
            mock(ModelService.class),
            mock(AgentService.class),
            new ChatInputRules(4000),
            mock(ApplicationEventPublisher.class));

    @Test
    @DisplayName("只改标题：指令、调度、权限档位、重试口径全部沿用现值")
    void titleOnlyKeepsEverythingElse() {
        when(repository.findById(1L)).thenReturn(Optional.of(task(1L, new FixedIntervalSchedule(300_000L))));

        service.patch(1L, patch(b -> b.title("新的巡检名")));

        ScheduledTask saved = capturedUpdate();
        assertEquals("新的巡检名", saved.getTitle());
        assertEquals("汇总 git 状态", saved.getInputText());
        assertEquals(300_000L, ((FixedIntervalSchedule) saved.getSchedule()).intervalMs());
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, saved.getPermissionMode());
        assertEquals(25, saved.getRetryIntervalPercent());
        assertEquals(3, saved.getMaxConsecutiveRetries());
    }

    @Test
    @DisplayName("切 cron：表达式与时区一起生效，原固定间隔不再残留")
    void patchSwitchesToCron() {
        when(repository.findById(2L)).thenReturn(Optional.of(task(2L, new FixedIntervalSchedule(300_000L))));

        service.patch(2L, patch(b -> b.scheduleType("CRON")
                .cronExpression("0 9 * * *").timezone("Asia/Shanghai")));

        CronSchedule schedule = (CronSchedule) capturedUpdate().getSchedule();
        assertEquals("0 9 * * *", schedule.expression());
        assertEquals(ZoneId.of("Asia/Shanghai"), schedule.zone());
    }

    @Test
    @DisplayName("切 cron 但没给表达式：拒绝并给出可执行提示，不猜一个默认节奏")
    void switchingToCronWithoutExpressionIsRejected() {
        when(repository.findById(3L)).thenReturn(Optional.of(task(3L, new FixedIntervalSchedule(300_000L))));

        ClientException rejected = assertThrows(ClientException.class,
                () -> service.patch(3L, patch(b -> b.scheduleType("CRON"))));

        assertTrue(rejected.getMessage().contains("cronExpression"), rejected.getMessage());
        verify(repository, never()).update(any());
    }

    @Test
    @DisplayName("切固定间隔：只给间隔就够，原 cron 表达式被丢掉")
    void patchSwitchesToFixedInterval() {
        when(repository.findById(4L)).thenReturn(Optional.of(task(4L,
                new CronSchedule("0 9 * * *", ZoneId.of("Asia/Shanghai")))));

        service.patch(4L, patch(b -> b.intervalMs(3_600_000L)));

        assertEquals(3_600_000L, ((FixedIntervalSchedule) capturedUpdate().getSchedule()).intervalMs());
    }

    @Test
    @DisplayName("本轮还在跑：拒绝修改，任务行不动")
    void runningTaskRejectsPatch() {
        ScheduledTask running = task(5L, new FixedIntervalSchedule(300_000L)).toBuilder()
                .currentExecutionId(900L).build();
        when(repository.findById(5L)).thenReturn(Optional.of(running));

        assertThrows(ClientException.class, () -> service.patch(5L, patch(b -> b.title("改名"))));

        verify(repository, never()).update(any());
        verify(repository, never()).deleteById(anyLong());
    }

    @Test
    @DisplayName("目标次数传 0：改回不限次数，而不是拒绝 —— 否则设过的次数再也撤不掉")
    void zeroTargetResetsToUnlimited() {
        when(repository.findById(6L)).thenReturn(Optional.of(task(6L, new FixedIntervalSchedule(300_000L))));

        service.patch(6L, patch(b -> b.targetSuccessCount(0)));

        assertNull(capturedUpdate().getTargetSuccessCount(), "0 必须归一成 null，才能让任务是「一直跑」");
    }

    @Test
    @DisplayName("创建时传 0：同样按不限次数落库")
    void zeroTargetAtCreateMeansUnlimited() {
        service.create(new ScheduledTaskCommand("巡检", "汇总 git 状态", null, null, null,
                AgentPermissionMode.READ_ONLY_REVIEW.name(), "FIXED_INTERVAL", 600_000L, null, null,
                10, 0, 0, false));

        ArgumentCaptor<ScheduledTask> captor = ArgumentCaptor.forClass(ScheduledTask.class);
        verify(repository).save(captor.capture());
        assertNull(captor.getValue().getTargetSuccessCount());
    }

    private ScheduledTask capturedUpdate() {
        ArgumentCaptor<ScheduledTask> captor = ArgumentCaptor.forClass(ScheduledTask.class);
        verify(repository).update(captor.capture());
        return captor.getValue();
    }

    /** 补丁构造器：字段全空起步，用例只点亮自己关心的那几项。 */
    private static ScheduledTaskPatch patch(Consumer<PatchBuilder> customize) {
        PatchBuilder builder = new PatchBuilder();
        customize.accept(builder);
        return builder.build();
    }

    private static ScheduledTask task(long id, ScheduleSpec schedule) {
        return ScheduledTask.builder()
                .id(id).title("巡检").inputText("汇总 git 状态")
                .schedule(schedule)
                .permissionMode(AgentPermissionMode.DELEGATED_APPROVAL)
                .retryIntervalPercent(25)
                .maxConsecutiveRetries(3)
                .status(ScheduledTaskStatus.ACTIVE)
                .build();
    }

    /** 补丁的可读构造入口：{@link ScheduledTaskPatch} 十个字段，直接 new 让用例看不出到底改了什么。 */
    private static final class PatchBuilder {
        private String title;
        private String scheduleType;
        private Long intervalMs;
        private String cronExpression;
        private String timezone;
        private Integer targetSuccessCount;

        PatchBuilder title(String value) {
            this.title = value;
            return this;
        }

        PatchBuilder scheduleType(String value) {
            this.scheduleType = value;
            return this;
        }

        PatchBuilder intervalMs(Long value) {
            this.intervalMs = value;
            return this;
        }

        PatchBuilder cronExpression(String value) {
            this.cronExpression = value;
            return this;
        }

        PatchBuilder timezone(String value) {
            this.timezone = value;
            return this;
        }

        PatchBuilder targetSuccessCount(Integer value) {
            this.targetSuccessCount = value;
            return this;
        }

        ScheduledTaskPatch build() {
            return new ScheduledTaskPatch(title, null, scheduleType, intervalMs, cronExpression, timezone,
                    null, targetSuccessCount, null, null);
        }
    }
}
