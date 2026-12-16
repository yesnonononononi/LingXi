package com.summit.dp.instruction;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.dp.instruction.application.support.InstructionTextReader;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.session.domain.model.SessionMessageType;
import com.summit.dp.shared.vo.block.ToolSurface;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 最后一条 AI 正文的口径：循环控制信号（execution_finish）不算一次工具调用。 */
class InstructionTextReaderTest {

    private final ObjectMapper json = new ObjectMapper();
    private final InstructionTextReader reader = new InstructionTextReader(json);

    @Test
    void responseEndingWithExecutionFinishStillCountsAsFinalText() throws Exception {
        SessionMessage toolRound = aiRow(1L, "我看看目录", List.of(request("c1", "read_file")));
        SessionMessage finalRound = aiRow(2L, "改完了", List.of(request("c2", ToolSurface.EXECUTION_FINISH)));

        assertEquals("改完了", reader.finalAgentText(List.of(toolRound, finalRound)));
    }

    @Test
    void responseWithoutToolCallsStillCountsAsFinalText() throws Exception {
        SessionMessage toolRound = aiRow(1L, "我看看目录", List.of(request("c1", "read_file")));
        SessionMessage finalRound = aiRow(2L, "改完了", List.of());

        assertEquals("改完了", reader.finalAgentText(List.of(toolRound, finalRound)));
    }

    private SessionMessage aiRow(long id, String text, List<ToolCallRequest> toolCalls) throws Exception {
        AiMessageEntity ai = AiMessageEntity.builder().text(text).toolCalls(toolCalls).build();
        return SessionMessage.builder().id(id).type(SessionMessageType.AI).text(json.writeValueAsString(ai)).build();
    }

    private static ToolCallRequest request(String id, String name) {
        return ToolCallRequest.builder().id(id).name(name).requestIndex(0).arguments("{}").build();
    }
}
