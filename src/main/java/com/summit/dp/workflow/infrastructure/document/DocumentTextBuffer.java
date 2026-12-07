package com.summit.dp.workflow.infrastructure.document;

import com.summit.dp.shared.exception.ClientException;

/**
 * 带字符上限与线程中断早停的文本累加器。
 *
 * <p>POI 解析大文档（尤其是百万单元格 xlsx）时如果不一边提取一边卡死字符数，
 * 会先在堆里拼出几十 MB 字符串再被上层拒绝。这里在每次追加时累计码点数并检查中断标志，
 * 超限或超时立即退出解析循环。</p>
 */
final class DocumentTextBuffer {

    private final int maxChars;
    private final StringBuilder builder = new StringBuilder();
    private int codePoints;

    DocumentTextBuffer(int maxChars) {
        this.maxChars = Math.max(1, maxChars);
    }

    /** 追加一行正文；纯空白行不重复输出，保持文档结构紧凑。 */
    void appendLine(String line) {
        checkInterrupted();
        if (line == null) {
            return;
        }
        String trimmed = stripTrailingCr(line);
        if (trimmed.isBlank()) {
            return;
        }
        if (!builder.isEmpty()) {
            appendRaw("\n");
        }
        appendRaw(trimmed);
    }

    /** 追加一个节标题（如幻灯片页码或 Sheet 名），与前文空一行分隔。 */
    void appendSectionHeader(String header) {
        checkInterrupted();
        if (header == null || header.isBlank()) {
            return;
        }
        if (!builder.isEmpty()) {
            appendRaw("\n\n");
        }
        appendRaw(header);
    }

    void appendRaw(String text) {
        checkInterrupted();
        if (text == null || text.isEmpty()) {
            return;
        }
        int added = text.codePointCount(0, text.length());
        if (codePoints + added > maxChars) {
            throw new ClientException("文档解析后的内容超过 " + maxChars + " 个字符上限，请精简或拆分后再发送");
        }
        builder.append(text);
        codePoints += added;
    }

    String build() {
        return builder.toString();
    }

    private static void checkInterrupted() {
        if (Thread.currentThread().isInterrupted()) {
            throw new ClientException("文档解析超时，请检查文件是否过大或已损坏");
        }
    }

    private static String stripTrailingCr(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '\r') {
            end--;
        }
        return end == value.length() ? value : value.substring(0, end);
    }
}
