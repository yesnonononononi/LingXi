package com.summit.dp.workflow.application.session.contract;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * 统一内容块契约：表达文本、图片与资源引用输入。
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = ContentBlock.TextBlock.class, name = "text"),
        @JsonSubTypes.Type(value = ContentBlock.ImageBlock.class, name = "image"),
        @JsonSubTypes.Type(value = ContentBlock.ResourceLinkBlock.class, name = "resource_link")
})
public sealed interface ContentBlock
        permits ContentBlock.TextBlock, ContentBlock.ImageBlock, ContentBlock.ResourceLinkBlock {

    /** 纯文本内容块。 */
    record TextBlock(String text) implements ContentBlock {
    }

    /** 图片内容块（Data URL 或 HTTP URL）。 */
    record ImageBlock(String data, String mimeType, String uri) implements ContentBlock {
    }

    /** 资源引用内容块（文档附件或本地路径引用）。 */
    record ResourceLinkBlock(String uri, String name, String mimeType) implements ContentBlock {
    }
}
