package com.summit.dp.workflow.application.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.dp.execution.RuntimeConfigurationTestSupport;
import com.summit.dp.session.infrastructure.attachment.LocalSessionAttachmentStore;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.utils.UploadRules;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.workflow.infrastructure.document.*;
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

        ChatDocumentResolver resolver = new ChatDocumentResolver(store, registry, new ChatInputRules(200_000));
        String composed = resolver.compose(SESSION, "请总结这两份材料", List.of(docxId, mdId));

        assertTrue(composed.startsWith("请总结这两份材料\n\n[文档: 方案.docx]\n```\n"));
        assertTrue(composed.contains("文档第一行\n文档第二行\n```"));
        assertTrue(composed.contains("[文档: 片段.md]\n````\n正文\n```java\nSystem.out.println(1);\n```\n````"));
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
        ChatDocumentResolver docResolver = new ChatDocumentResolver(store, registry, rules);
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

        ChatDocumentResolver tightResolver = new ChatDocumentResolver(store, registry, new ChatInputRules(80));
        assertThrows(ClientException.class, () -> tightResolver.compose(SESSION, "看看", List.of(textId)));

        ChatDocumentResolver normalResolver = new ChatDocumentResolver(store, registry, new ChatInputRules(200_000));
        assertThrows(ClientException.class,
                () -> normalResolver.compose(SESSION, "看看", List.of("0123456789abcdef0123456789abcdef")));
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
