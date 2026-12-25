package com.summit.lx.workflow.infrastructure.document;

import java.nio.file.Path;
import java.util.Set;

/**
 * 文档纯文本提取器端口。
 *
 * <p>各格式实现只负责把自身结构化内容转为纯文本并在超出 {@code maxChars} 时尽早中止，
 * 派发与超时防护由 {@link DocumentExtractorRegistry} 统一收口。</p>
 */
public interface DocumentTextExtractor {

    /** 本提取器支持的扩展名集合（全小写、不含前导点）。 */
    Set<String> supportedExtensions();

    /**
     * 提取文档纯文本。
     *
     * @param file     磁盘上的原始文件
     * @param maxChars 最大允许的 Unicode 码点字符数；超过即早停报错
     * @return 提取后的纯文本（非 null）
     */
    String extract(Path file, int maxChars);

    /**
     * 按窗口参数提取文档文本；触及字符预算时早停并返回部分内容与续读坐标。
     *
     * @param file    磁盘上的原始文件
     * @param request 窗口提取参数（字符上限、起始行及可选页码/工作表）
     * @return 窗口提取结果（非 null）
     */
    DocumentExtractResult extractWindow(Path file, DocumentWindowRequest request);
}
