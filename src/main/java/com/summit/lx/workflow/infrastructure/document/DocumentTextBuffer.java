package com.summit.lx.workflow.infrastructure.document;

import com.summit.lx.shared.exception.ClientException;

/**
 * 带字符上限与线程中断早停的文本累加器。
 *
 * <p>POI 解析大文档（尤其是百万单元格 xlsx）时如果不一边提取一边卡死字符数，
 * 会先在堆里拼出几十 MB 字符串再被上层拒绝。支持两种工作模式：</p>
 * <ul>
 *   <li>严格模式（默认构造）：超限时抛出 {@link ClientException}，用于上传内联拒收。</li>
 *   <li>窗口模式（{@link #window(int, int)}）：流式跳过 {@code startLine} 之前的逻辑行，
 *       触及字符预算时抛出内部无栈信号 {@link BudgetReachedException} 干净早停，
 *       供上层返回部分内容与续读坐标。</li>
 * </ul>
 */
final class DocumentTextBuffer {

    /** 窗口模式达到字符预算时的内部早停信号（无栈开销，不向外暴露）。 */
    static final class BudgetReachedException extends RuntimeException {
        BudgetReachedException() {
            super(null, null, false, false);
        }
    }

    private final int maxChars;
    private final boolean windowMode;
    private final int startLine;
    private final StringBuilder builder = new StringBuilder();
    private int codePoints;
    private int totalLinesSeen;
    private int firstIncludedLine;
    private int lastIncludedLine;
    private int includedLineCount;
    private boolean truncated;
    private boolean singleLineTruncated;

    DocumentTextBuffer(int maxChars) {
        this.maxChars = Math.max(1, maxChars);
        this.windowMode = false;
        this.startLine = 1;
    }

    private DocumentTextBuffer(int startLine, int maxChars) {
        if (startLine < 1) {
            throw new ClientException("起始行号必须从 1 开始");
        }
        this.maxChars = Math.max(1, maxChars);
        this.windowMode = true;
        this.startLine = startLine;
    }

    /** 创建窗口模式累加器：从 {@code startLine}（1 基）起累计至多 {@code maxChars} 个码点。 */
    static DocumentTextBuffer window(int startLine, int maxChars) {
        return new DocumentTextBuffer(startLine, maxChars);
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
        appendLogicalLine(trimmed, "\n");
    }

    /** 追加一个节标题（如幻灯片页码或 Sheet 名），与前文空一行分隔。 */
    void appendSectionHeader(String header) {
        checkInterrupted();
        if (header == null || header.isBlank()) {
            return;
        }
        appendLogicalLine(header, "\n\n");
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

    int includedLineCount() {
        return includedLineCount;
    }

    int totalLinesSeen() {
        return totalLinesSeen;
    }

    boolean isTruncated() {
        return truncated;
    }

    /** 将窗口模式状态转化为结构化结果，并在未截断且起始行越界时显式报错。 */
    DocumentExtractResult toWindowResult(int requestedStartLine) {
        if (!truncated) {
            if (totalLinesSeen == 0 && requestedStartLine > 1) {
                throw new ClientException("文档未包含可提取的文本内容，起始行 " + requestedStartLine + " 超出范围");
            }
            if (totalLinesSeen > 0 && requestedStartLine > totalLinesSeen) {
                throw new ClientException("文档共 " + totalLinesSeen + " 行，起始行 " + requestedStartLine + " 超出范围");
            }
        }
        return DocumentExtractResult.builder()
                .text(builder.toString())
                .startLine(firstIncludedLine)
                .endLine(lastIncludedLine)
                .truncated(truncated)
                .singleLineTruncated(singleLineTruncated)
                .build();
    }

    private void appendLogicalLine(String content, String separator) {
        if (!windowMode) {
            if (!builder.isEmpty()) {
                appendRaw(separator);
            }
            appendRaw(content);
            return;
        }

        totalLinesSeen++;
        if (totalLinesSeen < startLine) {
            return;
        }

        String prefix = builder.isEmpty() ? "" : separator;
        int prefixCodePoints = prefix.length();
        int contentCodePoints = content.codePointCount(0, content.length());
        if (codePoints + prefixCodePoints + contentCodePoints <= maxChars) {
            builder.append(prefix).append(content);
            codePoints += prefixCodePoints + contentCodePoints;
            if (firstIncludedLine == 0) {
                firstIncludedLine = totalLinesSeen;
            }
            lastIncludedLine = totalLinesSeen;
            includedLineCount++;
            return;
        }

        truncated = true;
        if (builder.isEmpty()) {
            String clipped = truncateByCodePoints(content, maxChars);
            builder.append(clipped);
            codePoints = clipped.codePointCount(0, clipped.length());
            firstIncludedLine = totalLinesSeen;
            lastIncludedLine = totalLinesSeen;
            includedLineCount = 1;
            singleLineTruncated = true;
        }
        throw new BudgetReachedException();
    }

    static String truncateByCodePoints(String text, int maxCodePoints) {
        if (maxCodePoints <= 0 || text.isEmpty()) {
            return "";
        }
        if (text.codePointCount(0, text.length()) <= maxCodePoints) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, maxCodePoints));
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
