package com.summit.lx.workflow.infrastructure.document;

import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.utils.UploadRules;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * 纯文本/代码文件提取器：严格 UTF-8 解码，含 NUL 字节的伪装二进制当场拒绝。
 */
@Component
public class PlainTextExtractor implements DocumentTextExtractor {

    /** 只看开头这一段判二进制，避免为判定扫全文件。 */
    private static final int SNIFF_BYTES = 8 * 1024;

    @Override
    public Set<String> supportedExtensions() {
        return UploadRules.textExtensions();
    }

    @Override
    public String extract(Path file, int maxChars) {
        String text = readUtf8Text(file);
        int codePoints = text.codePointCount(0, text.length());
        if (codePoints > maxChars) {
            throw new ClientException("文档解析后的内容超过 " + maxChars + " 个字符上限，请精简或拆分后再发送");
        }
        return text;
    }

    @Override
    public DocumentExtractResult extractWindow(Path file, DocumentWindowRequest request) {
        int startLine = request.getStartLine();
        if (startLine < 1) {
            throw new ClientException("起始行号必须从 1 开始");
        }
        int maxChars = Math.max(1, request.getMaxChars());
        String text = readUtf8Text(file);
        List<String> lines = text.lines().toList();
        if (lines.isEmpty()) {
            if (startLine > 1) {
                throw new ClientException("文档未包含可提取的文本内容，起始行 " + startLine + " 超出范围");
            }
            return DocumentExtractResult.builder().build();
        }
        if (startLine > lines.size()) {
            throw new ClientException("文档共 " + lines.size() + " 行，起始行 " + startLine + " 超出范围");
        }
        if (startLine == 1 && text.codePointCount(0, text.length()) <= maxChars) {
            return DocumentExtractResult.builder()
                    .text(text)
                    .startLine(1)
                    .endLine(lines.size())
                    .build();
        }

        StringBuilder builder = new StringBuilder();
        int usedCodePoints = 0;
        int endLine = startLine - 1;
        boolean truncated = false;
        boolean singleLineTruncated = false;

        for (int line = startLine; line <= lines.size(); line++) {
            String content = lines.get(line - 1);
            int prefixCodePoints = builder.isEmpty() ? 0 : 1;
            int lineCodePoints = content.codePointCount(0, content.length());
            if (usedCodePoints + prefixCodePoints + lineCodePoints <= maxChars) {
                if (!builder.isEmpty()) {
                    builder.append('\n');
                }
                builder.append(content);
                usedCodePoints += prefixCodePoints + lineCodePoints;
                endLine = line;
                continue;
            }
            truncated = true;
            if (builder.isEmpty()) {
                String clipped = DocumentTextBuffer.truncateByCodePoints(content, maxChars);
                builder.append(clipped);
                endLine = line;
                singleLineTruncated = true;
            }
            break;
        }

        return DocumentExtractResult.builder()
                .text(builder.toString())
                .startLine(startLine)
                .endLine(endLine)
                .truncated(truncated)
                .singleLineTruncated(singleLineTruncated)
                .build();
    }

    private static String readUtf8Text(Path file) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        if (containsNul(bytes)) {
            throw new ClientException("文件包含二进制内容，无法作为文本解析");
        }
        String text = decodeUtf8(bytes);
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        return text;
    }

    private static boolean containsNul(byte[] bytes) {
        int limit = Math.min(bytes.length, SNIFF_BYTES);
        for (int i = 0; i < limit; i++) {
            if (bytes[i] == 0) {
                return true;
            }
        }
        return false;
    }

    private static String decodeUtf8(byte[] bytes) {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            return decoder.decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException invalid) {
            throw new ClientException("文件不是有效的 UTF-8 文本，请确认编码后重试");
        }
    }
}
