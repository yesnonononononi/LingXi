package com.summit.dp.workflow.application.chat;

import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.workflow.infrastructure.document.DocumentExtractorRegistry;
import com.summit.dp.workflow.infrastructure.document.PdfDocumentReader;
import com.summit.dp.workflow.infrastructure.document.PdfIndexCardFormatter;
import com.summit.dp.workflow.infrastructure.tools.config.properties.PdfDocumentProperties;
import com.summit.dp.workflow.infrastructure.tools.image.ImageNormalizer;

/**
 * 测试侧 {@link ChatDocumentResolver} 装配夹具。
 *
 * <p>{@code ChatDocumentResolver} 的 PDF 依赖由 Spring 注入，测试不该各自复刻一份
 * 默认参数装配；需要定制分页上限或渲染缓存的用例自行 {@code new PdfDocumentReader} 传入。</p>
 */
public final class ChatDocumentResolverFixtures {

    private ChatDocumentResolverFixtures() {
    }

    /**
     * 按生产默认参数装配一个只做附件索引解析的 resolver。
     *
     * @param sessionAttachments 会话附件仓储
     * @param extractorRegistry  文档提取器注册表
     * @param chatInputRules     正文长度上限
     * @return 可直接用于受理与入队路径的 resolver
     */
    public static ChatDocumentResolver resolver(SessionAttachmentStore sessionAttachments,
                                               DocumentExtractorRegistry extractorRegistry,
                                               ChatInputRules chatInputRules) {
        PdfDocumentReader reader = new PdfDocumentReader(new PdfDocumentProperties(), new ImageNormalizer(), null);
        return ChatDocumentResolver.builder()
                .sessionAttachments(sessionAttachments)
                .extractorRegistry(extractorRegistry)
                .pdfIndexCards(new PdfIndexCardFormatter(reader))
                .chatInputRules(chatInputRules)
                .build();
    }
}
