package com.summit.dp.session.application.service;

import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.ToolMessageEntity;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 模型上下文里 tool_call 配对的唯一判据：AI 消息声明的每个调用都必须有结果消息。
 *
 * <p><b>为什么要这个判据</b>：一份上下文被别的会话（侧栏，以及将来任何「复制上下文起跑」的场景）
 * 拿去当基架时，尾部可能停在「模型刚发出 tool_calls、结果还没回填」的瞬间 —— 挂起等审批就是
 * 这种状态。直接把这份上下文交给模型，等于给它一段悬空调用，首轮请求会被拒或行为不可预期。</p>
 *
 * <p><b>判据不按轮次边界猜</b>：轮次是展示概念，消息列表里没有可靠的轮次标记；
 * 这里只看配对事实 —— 齐全就原样用，残缺就从残缺的那条 AI 消息起整段丢弃。
 * 丢弃后的前缀必然齐全，因此只修剪一次，不做循环试探。</p>
 *
 * <p>孤儿 TOOL 消息（找不到对应调用）不在判据之内：模型只关心自己发出的调用有没有回音，
 * 多一条无主结果不会让请求非法，删掉它反而改变了上下文语义。</p>
 */
public final class ToolCallPairing {

    private ToolCallPairing() {
    }

    /**
     * 找出第一个配对不全的 AI 消息下标。
     *
     * @param messages 待检查的上下文；null 或空视为齐全
     * @return 下标；{@code -1} 表示整份上下文配对齐全
     */
    public static int firstUnpairedAiIndex(List<Message> messages) {
        if (messages == null || messages.isEmpty()) {
            return -1;
        }
        Set<String> pending = new HashSet<>();
        int pendingAiIndex = -1;
        for (int index = 0; index < messages.size(); index++) {
            Message message = messages.get(index);
            if (message instanceof AiMessageEntity ai) {
                // 上一条 AI 的调用还没配齐就又来了一条 AI：残缺点在上一条。
                if (!pending.isEmpty()) {
                    return pendingAiIndex;
                }
                List<ToolCallRequest> calls = ai.getToolCalls();
                if (calls == null || calls.isEmpty()) {
                    continue;
                }
                for (ToolCallRequest call : calls) {
                    if (call != null && call.id() != null) {
                        pending.add(call.id());
                    }
                }
                pendingAiIndex = index;
            } else if (message instanceof ToolMessageEntity tool) {
                pending.remove(String.valueOf(tool.getId()));
            }
        }
        return pending.isEmpty() ? -1 : pendingAiIndex;
    }

    /**
     * 按配对完备性截断上下文：齐全时原样返回同一份列表，残缺时丢弃残缺 AI 消息及其之后的消息。
     *
     * @param messages 来源上下文；null 或空原样返回
     * @return 可直接作为新会话模型上下文的消息列表
     */
    public static List<Message> trimmedToPairing(List<Message> messages) {
        int unpairedIndex = firstUnpairedAiIndex(messages);
        if (unpairedIndex < 0) {
            return messages == null ? List.of() : messages;
        }
        return List.copyOf(messages.subList(0, unpairedIndex));
    }
}
