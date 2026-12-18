package com.summit.dp.agent;

import com.summit.ddd.application.vo.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.workflow.api.controller.ChatController;
import com.summit.dp.workflow.application.chat.ChatAcceptanceVO;
import com.summit.dp.workflow.application.chat.ChatCommand;
import com.summit.dp.workflow.application.chat.ChatInputRules;
import com.summit.dp.workflow.application.chat.ChatService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChatMultiImageEndpointTest {
    private final ChatService service = mock(ChatService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ChatController(service, null, null,
            new ChatInputRules(200_000), new ObjectMapper())).build();

    @Test
    void repeatedDraftImageIdsReachTheCommandInUploadOrder() throws Exception {
        when(service.acceptCommand(any())).thenReturn(Result.success(ChatAcceptanceVO.builder().sessionId(42L).turnId(43L).build()));
        // 图片字节走上传接口先落盘，发送请求只带可重复的 draftImageIds。
        mvc.perform(multipart("/a/completion/commands")
                .param("draftImageIds", "first-draft-id", "second-draft-id")
                .param("input", "比较两张图片").param("sessionId", "42"))
                .andExpect(status().isOk());
        ArgumentCaptor<ChatCommand> command = ArgumentCaptor.forClass(ChatCommand.class);
        verify(service).acceptCommand(command.capture());
        assertEquals(List.of("first-draft-id", "second-draft-id"), command.getValue().draftImageIds());
    }

    @Test
    void repeatedImageUrlsReachTheCommandWithoutUploads() throws Exception {
        when(service.acceptCommand(any())).thenReturn(Result.success(ChatAcceptanceVO.builder().sessionId(42L).turnId(43L).build()));
        List<String> urls = List.of("https://example.com/first.png", "https://example.com/second.jpg");
        mvc.perform(multipart("/a/completion/commands").param("input", "比较两张图片")
                .param("sessionId", "42").param("imageUrl", urls.toArray(String[]::new)))
                .andExpect(status().isOk());
        ArgumentCaptor<ChatCommand> command = ArgumentCaptor.forClass(ChatCommand.class);
        verify(service).acceptCommand(command.capture());
        assertEquals(urls, command.getValue().imageUrl());
    }

    @Test
    void aSingleDataUrlSurvivesBindingInsteadOfBeingSplitAtItsComma() throws Exception {
        when(service.acceptCommand(any())).thenReturn(Result.success(ChatAcceptanceVO.builder().sessionId(42L).turnId(43L).build()));
        String dataUrl = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUg==";
        mvc.perform(multipart("/a/completion/commands").param("input", "只有一张图")
                .param("sessionId", "42").param("imageUrl", dataUrl))
                .andExpect(status().isOk());
        ArgumentCaptor<ChatCommand> command = ArgumentCaptor.forClass(ChatCommand.class);
        verify(service).acceptCommand(command.capture());
        // 单值参数若走 List 绑定，Spring 会把它当字符串按逗号切，Data URL 必被腰斩。
        assertEquals(List.of(dataUrl), command.getValue().imageUrl());
    }

    @Test
    void exposesTheDomainLimitWithoutDuplicatingItsValue() throws Exception {
        mvc.perform(get("/a/completion/limits"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.maxImages").value(SessionMessage.MAX_IMAGE_COUNT));
    }
}
