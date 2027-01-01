package com.summit.lx.workflow.application.chat;

import com.summit.core.agent.Image;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.conversation.message.content.ImageContent;
import com.summit.core.conversation.message.content.TextContent;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.session.InMemorySessionAttachmentStore;
import com.summit.lx.session.InMemorySessionDraftImageStore;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.session.application.service.SessionService;
import com.summit.lx.session.domain.model.CodeReviewSchema;
import com.summit.lx.session.domain.model.ImageReviewSchema;
import com.summit.lx.session.domain.model.SkillSchema;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.utils.UploadRules;
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.skill.application.service.SkillBlockRenderer;
import com.summit.lx.skill.application.service.SkillQueryService;
import com.summit.lx.skill.application.vo.SkillDetailVO;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.application.chat.schema.formatter.ChatInputSchemaFormatter;
import com.summit.lx.workflow.application.chat.schema.formatter.SkillFormatterStrategy;
import com.summit.lx.workflow.infrastructure.document.DocumentExtractorRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 新消息受理路径上的输入 Schema 集成（设计第 6 章、第 10 章验收清单第 6 条）。
 *
 * <p>守四件事：评论图只进模型通道，<b>不</b>变成普通消息附件、<b>不</b>出现在气泡的展示图片里；
 * 图片张数上限把评论图算进总数；纯图片评论（没有自由文本）不算空消息；
 * 评论渲染进正文之后才判长度上限（格式化前判会漏掉长评论）。</p>
 */
class RequestPreparerInputSchemaTest {

    private static final long SESSION_ID = 10L;
    private static final long MODEL_ID = 7L;

    private final InMemorySessionAttachmentStore attachments = new InMemorySessionAttachmentStore();
    private final InMemorySessionDraftImageStore drafts = new InMemorySessionDraftImageStore();

    private RequestPreparer preparer() {
        return preparer(new ChatInputRules(200_000));
    }

    private RequestPreparer preparer(ChatInputRules rules) {
        return RequestPreparerTestSupport.builder()
                .sessionService(mockSessionService())
                .modelContextService(mockModelContextService())
                .settingsProvider(mockSettingsProvider())
                .modelService(mockModelService())
                .chatInputRules(rules)
                .sessionAttachments(attachments)
                .sessionDraftImageStore(drafts)
                .chatImageResolver(new ChatImageResolver(drafts))
                .chatDocumentResolver(ChatDocumentResolverFixtures.resolver(
                        attachments, new DocumentExtractorRegistry(List.of()), rules))
                .build();
    }

    private String archive(String name, byte[] bytes) {
        return attachments.store(SESSION_ID, UploadRules.requireSupportedImage("image/png"), name, bytes).id();
    }

    private static ChatCommand command(String input, List<com.summit.lx.session.domain.model.ChatInputSchema> schemas,
                                       String... draftImageIds) {
        return ChatCommand.builder()
                .input(input)
                .target(ChatCommand.Target.ofSession(SESSION_ID))
                .plan(false)
                .attachments(ChatCommand.Attachments.of(List.of(draftImageIds), List.of(), List.of()))
                .inputSchemas(schemas)
                .build();
    }

    private static List<Image> imagesOf(UserMessageEntity message) {
        return message.getContent().stream()
                .filter(content -> content instanceof ImageContent)
                .map(content -> ((ImageContent) content).getImage())
                .toList();
    }

    @Test
    @DisplayName("评论图只进模型通道：不进普通附件，也不出现在气泡的展示图片里")
    void commentImagesStayOutOfAttachmentsAndDisplayEntity() {
        String primary = archive("panel.png", new byte[]{1});
        String cropA = archive("crop-a.png", new byte[]{2});
        String cropB = archive("crop-b.png", new byte[]{3});
        ImageReviewSchema schema = new ImageReviewSchema(new ImageReviewSchema.ImageRef(null, primary, "panel.png"),
                List.of(new ImageReviewSchema.Item(new ImageReviewSchema.ImageRef(null, cropA, "crop-a.png"),
                                new ImageReviewSchema.NormalizedRect(0.1, 0.1, 0.2, 0.2), "图标缩小"),
                        new ImageReviewSchema.Item(new ImageReviewSchema.ImageRef(null, cropB, "crop-b.png"),
                                new ImageReviewSchema.NormalizedRect(0.5, 0.5, 0.3, 0.3), "换个颜色")));

        RuntimeContext context = preparer().prepare(command("帮我改这两处", List.of(schema)));

        assertEquals(3, imagesOf(context.pendingUserMessage()).size(), "主图 + 两条裁剪必须都进模型通道");
        assertTrue(context.pendingUserMessage().text().contains("第 1 张图片"));
        assertTrue(context.pendingUserMessage().text().contains("第 3 张图片"));
        assertTrue(imagesOf(context.displayUserMessage()).isEmpty(),
                "评论图不得出现在气泡的展示图片里（否则同一张图会渲染两次）");
        assertTrue(context.userAttachments().isEmpty(),
                "评论图不得变成普通消息附件：它们只以 Schema 引用形态随消息保存");
        assertEquals(List.of(schema), context.inputSchemas(),
                "归档态 Schema（引用带会话附件标识）随消息落库，重发与历史回放直接复用");
    }

