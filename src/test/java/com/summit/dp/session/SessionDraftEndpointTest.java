package com.summit.dp.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.session.api.controller.SessionController;
import com.summit.dp.session.application.service.SessionAggregateService;
import com.summit.dp.session.application.service.SessionAttachmentService;
import com.summit.dp.session.application.service.SessionBootstrapService;
import com.summit.dp.session.application.service.SessionDraftService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.exception.SessionNoFoundException;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.session.infrastructure.draft.LocalSessionDraftFileStore;
import com.summit.dp.session.infrastructure.draft.LocalSessionDraftImageStore;
import com.summit.dp.shared.config.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 草稿四个接口的契约：写进去能读回来、空内容等价清空、图片按标识取回原始字节、
 * 非法标识与不存在的会话都被**明确拒绝**（不是 500）。
 *
 * <p>与只 mock 掉 Service 的契约用例不同，这里装配**真实的** {@link SessionDraftService}
 * 与两个本机存储实现，只把「会话存在性」换成桩 —— 路径穿越是否被挡住、空内容是否真的清掉，
 * 都只有在真实实现上才看得出来。</p>
 */
class SessionDraftEndpointTest {

    private static final long SESSION_ID = 660001L;
    private static final long MISSING_SESSION_ID = 660999L;
    private static final byte[] PNG_BYTES = new byte[]{(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};

    @TempDir
    Path dataDir;

    private LocalSessionDraftFileStore fileStore;
    private LocalSessionDraftImageStore imageStore;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        fileStore = new LocalSessionDraftFileStore(dataDir.toString(), 200_000, mapper);

        SessionAggregateService aggregate = mock(SessionAggregateService.class);
        when(aggregate.requireOwned(SESSION_ID))
                .thenReturn(Session.builder().id(SESSION_ID).name("新会话").nameAuto(true).build());
        when(aggregate.requireOwned(MISSING_SESSION_ID)).thenThrow(new SessionNoFoundException());

        imageStore = new LocalSessionDraftImageStore(dataDir.toString());
        SessionDraftService draftService = new SessionDraftService(fileStore, imageStore, aggregate);
        mvc = MockMvcBuilders.standaloneSetup(new SessionController(
                        mock(SessionService.class), mock(SessionBootstrapService.class), draftService,
                        mock(SessionAttachmentService.class)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    /** 写进去的正文与图片引用能原样读回来。 */
    @Test
    @DisplayName("PUT 草稿后 GET 读回同一内容（正文 + 图片引用）")
    void savedDraftIsReadBackUnchanged() throws Exception {
        mvc.perform(put("/session/" + SESSION_ID + "/draft")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"还在打的这段话\",\"images\":[{\"id\":\"img-1\",\"name\":\"截图.png\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1));

        mvc.perform(get("/session/" + SESSION_ID + "/draft"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.text").value("还在打的这段话"))
                .andExpect(jsonPath("$.data.images[0].id").value("img-1"))
                .andExpect(jsonPath("$.data.images[0].name").value("截图.png"));
    }

    /** 空内容 = 清空：读回来是空正文空图片，磁盘上的草稿文件也不留。 */
    @Test
    @DisplayName("PUT 空内容等价清空：读回空草稿且不残留文件")
    void savingEmptyContentClearsTheDraft() throws Exception {
        mvc.perform(put("/session/" + SESSION_ID + "/draft")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"先写一点\",\"images\":[]}"))
                .andExpect(status().isOk());

        mvc.perform(put("/session/" + SESSION_ID + "/draft")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"\",\"images\":[]}"))
                .andExpect(status().isOk());

        mvc.perform(get("/session/" + SESSION_ID + "/draft"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.text").value(""))
                .andExpect(jsonPath("$.data.images.length()").value(0));
        assertTrue(fileStore.read(SESSION_ID).isEmpty(), "清空后不该留下草稿文件");
    }

    /** 上传回权威 id 与展示名；用该 id 取回的必须是**原始字节**与正确 Content-Type。 */
    @Test
    @DisplayName("上传图片返回 id/name，用该 id 能取回原始字节")
    void uploadedImageIsReadBackAsRawBytes() throws Exception {
        byte[] png = new byte[]{(byte) 0x89, 'P', 'N', 'G', 1, 2, 3, (byte) 0xFF};

        String body = mvc.perform(multipart("/session/" + SESSION_ID + "/draft/images")
                        .file(new MockMultipartFile("image", "截图.png", "image/png", png)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("截图.png"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String imageId = body.replaceAll(".*\"id\"\\s*:\\s*\"([0-9a-f]{32})\".*", "$1");
        assertTrue(imageId.matches("[0-9a-f]{32}"), "上传必须回一个 32 位小写十六进制 id，实际响应: " + body);

        byte[] readBack = mvc.perform(get("/session/" + SESSION_ID + "/draft/images/" + imageId))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/png"))
                .andReturn().getResponse().getContentAsByteArray();
        assertEquals(png.length, readBack.length, "取回的字节数必须与上传一致");
        assertNotEquals(0, readBack.length);
        for (int index = 0; index < png.length; index++) {
            assertEquals(png[index], readBack[index], "第 " + index + " 个字节被改写了");
        }
    }

    /**
     * 路径上跳的 imageId：必须 404，且不能真的读到草稿目录之外的文件。
     *
     * <p>标识参与文件定位，白名单（32 位小写十六进制）在**定位之前**就把它挡掉；
     * 这里在草稿目录外放一个诱饵文件，确认穿越路径压根走不到它。</p>
     */
    @Test
    @DisplayName("非法 imageId（路径上跳 ../）→ 404，不越权读文件")
    void pathTraversalImageIdIsNotFound() throws Exception {
        Path decoy = dataDir.resolve("secret.png");
        java.nio.file.Files.write(decoy, new byte[]{42});

        mvc.perform(get("/session/" + SESSION_ID + "/draft/images/..%2F..%2Fsecret.png"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/session/" + SESSION_ID + "/draft/images/..%2F..%2F..%2Fsecret.png"))
                .andExpect(status().isNotFound());

        // 存储层同一判据：穿越标识永远定位不到文件（即便目录里真有同名诱饵）。
        assertTrue(new LocalSessionDraftImageStore(dataDir.toString())
                        .read(SESSION_ID, "../../secret.png").isEmpty(),
                "越权标识必须被挡在存储层，不能读到草稿目录之外的文件");
    }

    /**
     * 删图必须真删字节：删 3 张就该释放 3 个额度。
     *
     * <p>回归用例。曾经移除只改前端列表，磁盘上那 3 张仍在算数：用户传 5 删 3，以为剩 6 个额度，
     * 实际第 5 次上传就撞上限（目录已 9 张）。闸门数的是目录文件数，只能靠真删释放额度。
     */
    @Test
    @DisplayName("删图释放额度：传 5 删 3 后能再传 7 张，第 8 张被拒")
    void deletingImagesReleasesTheUploadQuota() throws Exception {
        List<String> uploaded = new ArrayList<>();
        for (int index = 0; index < 5; index++) {
            uploaded.add(uploadRawImage("pic-" + index + ".png"));
        }
        for (int index = 0; index < 3; index++) {
            mvc.perform(delete("/session/" + SESSION_ID + "/draft/images/" + uploaded.get(index)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(1));
        }
        // 草稿里的引用也要同步摘掉，否则删完立即刷新会拿回一条指向已删字节的悬空引用。
        mvc.perform(get("/session/" + SESSION_ID + "/draft"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.images.length()").value(0));

        // 剩 2 张 → 还能再传 7 张正好到上限。
        for (int index = 0; index < 7; index++) {
            uploadRawImage("extra-" + index + ".png");
        }
        assertEquals(SessionMessage.MAX_IMAGE_COUNT, imageStore.list(SESSION_ID).size());
        // 第 8 张必须被拒：业务异常走 HTTP 200 + code 非 1。
        mvc.perform(multipart("/session/" + SESSION_ID + "/draft/images")
                        .file(new MockMultipartFile("image", "overflow.png", "image/png", PNG_BYTES)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(org.hamcrest.Matchers.not(1)));
        assertEquals(SessionMessage.MAX_IMAGE_COUNT, imageStore.list(SESSION_ID).size());
    }

    /** 删一张不存在的图（已被发送消费 / 另一窗口删过）不是错误：调用方要的就是「它不在了」。 */
    @Test
    @DisplayName("删除不存在的图片仍为成功")
    void deletingAMissingImageIsStillSuccess() throws Exception {
        mvc.perform(delete("/session/" + SESSION_ID + "/draft/images/" + "a".repeat(32)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1));
    }

    /** 上传一张图并回它的标识（用例内部用）。 */
    private String uploadRawImage(String name) throws Exception {
        String body = mvc.perform(multipart("/session/" + SESSION_ID + "/draft/images")
                        .file(new MockMultipartFile("image", name, "image/png", PNG_BYTES)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return body.replaceAll(".*\"id\"\\s*:\\s*\"([0-9a-f]{32})\".*", "$1");
    }

    /** 不存在的会话：明确拒绝（403），不能落进兜底 handler 变成 500「系统繁忙」。 */
    @Test
    @DisplayName("不存在的 sessionId → 403 拒绝，不 500")
    void unknownSessionIsRejectedInsteadOfServerError() throws Exception {
        mvc.perform(get("/session/" + MISSING_SESSION_ID + "/draft"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        mvc.perform(put("/session/" + MISSING_SESSION_ID + "/draft")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"无处安放\",\"images\":[]}"))
                .andExpect(status().isForbidden());
    }
}
