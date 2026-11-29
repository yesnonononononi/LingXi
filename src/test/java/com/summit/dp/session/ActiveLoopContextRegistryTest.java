package com.summit.dp.session;

import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.dp.execution.application.port.ExecutionActivity;
import com.summit.dp.session.application.service.ActiveLoopContextRegistry;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 活跃上下文发布点：只有活跃执行的最新轮末视图可以被继承，且发布之后主 loop 的追加不得渗进快照。
 */
class ActiveLoopContextRegistryTest {

    private static final long SESSION = 11L;
    private static final String EXECUTION = "9001";

    private final ExecutionActivity activity = mock(ExecutionActivity.class);
    private final ActiveLoopContextRegistry registry = new ActiveLoopContextRegistry(activity);

    private static List<Message> context(String text) {
        return List.of(AiMessageEntity.builder().text(text).build());
    }

    @Test
    void runningExecutionPublishesItsLatestRound() {
        when(activity.isActive(EXECUTION)).thenReturn(true);
        registry.publish(SESSION, EXECUTION, 7, context("第 7 轮"));

        ActiveLoopContextRegistry.Snapshot snapshot = registry.find(SESSION).orElseThrow();

        assertEquals(EXECUTION, snapshot.executionId());
        assertEquals(7, snapshot.round());
        assertEquals("第 7 轮", snapshot.messages().getFirst().text());
    }

    @Test
    void laterAppendsToTheLiveListDoNotLeakIntoThePublishedSnapshot() {
        when(activity.isActive(EXECUTION)).thenReturn(true);
        List<Message> live = new ArrayList<>(context("已提交轮"));
        registry.publish(SESSION, EXECUTION, 3, live);

        live.add(AiMessageEntity.builder().text("发布之后才追加的轮").build());

        assertEquals(1, registry.find(SESSION).orElseThrow().messages().size(),
                "快照必须是发布那一刻的结构，后续 append 不得渗进来");
    }

    @Test
    void snapshotOfAnExecutionThatIsNoLongerActiveIsHiddenAndDropped() {
        when(activity.isActive(EXECUTION)).thenReturn(false);
        registry.publish(SESSION, EXECUTION, 3, context("挂起前的轮"));

        assertTrue(registry.find(SESSION).isEmpty(), "执行不活跃 ⇒ 快照作废，由调用方回落已提交上下文");

        when(activity.isActive(EXECUTION)).thenReturn(true);
        assertTrue(registry.find(SESSION).isEmpty(), "作废的快照必须被真的清掉，而不是每次重新判定");
    }

    @Test
    void staleRunEndDoesNotClearTheNextExecutionsSnapshot() {
        when(activity.isActive("9002")).thenReturn(true);
        registry.publish(SESSION, "9002", 1, context("新一轮"));

        registry.evict(SESSION, EXECUTION);

        assertEquals("9002", registry.find(SESSION).orElseThrow().executionId(),
                "上一轮的收尾只能清自己那份");
    }

    @Test
    void emptyContextNeverOverwritesAUsableSnapshot() {
        when(activity.isActive(EXECUTION)).thenReturn(true);
        registry.publish(SESSION, EXECUTION, 5, context("可用快照"));

        registry.publish(SESSION, EXECUTION, 6, List.of());

        assertEquals(5, registry.find(SESSION).orElseThrow().round(), "空上下文没有继承价值，不能覆盖可用快照");
    }

    @Test
    void unknownSessionHasNoSnapshot() {
        assertEquals(Optional.empty(), registry.find(999L));
    }
}
