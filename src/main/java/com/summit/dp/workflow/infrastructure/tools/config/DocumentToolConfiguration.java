package com.summit.dp.workflow.infrastructure.tools.config;

import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.workflow.application.chat.ChatDocumentResolver;
import com.summit.dp.workflow.application.chat.ChatInputRules;
import com.summit.dp.workflow.infrastructure.document.DocumentExtractorRegistry;
import com.summit.dp.workflow.infrastructure.document.PdfIndexCardFormatter;
import com.summit.dp.workflow.infrastructure.tools.config.properties.PdfDocumentProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 文档工具属性绑定与 {@link ChatDocumentResolver} 装配入口。
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PdfDocumentProperties.class)
public class DocumentToolConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ChatDocumentResolver chatDocumentResolver(SessionAttachmentStore sessionAttachments,
                                                     DocumentExtractorRegistry extractorRegistry,
                                                     PdfIndexCardFormatter pdfIndexCards,
                                                     ChatInputRules chatInputRules) {
        return ChatDocumentResolver.builder()
                .sessionAttachments(sessionAttachments)
                .extractorRegistry(extractorRegistry)
                .pdfIndexCards(pdfIndexCards)
                .chatInputRules(chatInputRules)
                .build();
    }
}