    @Test
    @DisplayName("图片张数上限把评论图算进总数：8 张普通图 + 主图 + 裁剪图 = 10 张，拒绝")
    void imageLimitCountsCommentImages() {
        List<String> draftIds = new ArrayList<>();
        for (int index = 0; index < 8; index++) {
            draftIds.add(drafts.put(SESSION_ID, "shot-" + index + ".png", new byte[]{(byte) index}));
        }
        ImageReviewSchema schema = new ImageReviewSchema(
                new ImageReviewSchema.ImageRef(null, archive("panel.png", new byte[]{9}), "panel.png"),
                List.of(new ImageReviewSchema.Item(
                        new ImageReviewSchema.ImageRef(null, archive("crop.png", new byte[]{10}), "crop.png"),
                        new ImageReviewSchema.NormalizedRect(0.1, 0.1, 0.2, 0.2), "图标缩小")));

        ClientException rejected = assertThrows(ClientException.class,
                () -> preparer().prepare(command("这些图都看一下", List.of(schema),
                        draftIds.toArray(String[]::new))));
        assertEquals("每条消息最多上传 9 张图片", rejected.getMessage());
    }

    @Test
    @DisplayName("纯图片评论（没有自由文本）不算空消息，照常受理")
    void imageReviewWithoutFreeTextIsNotAnEmptyMessage() {
        String primary = archive("panel.png", new byte[]{1});
        String crop = archive("crop.png", new byte[]{2});
        ImageReviewSchema schema = new ImageReviewSchema(new ImageReviewSchema.ImageRef(null, primary, "panel.png"),
                List.of(new ImageReviewSchema.Item(new ImageReviewSchema.ImageRef(null, crop, "crop.png"),
                        new ImageReviewSchema.NormalizedRect(0.1, 0.1, 0.2, 0.2), "图标缩小")));

        RuntimeContext context = assertDoesNotThrow(
                () -> preparer().prepare(command("", List.of(schema))));

        assertEquals(1, context.inputSchemas().size());
        assertTrue(context.pendingUserMessage().text().contains("请结合以下主图片与局部裁剪评论逐条处理"),
                "评论渲染出的正文本身就是提问内容");
    }

    @Test
    @DisplayName("长度上限按格式化后的正文判：长评论会被 chatInputRules 拦下")
    void overlongFormattedTextIsRejected() {
        String primary = archive("panel.png", new byte[]{1});
        String crop = archive("crop.png", new byte[]{2});
        ImageReviewSchema schema = new ImageReviewSchema(new ImageReviewSchema.ImageRef(null, primary, "panel.png"),
                List.of(new ImageReviewSchema.Item(new ImageReviewSchema.ImageRef(null, crop, "crop.png"),
                        new ImageReviewSchema.NormalizedRect(0.1, 0.1, 0.2, 0.2), "这是一段很长很长的评论正文".repeat(3))));

        ClientException rejected = assertThrows(ClientException.class,
                () -> preparer(new ChatInputRules(30)).prepare(command("短句", List.of(schema))));
        assertEquals("输入内容不能超过 30 个字符", rejected.getMessage());
    }

    @Test
    @DisplayName("代码行评论同样算内容：只带行评论、正文留空也受理")
    void codeReviewIsAlsoContent() {
        CodeReviewSchema schema = new CodeReviewSchema("D:/Code/LingXi/src/ChatCommand.java",
                List.of(new CodeReviewSchema.Item(18, 18, List.of("public record ChatCommand("), "补上 inputSchemas")));

        RuntimeContext context = preparer().prepare(command("", List.of(schema)));

        assertTrue(context.pendingUserMessage().text().contains("请处理下面这些代码行评论"));
        assertEquals(List.of(schema), context.inputSchemas());
        assertTrue(context.userAttachments().isEmpty(), "行评论不产生附件");
    }

