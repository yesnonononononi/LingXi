package com.summit.lx.workflow.infrastructure.lifecycle;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.ContextSpec;
import com.summit.core.agent.ContextWindow;
import com.summit.core.agent.Execution;
import com.summit.core.compact.ContextSqueezeRequest.SqueezeBand;
import com.summit.core.conversation.ConversationManager;
import com.summit.core.conversation.message.TokenUsageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.lx.shared.event.ContextWindowChangedEvent;
import com.summit.lx.shared.model.ContextWindowPreset;
import com.summit.lx.user_configs.application.command.UserConfigCommand;
import com.summit.lx.user_configs.application.service.DefaultSettingsProvider;
import com.summit.lx.user_configs.application.service.impl.UserConfigServiceImpl;
import com.summit.lx.user_configs.domain.model.UserConfig;
import com.summit.lx.user_configs.domain.repository.UserConfigRepository;
import com.summit.lx.user_configs.infrastructure.fs.SettingsDirectoryMigrator;
import com.summit.runtime.compact.DefaultModelCompacter;
import com.summit.runtime.loop.BoundaryChecker;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 外部修改上下文窗口档位后，运行中执行的内存窗口同步与压缩时机联动测试。
 */
class ActiveExecutionContextWindowSyncTest {

    @Test
    void updatingContextWindowPublishesEventAndRevisesActiveExecutionForNextCheckpoint() {
        UserConfig config = UserConfig.defaultConfig();
        config.changeContextWindow("512k");
        UserConfigRepository repository = mock(UserConfigRepository.class);
        when(repository.findSingleton()).thenReturn(Optional.of(config));

        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        List<ContextWindowChangedEvent> published = new ArrayList<>();
        ApplicationEventPublisher publisher = event -> {
            if (event instanceof ContextWindowChangedEvent changed) {
                published.add(changed);
                registry.onContextWindowChanged(changed);
            }
        };
        UserConfigServiceImpl service = new UserConfigServiceImpl(
                repository, null, new DefaultSettingsProvider(repository, "", 10),
                mock(SettingsDirectoryMigrator.class), publisher);

        Execution active = execution("exec-1", ContextWindowPreset.K512.getTokens(), 0.85, 5);
        registry.bindActiveExecution(active);

        ConversationManager conversationManager = mock(ConversationManager.class);
        when(conversationManager.compactionState(active)).thenReturn(active.getCompactionState());
        BoundaryChecker checker = BoundaryChecker.builder()
                .conversationManager(conversationManager)
                .modelCompacter(mock(DefaultModelCompacter.class))
                .build();

        TokenUsageEntity baseline = TokenUsageEntity.empty();
        baseline.setTotalTokens(240_000);

        // 512K 窗口下 240K token 处于安全区（占比 ~45.8% < 85%）。
        assertEquals(SqueezeBand.NONE, checker.shouldSqueezeContext(baseline, active, false).band());

        // 外部请求把全局上下文窗口缩到 256K：发布事件、同步内存窗口，保留原阈值与尝试次数。
        service.update(UserConfigCommand.builder().contextWindow("256k").build());

        assertEquals(1, published.size());
        assertEquals(ContextWindowPreset.K256.getTokens(), published.getFirst().inputTokens());
        assertEquals(ContextWindowPreset.K256.getTokens(), active.contextWindow().inputTokens());
        assertEquals(0.85, active.contextWindow().compactionThreshold());
        assertEquals(5, active.contextWindow().summaryAttempts());

        // 下一次边界检查立刻按 256K 窗口重算（240K / 262144 ≈ 91.5% >= 85%），切入摘要波段。
        assertEquals(SqueezeBand.SUMMARIZE, checker.shouldSqueezeContext(baseline, active, false).band());
    }

    @Test
    void unchangedWindowDoesNotPublishEvent() {
        UserConfig config = UserConfig.defaultConfig();
        UserConfigRepository repository = mock(UserConfigRepository.class);
        when(repository.findSingleton()).thenReturn(Optional.of(config));

        List<Object> published = new ArrayList<>();
        UserConfigServiceImpl service = new UserConfigServiceImpl(
                repository, null, new DefaultSettingsProvider(repository, "", 10),
                mock(SettingsDirectoryMigrator.class), published::add);

        // 默认就是 256k：重复提交同档位或只改其它字段，均不发事件。
        service.update(UserConfigCommand.builder().contextWindow("256k").build());
        service.update(UserConfigCommand.builder().renderTheme("dark").build());

        assertTrue(published.isEmpty());
    }

    @Test
    void unboundExecutionIsSkippedAndLaterBoundExecutionReceivesLatestWindow() {
        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        Execution finished = execution("exec-finished", ContextWindowPreset.K256.getTokens(), 0.95, 9);
        registry.bindActiveExecution(finished);
        registry.unbindActiveExecution(finished);

        registry.onContextWindowChanged(new ContextWindowChangedEvent(ContextWindowPreset.K512.getTokens()));

        // 已退出循环的执行不再被改写。
        assertEquals(ContextWindowPreset.K256.getTokens(), finished.contextWindow().inputTokens());

        // 变更后才进入/恢复运行的旧快照执行，登记时即同步到最新预算。
        Execution resumed = execution("exec-resumed", ContextWindowPreset.K256.getTokens(), 0.90, 4);
        registry.bindActiveExecution(resumed);
        assertEquals(ContextWindowPreset.K512.getTokens(), resumed.contextWindow().inputTokens());
        assertEquals(0.90, resumed.contextWindow().compactionThreshold());
        assertEquals(4, resumed.contextWindow().summaryAttempts());
    }

    private static Execution execution(String id, int inputTokens, double threshold, int summaryAttempts) {
        AgentRequest request = AgentRequest.builder()
                .executionId(id)
                .contextSpec(ContextSpec.builder()
                        .context(List.of(UserMessageEntity.from("hello")))
                        .contextWindow(ContextWindow.builder()
                                .inputTokens(inputTokens)
                                .compactionThreshold(threshold)
                                .summaryAttempts(summaryAttempts)
                                .build())
                        .build())
                .build();
        return Execution.create(request, "chatAgent");
    }
}
