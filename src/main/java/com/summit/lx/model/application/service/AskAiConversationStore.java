package com.summit.lx.model.application.service;

import com.summit.core.conversation.message.Message;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 「问 AI」连续对话的上下文：进程内固定长度的对话流，不落库。
 *
 * <p>谁置位：{@link AskAiService} 在每轮模型回答成功后整轮写入（提问与回答成对）。
 * 谁清除：前端清除按钮调 {@link #clear(String)}，以及对话数达到上限时按最久未活跃淘汰。
 * 清不掉会怎样：进程退出即全部失效，用户手里的对话标识落空，服务端会另起一段新对话。</p>
 *
 * <p>长度靠高低水位收口，不做逐条 FIFO：单段对话超过高水位就一次性把最早的轮次裁到低水位，
 * 避免每来一轮都裁一次；裁剪单位是「轮」（提问 + 回答），不会留下半轮。</p>
 */
@Component
public class AskAiConversationStore {

    /** 单段对话的轮数上限：超过就裁到低水位。 */
    private static final int HIGH_WATER_TURNS = 8;
    /** 裁剪后的轮数：留出足够缓冲，下一次触发要等好几轮。 */
    private static final int LOW_WATER_TURNS = 4;
    /** 进程内最多保留的对话段数：用户不点清除也要有上限。 */
    private static final int MAX_CONVERSATIONS = 64;

    /** 按最近使用排序：访问会把对话提到末尾，容量超限时淘汰最久没动过的那段。 */
    private final Map<String, Deque<Message>> conversations = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Deque<Message>> eldest) {
                    return size() > MAX_CONVERSATIONS;
                }
            });

    /**
     * 取一段对话的历史消息，顺序为由旧到新。
     *
     * @param conversationId 对话标识
     * @return 历史消息快照；对话不存在时为空
     */
    public List<Message> history(String conversationId) {
        Deque<Message> turns = conversations.get(conversationId);
        if (turns == null) {
            return List.of();
        }
        synchronized (turns) {
            return List.copyOf(turns);
        }
    }

    /**
     * 追加一轮对话，并在超过高水位时把最早的轮次裁到低水位。
     *
     * @param conversationId 对话标识
     * @param question       本轮提问
     * @param answer         本轮回答
     */
    public void append(String conversationId, Message question, Message answer) {
        Deque<Message> turns = conversations.computeIfAbsent(conversationId, id -> new ArrayDeque<>());
        synchronized (turns) {
            turns.addLast(question);
            turns.addLast(answer);
            if (turns.size() > HIGH_WATER_TURNS * 2) {
                while (turns.size() > LOW_WATER_TURNS * 2) {
                    turns.removeFirst();
                }
            }
        }
    }

    /**
     * 清除一段对话的全部历史。
     *
     * @param conversationId 对话标识
     */
    public void clear(String conversationId) {
        conversations.remove(conversationId);
    }
}
