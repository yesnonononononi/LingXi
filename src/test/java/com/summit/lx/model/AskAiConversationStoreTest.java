package com.summit.lx.model;

import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.lx.model.application.service.AskAiConversationStore;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AskAiConversationStoreTest {

    private final AskAiConversationStore store = new AskAiConversationStore();

    @Test
    void trimsFromHighWaterDownToLowWaterByWholeTurn() {
        String id = "c-1";
        for (int turn = 1; turn <= 8; turn++) {
            round(id, "问" + turn, "答" + turn);
        }
        assertEquals(16, store.history(id).size(), "高水位以内一轮都不许裁");

        round(id, "问9", "答9");
        List<Message> history = store.history(id);
        assertEquals(8, history.size(), "超过高水位就一次性裁到低水位（4 轮）");
        assertEquals("问6", history.getFirst().text(), "留下的是最近的轮次，且起点落在提问上");
        assertEquals("答9", history.getLast().text());

        round(id, "问10", "答10");
        assertEquals(10, store.history(id).size(), "裁剪后有余量，下一轮只追加不再裁");
    }

    @Test
    void clearDropsTheWholeConversation() {
        round("c-clear", "问", "答");
        store.clear("c-clear");
        assertTrue(store.history("c-clear").isEmpty());
    }

    @Test
    void evictsTheLeastRecentlyUsedConversationBeyondCapacity() {
        for (int i = 0; i < 64; i++) {
            round("c-" + i, "问", "答");
        }
        store.history("c-0");
        round("c-64", "问", "答");
        assertFalse(store.history("c-0").isEmpty(), "刚访问过的对话不算最久未活跃");
        assertTrue(store.history("c-1").isEmpty(), "超出段数上限时最久没动过的那段先走");
    }

    private void round(String conversationId, String question, String answer) {
        store.append(conversationId, UserMessageEntity.from(question),
                AiMessageEntity.builder().text(answer).build());
    }
}
