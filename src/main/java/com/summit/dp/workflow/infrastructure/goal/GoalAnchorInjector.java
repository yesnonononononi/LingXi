package com.summit.dp.workflow.infrastructure.goal;

import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.dp.goal.application.GoalService;
import com.summit.dp.goal.application.GoalText;
import com.summit.dp.goal.application.GoalVO;
import com.summit.dp.workflow.infrastructure.harness.ExecutionIdentity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 目标以用户消息追加，不改写已有消息。
 *
 * <p>已发出的消息就是服务端提示前缀，替换其中一条会让它后面每个 token 的缓存作废；
 * 所以只在文本变了、或消息被压缩带走时补一条。</p>
 */
@Component
@RequiredArgsConstructor
public class GoalAnchorInjector {

    private static final String CONTENT = "lingxi.goal.anchor.text";

    private final GoalService goals;

    void injectIfNeeded(LoopContext context, Execution execution) {
        Optional<GoalVO> active = goals.findActive(ExecutionIdentity.sessionId(execution));
        AgentRuntimeParameters parameters = execution.getAgentRequest().runtimeParametersOrDefault();
        Object stored = parameters.getAttributes().get(CONTENT);
        String previous = stored instanceof String text ? text : null;

        if (active.isEmpty()) {
            clearAttribute(parameters, previous);
            return;
        }

        String current = GoalText.render(active.get());
        // 属性还在不代表模型还看得到：压缩与剪枝会把它带走，按上下文实况判断。
        // 必须带 pendingCompaction 标记：否则框架会把目标当成真实用户发言，截断尾部边界。
        if (!current.equals(previous) || !present(execution, current)) {
            context.appendMessage(List.of(UserMessageEntity.from(current).markPendingCompaction()));
        }
        putText(parameters, current);
    }

    private static void clearAttribute(AgentRuntimeParameters parameters, String previous) {
        if (previous == null) {
            return;
        }
        Map<String, Object> attributes = new HashMap<>(parameters.getAttributes());
        attributes.remove(CONTENT);
        parameters.setAttributes(Map.copyOf(attributes));
    }

    private static void putText(AgentRuntimeParameters parameters, String text) {
        Map<String, Object> attributes = new HashMap<>(parameters.getAttributes());
        attributes.put(CONTENT, text);
        parameters.setAttributes(Map.copyOf(attributes));
    }

    /** 只发工具调用的助手消息没有正文，{@code text()} 返回 null，必须按「不含」处理。 */
    private static boolean present(Execution execution, String text) {
        List<Message> messages = execution.getMessages();
        return messages != null && messages.stream()
                .map(Message::text)
                .anyMatch(value -> value != null && value.contains(text));
    }
}
