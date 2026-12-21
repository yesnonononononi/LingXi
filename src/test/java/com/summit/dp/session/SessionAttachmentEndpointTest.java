package com.summit.dp.session;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.session.api.controller.SessionController;
import com.summit.dp.session.application.service.SessionAttachmentService;
import com.summit.dp.session.application.service.SessionAttachmentService.AttachmentDownload;
import com.summit.dp.session.application.service.SessionBootstrapService;
import com.summit.dp.session.application.service.SessionDraftService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.shared.vo.SessionAttachmentVO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SessionAttachmentEndpointTest {

    private static final long SESSION = 88L;

    private final SessionAttachmentService attachmentService = mock(SessionAttachmentService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new SessionController(
            mock(SessionService.class), mock(SessionBootstrapService.class),
            mock(SessionDraftService.class), attachmentService)).build();

    @Test
    void uploadReturnsMetadataWithoutHostPath() throws Exception {
        String id = "c".repeat(32);
        when(attachmentService.upload(eq(SESSION), any(), any()))
                .thenReturn(Result.success(new SessionAttachmentVO(
                        id, "需求文档.docx", 2048L,
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        "document")));

        mvc.perform(multipart("/session/" + SESSION + "/attachments")
                        .file(new MockMultipartFile("file", "需求文档.docx",
                                "application/octet-stream", new byte[]{1, 2, 3})))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(id))
                .andExpect(jsonPath("$.data.name").value("需求文档.docx"))
                .andExpect(jsonPath("$.data.size").value(2048))
                .andExpect(jsonPath("$.data.kind").value("document"))
                .andExpect(jsonPath("$.data.path").doesNotExist());

        verify(attachmentService).upload(eq(SESSION), any(), any());
    }

    @Test
    void readReturnsBytesOr404WhenMissing() throws Exception {
        String id = "d".repeat(32);
        when(attachmentService.read(SESSION, id))
                .thenReturn(Optional.of(new AttachmentDownload("notes.md", "text/plain", new byte[]{9, 8})));
        when(attachmentService.read(SESSION, "e".repeat(32))).thenReturn(Optional.empty());

        mvc.perform(get("/session/" + SESSION + "/attachments/" + id))
                .andExpect(status().isOk())
                .andExpect(content().contentType("text/plain"))
                .andExpect(content().bytes(new byte[]{9, 8}));

        mvc.perform(get("/session/" + SESSION + "/attachments/" + "e".repeat(32)))
                .andExpect(status().isNotFound());
    }
}
