package com.summit.dp.workflow.infrastructure.tools.checklist;

import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.dp.checklist.application.ChecklistReminderText;
import com.summit.dp.checklist.application.ChecklistService;
import com.summit.dp.checklist.application.ChecklistVO;
import com.summit.dp.workflow.infrastructure.harness.ExecutionIdentity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 清单变化以用户消息追加，不改写已有消息。
 *
 * <p>已经发出去的消息就是服务端的提示前缀，替换其中一条会让它后面每个 token 的缓存作废。
 * 所以这里只在版本变化（或消息被压缩带走）时追加一条带版本的通知，正文交给
 * {@code get_current_checklist} —— 用户消息在压缩中会被保留，丢了也能重新拿到权威快照。</p>
 */
@Component
@RequiredArgsConstructor
public class ChecklistContextInjector {

    private static final String CONTENT = "lingxi.checklist.context.text";
    /** 记录当前正在计数的清单版本键（checklistId:progressVersion）；清单结束或版本变化时重置/清除。 */
    static final String IDLE_KEY = "lingxi.checklist.context.idleKey";
    /** 记录同一清单版本下连续未更新的模型轮次；触发提醒或版本变化后清零，清不掉最多多触发一次冷却提醒。 */
    static final String IDLE_ROUNDS = "lingxi.checklist.context.idleRounds";
    /** 连续未更新多少轮后补一条轻量近因提醒。 */
    static final int STALE_NUDGE_INTERVAL = 4;

    private final ChecklistService checklistService;

    void injectIfNeeded(LoopContext context, Execution execution) {
        ChecklistVO snapshot = checklistService.findActive(ExecutionIdentity.sessionId(execution)).orElse(null);
        String current = snapshot == null ? null : ChecklistReminderText.renderUpdate(snapshot);
        AgentRuntimeParameters parameters = execution.getAgentRequest().runtimeParametersOrDefault();
        Map<String, Object> existingAttributes = parameters.getAttributes();
        String previous = existingAttributes.get(CONTENT) instanceof String text ? text : null;

        String currentKey = null;
        int nextIdleRounds = 0;

        if (snapshot != null) {
            currentKey = snapshot.getChecklistId() + ":" + snapshot.getProgressVersion();
            // 属性还在不代表模型还看得到那条消息：压缩与剪枝会把它带走，按上下文实况判断。
            // 必须带 pendingCompaction 标记：否则框架会把清单通知当成真实用户发言，截断尾部边界并在多次压缩后永久堆叠旧快照。
            if (!current.equals(previous) || !present(execution, current)) {
                context.appendMessage(List.of(UserMessageEntity.from(current).markPendingCompaction()));
            } else if (ChecklistReminderText.countUnresolved(snapshot) > 0) {
                Object storedKey = existingAttributes.get(IDLE_KEY);
                Object storedRounds = existingAttributes.get(IDLE_ROUNDS);
                int previousRounds = currentKey.equals(storedKey) && storedRounds instanceof Number number
                        ? number.intValue() : 0;
                int rounds = previousRounds + 1;
                if (rounds >= STALE_NUDGE_INTERVAL) {
                    context.appendMessage(List.of(
                            UserMessageEntity.from(ChecklistReminderText.renderStaleNudge(snapshot, rounds))
                                    .markPendingCompaction()));
                } else {
                    nextIdleRounds = rounds;
                }
            }
        }

        // 追加成功后才记录文本与计数，失败重试仍能补入。
        Map<String, Object> attributes = new HashMap<>(existingAttributes);
        attributes.remove("lingxi.checklist.injected");
        if (current == null) {
            attributes.remove(CONTENT);
            attributes.remove(IDLE_KEY);
            attributes.remove(IDLE_ROUNDS);
        } else {
            attributes.put(CONTENT, current);
            attributes.put(IDLE_KEY, currentKey);
            attributes.put(IDLE_ROUNDS, nextIdleRounds);
        }
        parameters.setAttributes(Map.copyOf(attributes));
        execution.getAgentRequest().setRuntimeParameters(parameters);

        ChecklistReminderState.appendIfMissing(context, execution, snapshot);
    }

    private static boolean present(Execution execution, String text) {
        List<Message> messages = execution.getMessages();
        return messages != null && messages.stream().anyMatch(message -> text.equals(message.text()));
    }
}