    @Test
    @DisplayName("携带 browser-control 技能时注入技能正文与三出口硬约束，普通技能不注入浏览器约束")
    void browserControlSkillAppendsBrowserRoundGuidanceOnlyForBrowserSkill() {
        SkillQueryService skillQueryService = mock(SkillQueryService.class);
        when(skillQueryService.skillDetail(Agent.BUILTIN_KEY_BROWSER_CONTROL)).thenReturn(
                new SkillDetailVO(Agent.BUILTIN_KEY_BROWSER_CONTROL, "browser desc",
                        "D:/skills/browser-control/SKILL.md", "# Browser Rules"));
        when(skillQueryService.skillDetail("other-skill")).thenReturn(
                new SkillDetailVO("other-skill", "other desc",
                        "D:/skills/other-skill/SKILL.md", "# Other Rules"));
        ChatInputRules rules = new ChatInputRules(200_000);
        ChatInputSchemaFormatter formatter = new ChatInputSchemaFormatter(
                List.of(new SkillFormatterStrategy(skillQueryService, new SkillBlockRenderer())), rules);
        RequestPreparer customPreparer = RequestPreparerTestSupport.builder()
                .sessionService(mockSessionService())
                .modelContextService(mockModelContextService())
                .settingsProvider(mockSettingsProvider())
                .modelService(mockModelService())
                .chatInputRules(rules)
                .chatInputSchemaFormatter(formatter)
                .sessionAttachments(attachments)
                .sessionDraftImageStore(drafts)
                .chatImageResolver(new ChatImageResolver(drafts))
                .chatDocumentResolver(ChatDocumentResolverFixtures.resolver(
                        attachments, new DocumentExtractorRegistry(List.of()), rules))
                .build();

        RuntimeContext browserCtx = customPreparer.prepare(
                command("帮我打开控制台", List.of(new SkillSchema(Agent.BUILTIN_KEY_BROWSER_CONTROL))));
        assertTrue(browserCtx.pendingUserMessage().text().contains("# Browser Rules"), "技能正文必须注入模型消息");
        assertTrue(browserCtx.pendingUserMessage().text().contains("[浏览器执行硬约束]"),
                "browser-control 技能轮次必须追加三出口执行硬约束");
        assertEquals("帮我打开控制台", browserCtx.displayUserMessage().text(), "展示原文不得被硬约束污染");

        RuntimeContext otherCtx = customPreparer.prepare(
                command("按其它技能执行", List.of(new SkillSchema("other-skill"))));
        assertTrue(otherCtx.pendingUserMessage().text().contains("# Other Rules"));
        assertFalse(otherCtx.pendingUserMessage().text().contains("[浏览器执行硬约束]"),
                "非 browser-control 技能不得混入浏览器执行硬约束");
    }

