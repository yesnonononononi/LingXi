package com.summit.dp.workflow.infrastructure.document;

import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.utils.UploadRules;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.EncryptedDocumentException;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.exceptions.NotOfficeXmlFileException;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ooxml.POIXMLException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.*;

/**
 * 文档纯文本提取注册表：按扩展名查表派发，并统一收口超时与压缩炸弹防护。
 *
 * <p>新增支持格式只需在 {@link UploadRules} 白名单登记并新增一个 {@link DocumentTextExtractor} 实现 Bean，
 * 无需修改任何派发分支。</p>
 */
@Slf4j
@Component
public class DocumentExtractorRegistry {

    /** 单文档解析硬超时：防止恶意构造的高压缩比 ZIP 或畸形 XML 把受理线程拖死。 */
    private static final long EXTRACTION_TIMEOUT_SECONDS = 10L;

    static {
        // 显式收紧 ZIP 压缩炸弹防护阈值（POI 默认即 0.01，这里声明为唯一边界）。
        ZipSecureFile.setMinInflateRatio(0.01d);
        ZipSecureFile.setMaxEntrySize(100L * 1024 * 1024);
    }

    private final Map<String, DocumentTextExtractor> extractorsByExtension;

    public DocumentExtractorRegistry(List<DocumentTextExtractor> extractors) {
        Map<String, DocumentTextExtractor> mapping = new HashMap<>();
        for (DocumentTextExtractor extractor : extractors) {
            for (String extension : extractor.supportedExtensions()) {
                String normalized = normalizeExtension(extension);
                DocumentTextExtractor previous = mapping.putIfAbsent(normalized, extractor);
                if (previous != null) {
                    throw new IllegalStateException("重复注册文档提取器扩展名: " + normalized);
                }
            }
        }
        this.extractorsByExtension = Map.copyOf(mapping);
    }

    /**
     * 按扩展名提取文档纯文本。
     *
     * @param file      磁盘文件路径
     * @param extension 扩展名（不含点号）
     * @param maxChars  最大允许输出字符数（按 Unicode 码点计）
     * @return 提取出的纯文本
     */
    public String extract(Path file, String extension, int maxChars) {
        String normalized = normalizeExtension(extension);
        UploadRules.rejectIfLegacyOffice(normalized);
        DocumentTextExtractor extractor = extractorsByExtension.get(normalized);
        if (extractor == null) {
            throw new ClientException("暂不支持解析该文档格式" + (normalized.isEmpty() ? "" : ": ." + normalized));
        }

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<String> future = executor.submit(() -> extractor.extract(file, maxChars));
            try {
                return future.get(EXTRACTION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (TimeoutException timeout) {
                future.cancel(true);
                throw new ClientException("文档解析超时，请检查文件是否过大或已损坏");
            } catch (InterruptedException interrupted) {
                future.cancel(true);
                Thread.currentThread().interrupt();
                throw new ClientException("文档解析被中断");
            } catch (ExecutionException execution) {
                throw translateFailure(file, normalized, execution.getCause());
            }
        }
    }

    /** 当前注册表是否支持该扩展名。 */
    public boolean supports(String extension) {
        return extractorsByExtension.containsKey(normalizeExtension(extension));
    }

    private ClientException translateFailure(Path file, String extension, Throwable cause) {
        if (cause instanceof ClientException client) {
            return client;
        }
        if (cause instanceof EncryptedDocumentException) {
            return new ClientException("文档已加密，无法解析内容");
        }
        if (cause instanceof NotOfficeXmlFileException || cause instanceof POIXMLException
                || cause instanceof InvalidFormatException) {
            log.warn("解析 Office 文档失败: file={}, ext={}", file.getFileName(), extension, cause);
            return new ClientException("文档已加密或格式损坏，无法解析");
        }
        if (cause instanceof UncheckedIOException || cause instanceof IOException) {
            log.warn("读取文档文件失败: file={}, ext={}", file.getFileName(), extension, cause);
            return new ClientException("读取文档失败，请检查文件状态");
        }
        log.warn("解析文档出现未预期异常: file={}, ext={}", file.getFileName(), extension, cause);
        return new ClientException("文档解析失败，请确认文件格式有效");
    }

    private static String normalizeExtension(String extension) {
        if (extension == null) {
            return "";
        }
        String trimmed = extension.trim().toLowerCase(Locale.ROOT);
        return trimmed.startsWith(".") ? trimmed.substring(1) : trimmed;
    }
}
