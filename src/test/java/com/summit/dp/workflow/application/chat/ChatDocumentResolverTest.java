package com.summit.dp.workflow.application.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.dp.execution.RuntimeConfigurationTestSupport;
import com.summit.dp.session.infrastructure.attachment.LocalSessionAttachmentStore;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.utils.UploadRules;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.workflow.infrastructure.document.*;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ChatDocumentResolverTest {

    private static final long SESSION = 77L;

    @TempDir
    Path tempDir;

    private final DocumentExtractorRegistry registry = new DocumentExtractorRegistry(List.of(
            new DocxTextExtractor(),
            new PptxTextExtractor(),
            new XlsxTextExtractor(),
            new PlainTextExtractor()
    ));

    @Test
    void composesDocumentsWithFencesAndEscalatesBackticks() throws IOException {
        LocalSessionAttachmentStore store = new LocalSessionAttachmentStore(tempDir.toString(), new ObjectMapper());
        String docxId = store.store(
                SESSION,
                UploadRules.requireSupportedDocument("方案.docx", ""),
                "方案.docx",
                docxBytes("文档第一行", "文档第二行")
        ).id();
        String mdId = store.store(
                SESSION,
                UploadRules.requireSupportedDocument("片段.md", ""),
                "片段.md",
                "正文\n```java\nSystem.out.println(1);\n```".getBytes(StandardCharsets.UTF_8)
        ).id();

        ChatDocumentResolver resolver = ChatDocumentResolverFixtures.resolver(store, registry, new ChatInputRules(200_000));
        ChatDocumentResolver.ResolvedDocuments resolved = resolver.resolve(SESSION, "请总结这两份材料", List.of(docxId, mdId));
        String composed = resolved.modelText();

        assertTrue(composed.startsWith("请总结这两份材料\n\n[文档: 方案.docx]\n```\n"));
        assertTrue(composed.contains("文档第一行\n文档第二行\n```"));
        assertTrue(composed.contains("[文档: 片段.md]\n````\n正文\n```java\nSystem.out.println(1);\n```\n````"));
        assertEquals("请总结这两份材料", resolved.displayText());
        assertEquals(2, resolved.attachments().size());
        assertEquals(docxId, resolved.attachments().get(0).id());
        assertNull(resolved.attachments().get(0).pageCount());
    }

    /**
     * {@code @} 引用的工作区文件：模型通道的块标题取工作区相对路径（模型不必再搜一遍才能定位），
     * 不合法的来源路径回退文件名，绝不把宿主绝对路径写进上下文。
     */
    @Test
    void labelsMentionedWorkspaceFileWithRelativeSourcePath() {
        LocalSessionAttachmentStore store = new LocalSessionAttachmentStore(tempDir.toString(), new ObjectMapper());
        byte[] source = "class Demo {}".getBytes(StandardCharsets.UTF_8);
        UploadRules.ResolvedAttachmentType java = UploadRules.requireSupportedDocument("Demo.java", "");
        String relativeId = store.store(SESSION, java, "Demo.java", source, "src/main/java/Demo.java").id();
        String absoluteId = store.store(SESSION, java, "Demo.java", source, "D:\\projects\\Demo.java").id();

        ChatDocumentResolver resolver = ChatDocumentResolverFixtures.resolver(store, registry, new ChatInputRules(200_000));

        assertTrue(resolver.resolve(SESSION, "改一下", List.of(relativeId)).modelText()
                .contains("[文档: src/main/java/Demo.java]"));
        String absoluteText = resolver.resolve(SESSION, "", List.of(absoluteId)).modelText();
        assertTrue(absoluteText.startsWith("[文档: Demo.java]"), "绝对路径必须被丢弃: " + absoluteText);
        assertFalse(absoluteText.contains("projects"), "不得把宿主路径写进模型上下文");
    }

    @Test
    void allowsDocumentOnlyMessagesViaRequestPreparer() throws IOException {
        LocalSessionAttachmentStore store = new LocalSessionAttachmentStore(tempDir.toString(), new ObjectMapper());
        String docId = store.store(
                SESSION,
                UploadRules.requireSupportedDocument("需求.docx", ""),
                "需求.docx",
                docxBytes("核心需求正文")
        ).id();

        ChatInputRules rules = new ChatInputRules(200_000);
        ChatDocumentResolver docResolver = ChatDocumentResolverFixtures.resolver(store, registry, rules);
        RequestPreparer preparer = RequestPreparerTestSupport.builder()
                .chatInputRules(rules)
                .sessionAttachments(store)
                .chatDocumentResolver(docResolver)
                .runtimeConfigurations(RuntimeConfigurationTestSupport.create())
                .build();

        ChatCommand command = ChatCommand.builder()
                .input("   ")
                .target(ChatCommand.Target.ofSession(SESSION))
                .mode(SubmitMode.AUTO)
                .attachments(ChatCommand.Attachments.of(List.of(), List.of(), List.of(docId)))
                .build();

        UserMessageEntity userMessage = preparer.buildUserMessage(command, SESSION);
        assertEquals("[文档: 需求.docx]\n```\n核心需求正文\n```", userMessage.text());
    }

    @Test
    void rejectsMissingOrOverLimitDocumentsExplicitly() {
        LocalSessionAttachmentStore store = new LocalSessionAttachmentStore(tempDir.toString(), new ObjectMapper());
        String textId = store.store(
                SESSION,
                UploadRules.requireSupportedDocument("long.txt", ""),
                "long.txt",
                "这是一段超过限制的文本内容".repeat(20).getBytes(StandardCharsets.UTF_8)
        ).id();

        ChatDocumentResolver tightResolver = ChatDocumentResolverFixtures.resolver(store, registry, new ChatInputRules(80));
        assertThrows(ClientException.class, () -> tightResolver.resolve(SESSION, "看看", List.of(textId)));

        ChatDocumentResolver normalResolver = ChatDocumentResolverFixtures.resolver(store, registry, new ChatInputRules(200_000));
        assertThrows(ClientException.class,
                () -> normalResolver.resolve(SESSION, "看看", List.of("0123456789abcdef0123456789abcdef")));
    }

    /**
     * 单份文档各自都放得下、累加后越界：报错必须点名是哪一份。
     *
     * <p>不点名的话用户看到的是「输入内容不能超过 N 个字符」，根本不知道该删哪一份。</p>
     */
    @Test
    void namesTheDocumentThatOverflowsTheAccumulatedBudget() {
        LocalSessionAttachmentStore store = new LocalSessionAttachmentStore(tempDir.toString(), new ObjectMapper());
        byte[] sixtyChars = "甲".repeat(60).getBytes(StandardCharsets.UTF_8);
        String firstId = store.store(SESSION, UploadRules.requireSupportedDocument("a.txt", ""), "a.txt", sixtyChars).id();
        String secondId = store.store(SESSION, UploadRules.requireSupportedDocument("b.txt", ""), "b.txt", sixtyChars).id();

        // 100 字符：单份 60 字符的文档连同标题围栏约 80 字符，放得下；两份累加必越界。
        ChatDocumentResolver resolver = ChatDocumentResolverFixtures.resolver(store, registry, new ChatInputRules(100));
        assertDoesNotThrow(() -> resolver.resolve(SESSION, "", List.of(firstId)));

        ClientException overflow = assertThrows(ClientException.class,
                () -> resolver.resolve(SESSION, "", List.of(firstId, secondId)));
        assertTrue(overflow.getMessage().contains("b.txt"), "越界必须点名第二份文档: " + overflow.getMessage());
    }

    /**
     * 正文含反引号时围栏会加长，提取阶段的固定开销估不出来 —— 这段差额只能由拼装后的累加判定收口。
     *
     * <p>把这道判定放宽，越界就会漂到最后 {@code chatInputRules.check}，报错变成「输入内容不能超过
     * N 个字符」且不提文件名，正是本条要拦住的形态。</p>
     */
    @Test
    void rejectsDocumentWhoseFenceGrowthPushesItOverBudget() {
        LocalSessionAttachmentStore store = new LocalSessionAttachmentStore(tempDir.toString(), new ObjectMapper());
        String backticks = "`".repeat(60);
        String id = store.store(SESSION, UploadRules.requireSupportedDocument("a.txt", ""), "a.txt",
                backticks.getBytes(StandardCharsets.UTF_8)).id();

        ChatDocumentResolver resolver = ChatDocumentResolverFixtures.resolver(store, registry, new ChatInputRules(80));
        ClientException overflow = assertThrows(ClientException.class,
                () -> resolver.resolve(SESSION, "", List.of(id)));
        assertTrue(overflow.getMessage().contains("a.txt"), "越界必须点名这份文档: " + overflow.getMessage());
    }

    @Test
    void buildsIndexCardForPdfAndLeavesPdfAttachmentOnDisk() throws IOException {
        LocalSessionAttachmentStore store = new LocalSessionAttachmentStore(tempDir.toString(), new ObjectMapper());
        String docxId = store.store(SESSION, UploadRules.requireSupportedDocument("说明.docx", ""),
                "说明.docx", docxBytes("普通文档正文")).id();
        String pdfId = store.store(SESSION, UploadRules.requireSupportedDocument("手册.pdf", "application/pdf"),
                "手册.pdf", pdfBytes(3)).id();

        ChatDocumentResolver resolver = ChatDocumentResolverFixtures.resolver(store, registry, new ChatInputRules(200_000));
        ChatDocumentResolver.ResolvedDocuments resolved = resolver.resolve(SESSION, "请查阅", List.of(docxId, pdfId));

        assertNotNull(resolved.modelText());
        assertTrue(resolved.modelText().contains("[文档: 说明.docx]"));
        assertTrue(resolved.modelText().contains("[文档: 手册.pdf]"));
        assertTrue(resolved.modelText().contains("attachmentId: " + pdfId));
        assertTrue(resolved.modelText().contains("总页数: 3 页"));
        assertEquals("请查阅", resolved.displayText());
        assertEquals(2, resolved.attachments().size());
        assertEquals(3, resolved.attachments().get(1).pageCount());
        assertTrue(store.locate(SESSION, docxId).isPresent(), "文档原件应随会话保留供卡片打开");
        assertTrue(store.locate(SESSION, pdfId).isPresent(), "PDF 原件应随会话保留供分页读取");
    }

    @Test
    void rejectsEncryptedPdfAttachmentEarly() throws IOException {
        LocalSessionAttachmentStore store = new LocalSessionAttachmentStore(tempDir.toString(), new ObjectMapper());
        byte[] encrypted;
        try (PDDocument doc = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.protect(new StandardProtectionPolicy("owner", "user", new AccessPermission()));
            doc.save(out);
            encrypted = out.toByteArray();
        }
        String pdfId = store.store(SESSION, UploadRules.requireSupportedDocument("加密.pdf", "application/pdf"),
                "加密.pdf", encrypted).id();

        ChatDocumentResolver resolver = ChatDocumentResolverFixtures.resolver(store, registry, new ChatInputRules(200_000));
        ClientException rejected = assertThrows(ClientException.class,
                () -> resolver.resolve(SESSION, "读一下", List.of(pdfId)));
        assertTrue(rejected.getMessage().contains("加密"));
    }

    private static byte[] pdfBytes(int pages) throws IOException {
        try (PDDocument doc = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                doc.addPage(new PDPage());
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] docxBytes(String... lines) throws IOException {
        try (XWPFDocument doc = new XWPFDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (String line : lines) {
                doc.createParagraph().createRun().setText(line);
            }
            doc.write(out);
            return out.toByteArray();
        }
    }
}