    @Test
    @DisplayName("外部 ACP 根会话允许手选普通技能展开注入，但拒绝内置 browser-control 技能")
    void externalAcpAllowsGeneralSkillAndRejectsBrowserControlSkill() {
        long externalAgentId = 99L;
        String peerKey = "codex";
        SessionService sessions = mock(SessionService.class);
        when(sessions.findById(SESSION_ID)).thenReturn(Result.success(
                SessionVO.builder().id(SESSION_ID).executorAgentId(externalAgentId).build()));

        AgentVO externalAgent = new AgentVO();
        externalAgent.setId(externalAgentId);
        externalAgent.setName("OpenAI Codex");
        externalAgent.setKind(AgentKind.EXTERNAL.name());
        externalAgent.setExternalPeerKey(peerKey);
        externalAgent.setFollowDefaultPermission(false);
        externalAgent.setPermissionMode("DELEGATED_APPROVAL");
        AgentService agents = mock(AgentService.class);
        when(agents.findById(externalAgentId)).thenReturn(Result.success(externalAgent));

        AcpPeerRegistryService peers = mock(AcpPeerRegistryService.class);
        when(peers.requireDelegatable(peerKey)).thenReturn(AcpPeer.builder()
                .peerKey(peerKey).name("OpenAI Codex").command("npx").enabled(true).build());

        SkillQueryService skillQueryService = mock(SkillQueryService.class);
        when(skillQueryService.skillDetail("code-review")).thenReturn(
                new SkillDetailVO("code-review", "review desc",
                        "D:/skills/code-review/SKILL.md", "# Review Checklist"));
        ChatInputRules rules = new ChatInputRules(200_000);
        ChatInputSchemaFormatter formatter = new ChatInputSchemaFormatter(
                List.of(new SkillFormatterStrategy(skillQueryService, new SkillBlockRenderer())), rules);
        RequestPreparer externalPreparer = RequestPreparerTestSupport.builder()
                .sessionService(sessions)
                .agentService(agents)
                .acpPeerRegistryService(peers)
                .modelContextService(mockModelContextService())
                .settingsProvider(mockSettingsProvider())
                .chatInputRules(rules)
                .chatInputSchemaFormatter(formatter)
                .sessionAttachments(attachments)
                .sessionDraftImageStore(drafts)
                .chatImageResolver(new ChatImageResolver(drafts))
                .chatDocumentResolver(ChatDocumentResolverFixtures.resolver(
                        attachments, new DocumentExtractorRegistry(List.of()), rules))
                .build();

        RuntimeContext allowed = externalPreparer.prepare(
                command("审查这次改动", List.of(new SkillSchema("code-review"))));
        assertTrue(allowed.agent().isExternal());
        assertTrue(allowed.pendingUserMessage().text().contains("[技能: code-review]"));
        assertTrue(allowed.pendingUserMessage().text().contains("# Review Checklist"));
        assertFalse(allowed.pendingUserMessage().text().contains("[浏览器执行硬约束]"));
        assertEquals("审查这次改动", allowed.displayUserMessage().text());
        assertEquals(List.of(new SkillSchema("code-review")), allowed.inputSchemas());

        ClientException rejected = assertThrows(ClientException.class, () -> externalPreparer.prepare(
                command("打开页面", List.of(new SkillSchema(Agent.BUILTIN_KEY_BROWSER_CONTROL)))));
        assertTrue(rejected.getMessage().contains("browser-control"),
                "拒绝文案应明确点名 browser-control，实际: " + rejected.getMessage());
    }

    @Test
    @DisplayName("纯图片轮次不放空文本块：无正文就只发图片块，有正文时正文仍在最前")
    void imageOnlyTurnCarriesNoBlankTextContent() {
        String first = drafts.put(SESSION_ID, "shot-a.png", new byte[]{1});
        String second = drafts.put(SESSION_ID, "shot-b.png", new byte[]{2});

        RuntimeContext imageOnly = preparer().prepare(command("", List.of(), first, second));

        assertTrue(imageOnly.pendingUserMessage().getContent().stream()
                        .noneMatch(TextContent.class::isInstance),
                "空 TextContent 进不了模型请求：Anthropic 会丢掉它，OpenAI 会照发空文本块");
        assertEquals(2, imagesOf(imageOnly.pendingUserMessage()).size());
        assertEquals("", imageOnly.pendingUserMessage().text());

        RuntimeContext withText = preparer().prepare(command("这两张图哪里不同", List.of(), first, second));

        TextContent text = assertInstanceOf(TextContent.class,
                withText.pendingUserMessage().getContent().getFirst());
        assertEquals("这两张图哪里不同", text.getText());
        assertEquals(2, imagesOf(withText.pendingUserMessage()).size());
    }

    private SessionService mockSessionService() {
        SessionService sessions = mock(SessionService.class);
        when(sessions.findById(SESSION_ID)).thenReturn(Result.success(SessionVO.builder().id(SESSION_ID).build()));
        return sessions;
    }

    private ModelContextService mockModelContextService() {
        ModelContextService modelContext = mock(ModelContextService.class);
        when(modelContext.find(SESSION_ID)).thenReturn(Optional.empty());
        return modelContext;
    }

    private SettingsProvider mockSettingsProvider() {
        SettingsProvider settings = mock(SettingsProvider.class);
        when(settings.current()).thenReturn(Optional.of(SettingsView.builder()
                .modelId(MODEL_ID).teamSize(1).build()));
        return settings;
    }

    private ModelService mockModelService() {
        ModelService models = mock(ModelService.class);
        when(models.resolveRuntimeConfig(eq(MODEL_ID), any())).thenReturn(new RuntimeModel(
                TextModelConfig.builder().baseUrl("https://example.invalid").apiKey("k").modelName("m").build(), true));
        return models;
    }
}
