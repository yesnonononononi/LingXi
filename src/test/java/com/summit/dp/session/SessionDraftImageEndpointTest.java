package com.summit.dp.session;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.session.api.controller.SessionController;
import com.summit.dp.session.application.port.SessionDraftImageStore.DraftImageContent;
import com.summit.dp.session.application.service.SessionAttachmentService;
import com.summit.dp.session.application.service.SessionBootstrapService;
import com.summit.dp.session.application.service.SessionDraftService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.shared.vo.SessionDraftImageVO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.multipart.MultipartFile;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 草稿图片的两个接口契约：上传回标识、读取回原始字节；图不在了就那么回事，不是服务器故障。
 */
class SessionDraftImageEndpointTest {

    private static final long SESSION = 42L;

    private final SessionDraftService draftService = mock(SessionDraftService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new SessionController(
            mock(SessionService.class), mock(SessionBootstrapService.class), draftService,
            mock(SessionAttachmentService.class))).build();

    /** 整段契约里最容易走偏的一处：字段名与返回形状都不能随时间漂移。 */
    @Test
    void uploadTakesOneImagePartAndReturnsItsIdentifier() throws Exception {
        when(draftService.uploadImage(eq(SESSION), any()))
                .thenReturn(Result.success(new SessionDraftImageVO("a".repeat(32), "截图.png")));

        mvc.perform(multipart("/session/" + SESSION + "/draft/images")
                        .file(new MockMultipartFile("image", "截图.png", "image/png", new byte[]{1, 2})))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("a".repeat(32)))
                .andExpect(jsonPath("$.data.name").value("截图.png"));

        verify(draftService).uploadImage(eq(SESSION), any());
    }

    @Test
    void readReturnsRawBytesWithTheStoredContentType() throws Exception {
        when(draftService.readImage(SESSION, "b".repeat(32)))
                .thenReturn(Optional.of(new DraftImageContent("b".repeat(32), "image/webp", new byte[]{7, 8, 9})));

        mvc.perform(get("/session/" + SESSION + "/draft/images/" + "b".repeat(32)))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/webp"))
                .andExpect(content().bytes(new byte[]{7, 8, 9}));
    }

    /** 图被发送或清理之后就是「不在了」：404 让前端直接去掉缩略图，而不是报系统故障。 */
    @Test
    void readOfAnExpiredImageIsNotFoundRatherThanServerError() throws Exception {
        when(draftService.readImage(SESSION, "c".repeat(32))).thenReturn(Optional.empty());

        mvc.perform(get("/session/" + SESSION + "/draft/images/" + "c".repeat(32)))
                .andExpect(status().isNotFound());
    }

    /** 原文件名只用于展示，必须真的透传到服务层，别让上传接口把它吞掉。 */
    @Test
    void uploadForwardsTheOriginalFilenameToTheService() throws Exception {
        when(draftService.uploadImage(eq(SESSION), any()))
                .thenReturn(Result.success(new SessionDraftImageVO("d".repeat(32), "photo.jpg")));

        mvc.perform(multipart("/session/" + SESSION + "/draft/images")
                        .file(new MockMultipartFile("image", "photo.jpg", "image/jpeg", new byte[]{4})))
                .andExpect(status().isOk());

        ArgumentCaptor<MultipartFile> uploaded = ArgumentCaptor.forClass(MultipartFile.class);
        verify(draftService).uploadImage(eq(SESSION), uploaded.capture());
        assertEquals("photo.jpg", uploaded.getValue().getOriginalFilename());
        assertEquals("image/jpeg", uploaded.getValue().getContentType());
    }
}
