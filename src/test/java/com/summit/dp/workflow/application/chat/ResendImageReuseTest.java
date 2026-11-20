package com.summit.dp.workflow.application.chat;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.ContextSpec;
import com.summit.core.agent.Execution;
import com.summit.core.agent.Image;
import com.summit.core.conf.ModelConfig;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.conversation.message.content.ImageContent;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.model.application.vo.RuntimeModel;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.application.service.SessionMessageQueryService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.SessionMessageVO;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.vo.SettingsView;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 重发沿用原提问的图片，图片字节不再随请求回传。
 *
 * <p>这条契约的由来：旧实现让前端把历史消息的 Data URL 塞回表单的 {@code imageUrl}，
 * 再由后端解析。单张图片时该字段只有一个值，Spring 的「字符串转集合」按逗号切分，
 * {@code data:image/png;base64,xxx} 被腰斩成 {@code data:image/png;base64} 与正文两段，
 * 于是「带一张图片的提问」重发必报「图片 Data URL 格式不正确」。</p>
 *
 * <p>现在守两件事：解析重发目标时把请求体里的图片<b>判为违规</b>；用户消息的图片
 * <b>只来自</b>目标消息自身。任一条被改回去，本类会红。</p>
 */
class ResendImageReuseTest {

    private static final long SESSION_ID = 10L;
    private static final long MESSAGE_ID = 30L;
    private static final long TURN_ID = 20L;
    private static final long EXECUTION_ID = 100L;
    private static final long MODEL_ID = 7L;

    private final SessionMessageQueryService messages = mock(SessionMessageQueryService.class);
    private final ChatTurnService turns = mock(ChatTurnService.class);
    private final ExecutionRepository executions = mock(ExecutionRepository.class);

    @Test
    @DisplayName("目标消息里的图片随重发目标一起取出，供新一轮复用")
    void imagesComeFromTheTargetMessage() {
        stubTarget(Image.from("QUJD", "image/jpeg"));
        ResendTargetResolver.ResendTarget target = resolver().resolve(command(null, List.of()));

        assertEquals(1, target.images().size());
        assertEquals("QUJD", target.images().getFirst().getBase64Data());
        assertEquals("image/jpeg", target.images().getFirst().getMimeType());
    }

    @Test
    @DisplayName("请求体带图片或图片地址一律拒绝：静默忽略等于允许「换了图」的假重发")
    void requestBodyImagesAreRejected() {
        stubTarget(Image.from("QUJD", "image/jpeg"));

        ClientException byUrl = assertThrows(ClientException.class,
                () -> resolver().resolve(command(null, List.of("data:image/png;base64,QUJD"))));
        assertTrue(byUrl.getMessage().contains("重发沿用原提问的图片"), byUrl.getMessage());

        ClientException byFile = assertThrows(ClientException.class, () -> resolver().resolve(
                command(List.of(new MockMultipartFile("image", "new.png", "image/png", new byte[]{1})), List.of())));
        assertTrue(byFile.getMessage().contains("重发沿用原提问的图片"), byFile.getMessage());
    }

    @Test
    @DisplayName("命令里的图片地址不会被解析：用户消息的图片只来自目标消息")
    void requestImageAddressesAreNeverParsedIntoTheUserMessage() {
        stubTarget(Image.from("QUJD", "image/jpeg"));
        RuntimeContext context = preparer().prepareForResend(
                command(null, List.of("data:image/png;base64,REVC")),
                new ResendTargetResolver.ResendTarget(TURN_ID, List.of(),
                        new ResendSnapshot("当时的系统提示词", List.of()), List.of(Image.from("QUJD", "image/jpeg"))));

        List<Image> images = imagesOf(context.pendingUserMessage());
        assertEquals(1, images.size(), "按请求体的地址解析图片，就会把原图换成另一张");
        assertEquals("QUJD", images.getFirst().getBase64Data());
    }

    @Test
    @DisplayName("原提问本来没有图片时，重发也不去请求体里找图片")
    void targetWithoutImagesStaysWithoutImages() {
        stubTarget();
        RuntimeContext context = preparer().prepareForResend(
                command(List.of(new MockMultipartFile("image", "new.png", "image/png", new byte[]{1})), List.of()),
                new ResendTargetResolver.ResendTarget(TURN_ID, List.of(),
                        new ResendSnapshot("当时的系统提示词", List.of()), List.of()));

        assertTrue(imagesOf(context.pendingUserMessage()).isEmpty());
    }

    @Test
    @DisplayName("重发缺少目标轮次时明确失败，不猜也不回落到请求体")
    void missingTargetFailsLoudly() {
        ClientException noTarget = assertThrows(ClientException.class,
                () -> preparer().prepareForResend(command(null, List.of()), null));
        assertTrue(noTarget.getMessage().contains("重发缺少目标轮次"), noTarget.getMessage());
    }

    private List<Image> imagesOf(UserMessageEntity message) {
        return message.getContent().stream()
                .filter(content -> content instanceof ImageContent)
                .map(content -> ((ImageContent) content).getImage())
                .toList();
    }

    private ResendTargetResolver resolver() {
        return new ResendTargetResolver(messages, turns, executions);
    }

    private void stubTarget(Image... images) {
        when(messages.findUserMessage(MESSAGE_ID)).thenReturn(Result.success(
                new SessionMessageQueryService.UserMessageRead(SessionMessageVO.builder()
                        .id(MESSAGE_ID).turnId(TURN_ID).sessionId(SESSION_ID).type("USER").build(),
                        List.of(images))));
        when(turns.findByIds(List.of(TURN_ID))).thenReturn(Map.of(TURN_ID,
                ChatTurn.builder().id(TURN_ID).sessionId(SESSION_ID).executionId(EXECUTION_ID).build()));
        when(executions.findById(String.valueOf(EXECUTION_ID))).thenReturn(Optional.of(Execution.builder()
                .id(String.valueOf(EXECUTION_ID))
                .agentRequest(AgentRequest.builder().contextSpec(ContextSpec.builder()
                        .systemPrompt("当时的系统提示词").memory(List.of())
                        .context(List.of(UserMessageEntity.from("原问题"))).build()).build())
                .build()));
    }

    private RequestPreparer preparer() {
        SessionService sessions = mock(SessionService.class);
        when(sessions.findById(SESSION_ID)).thenReturn(Result.success(SessionVO.builder().id(SESSION_ID).build()));
        ModelContextService modelContext = mock(ModelContextService.class);
        when(modelContext.find(SESSION_ID)).thenReturn(Optional.empty());
        SettingsProvider settings = mock(SettingsProvider.class);
        when(settings.current()).thenReturn(Optional.of(new SettingsView(null, AgentPermissionMode.FULL_ACCESS,
                null, MODEL_ID, null, null, null, null, 1)));
        ModelService models = mock(ModelService.class);
        when(models.resolveRuntimeConfig(eq(MODEL_ID), any())).thenReturn(new RuntimeModel(
                ModelConfig.builder().baseUrl("https://example.invalid").apiKey("k").modelName("m").build(), false));
        return RequestPreparerTestSupport.builder()
                .sessionService(sessions)
                .modelContextService(modelContext)
                .settingsProvider(settings)
                .modelService(models)
                .build();
    }

    private static ChatCommand command(List<MultipartFile> files, List<String> urls) {
        return new ChatCommand("改写后的提问", SESSION_ID, null, null, MESSAGE_ID, null, false, files, urls);
    }
}
