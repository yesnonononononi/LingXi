package com.summit.dp.shared.utils;

import com.summit.core.agent.Image;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.dp.execution.RuntimeConfigurationTestSupport;
import com.summit.dp.session.InMemorySessionDraftImageStore;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.workflow.application.chat.ChatCommand;
import com.summit.dp.workflow.application.chat.ChatImageResolver;
import com.summit.dp.workflow.application.chat.RequestPreparer;
import com.summit.dp.workflow.application.chat.RequestPreparerTestSupport;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import com.summit.dp.turn.domain.model.SubmitMode;

class ChatImageResolverTest {

    private static final long SESSION = 42L;

    private final InMemorySessionDraftImageStore drafts = new InMemorySessionDraftImageStore();
    private final ChatImageResolver resolver = new ChatImageResolver(drafts);

    /** 先按上传接口的形态落一张草稿图，返回它的标识。 */
    private String uploaded(String name, String content) {
        return drafts.store(SESSION, mime(name), name, content.getBytes(StandardCharsets.UTF_8)).id();
    }

    private static String mime(String name) {
        return name.endsWith(".jpg") || name.endsWith(".jpeg") ? "image/jpeg" : "image/png";
    }

    @Test
    void draftImagesKeepEveryImageAndMimeTypeWithoutRequiringUrls() {
        String first = uploaded("first.png", "png");
        String second = uploaded("second.jpg", "jpeg");

        List<Image> images = resolver.resolve(SESSION, List.of(first, second), null);

        assertEquals(2, images.size());
        assertEquals("cG5n", images.get(0).getBase64Data());
        assertEquals("image/png", images.get(0).mimeType());
        assertEquals("anBlZw==", images.get(1).getBase64Data());
        assertEquals("image/jpeg", images.get(1).mimeType());
    }

    @Test
    void urlOnlyInputsKeepRemoteAndDataUrlImagesInOrder() {
        List<Image> images = resolver.resolve(SESSION, null, List.of("https://example.com/first.png", "data:image/jpeg;base64,anBlZw=="));
        assertEquals(2, images.size());
        assertEquals("https://example.com/first.png", images.get(0).getUrl().toString());
        assertEquals("anBlZw==", images.get(1).getBase64Data());
        assertEquals("image/jpeg", images.get(1).mimeType());
    }

    @Test
    void draftImagesComeFirstAndUrlsFollowInTheirOwnOrder() {
        String draft = uploaded("first.png", "png");
        List<Image> images = resolver.resolve(SESSION, List.of(draft),
                List.of("https://example.com/second.png", "https://example.com/third.png"));
        assertEquals(3, images.size());
        assertEquals("cG5n", images.get(0).getBase64Data());
        assertEquals("https://example.com/second.png", images.get(1).getUrl().toString());
        assertEquals("https://example.com/third.png", images.get(2).getUrl().toString());
    }

    @Test
    void textOnlyCommandsAndEmptyInputsRemainCompatible() {
        assertEquals(List.of(), resolver.resolve(SESSION, null, null));
        assertEquals(List.of(), resolver.resolve(SESSION, List.of(" ", ""), List.of(" ")));
    }

    @Test
    void requestPreparerBuildsOneUserMessageContainingAllImages() {
        String first = uploaded("first.png", "png");
        String second = uploaded("second.jpg", "jpeg");
        RequestPreparer preparer = RequestPreparerTestSupport.builder()
                .chatImageResolver(resolver)
                .runtimeConfigurations(RuntimeConfigurationTestSupport.create())
                .build();
        ChatCommand command = new ChatCommand("比较两张图片", SESSION, null, null, null, null, SubmitMode.AUTO,
                List.of(first, second), null);
        UserMessageEntity message = preparer.buildUserMessage(command, SESSION);
        assertEquals(3, message.getContent().size());
        assertEquals("比较两张图片", message.text());
    }

    @Test
    void rejectsLostImagesAndInvalidDataUrlsWithBusinessMessages() {
        // 草稿里的图已经不在（被发送或清理过）：必须是可展示的中文提示，而不是空图静默下发。
        assertEquals("图片已失效，请重新上传", assertThrows(ClientException.class,
                () -> resolver.resolve(SESSION, List.of("0123456789abcdef0123456789abcdef"), null)).getMessage());
        assertThrows(ClientException.class, () -> resolver.resolve(SESSION, null, List.of("data:image/png;base64,")));
        assertThrows(ClientException.class, () -> resolver.resolve(SESSION, null, List.of("data:text/plain;base64,eA==")));
    }

    @Test
    void acceptsTheDomainLimitForDraftImagesAndAddresses() {
        List<String> ids = IntStream.range(0, SessionMessage.MAX_IMAGE_COUNT)
                .mapToObj(index -> uploaded("image" + index + ".png", "png")).toList();
        List<String> urls = IntStream.range(0, SessionMessage.MAX_IMAGE_COUNT)
                .mapToObj(index -> "https://example.com/" + index + ".png").toList();
        assertEquals(SessionMessage.MAX_IMAGE_COUNT, assertDoesNotThrow(() -> resolver.resolve(SESSION, ids, null)).size());
        assertEquals(SessionMessage.MAX_IMAGE_COUNT, assertDoesNotThrow(() -> resolver.resolve(SESSION, null, urls)).size());
        // 两条通道合计计数：草稿图 4 张 + 地址 5 个正好是上限。
        assertEquals(SessionMessage.MAX_IMAGE_COUNT, assertDoesNotThrow(() ->
                resolver.resolve(SESSION, ids.subList(0, 4), urls.subList(0, 5))).size());
        // 各自都够上限时再叠加就超了：合计口径不能退化成「取较大者」。
        assertThrows(ClientException.class, () -> resolver.resolve(SESSION, ids, urls));
    }

    @Test
    void rejectsExcessImagesBeforeReadingAnyDraftFile() {
        List<String> ids = IntStream.rangeClosed(0, SessionMessage.MAX_IMAGE_COUNT)
                .mapToObj(index -> "ffffffffffffffffffffffffffffffff").toList();
        String expected = "每条消息最多上传 " + SessionMessage.MAX_IMAGE_COUNT + " 张图片";
        // 数量先于读字节校验：超限时根本不该去碰草稿文件（上面的 id 全都不存在）。
        assertEquals(expected, assertThrows(ClientException.class,
                () -> resolver.resolve(SESSION, ids, null)).getMessage());
        List<String> urls = IntStream.rangeClosed(0, SessionMessage.MAX_IMAGE_COUNT)
                .mapToObj(index -> "https://example.com/" + index + ".png").toList();
        assertEquals(expected, assertThrows(ClientException.class,
                () -> resolver.resolve(SESSION, null, urls)).getMessage());
    }
}
