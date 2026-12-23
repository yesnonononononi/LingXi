package com.summit.lx.speech.application.service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 语音朗读文本清理器：剥离常见 Markdown 语法标记，只保留适合朗读的正文内容。
 *
 * <p>所有正则均避免嵌套量词，防止超长异常输入触发回溯开销。</p>
 */
final class SpeechTextCleaner {

    private static final Pattern LINE_BREAK_TAG = Pattern.compile("(?i)<br\\s*/?>");
    private static final Pattern FENCE_LINE = Pattern.compile("^\\s*(?:```+|~~~+).*$");
    private static final Pattern HORIZONTAL_RULE = Pattern.compile("^\\s*(?:---+\\s*|\\*\\*\\*+\\s*|___+\\s*)$");
    private static final Pattern TABLE_SEPARATOR = Pattern.compile("^\\s*\\|?(?:\\s*:?-+:?\\s*\\|)+\\s*:?-+:?\\s*\\|?\\s*$");
    private static final Pattern TABLE_OUTER_PIPES = Pattern.compile("^\\s*\\||\\|\\s*$");
    private static final Pattern HEADING_PREFIX = Pattern.compile("^\\s{0,3}#{1,6}\\s+");
    private static final Pattern BLOCKQUOTE_PREFIX = Pattern.compile("^(?:\\s*>\\s?)+");
    private static final Pattern TASK_LIST_PREFIX = Pattern.compile("^\\s*[-*+]\\s+\\[[ xX]]\\s+");
    private static final Pattern UNORDERED_LIST_PREFIX = Pattern.compile("^\\s*[-*+]\\s+");
    private static final Pattern IMAGE_SYNTAX = Pattern.compile("!\\[([^]]*)]\\([^)]*\\)");
    private static final Pattern LINK_SYNTAX = Pattern.compile("\\[([^]]+)]\\([^)]*\\)");
    private static final Pattern INLINE_CODE = Pattern.compile("`([^`]+)`");
    private static final Pattern BOLD_ITALIC_STAR = Pattern.compile("\\*{3}([^*\\n]+?)\\*{3}");
    private static final Pattern BOLD_STAR = Pattern.compile("\\*{2}([^*\\n]+?)\\*{2}");
    private static final Pattern BOLD_UNDERLINE = Pattern.compile("__(?!\\s)([^_\\n]+?)(?<!\\s)__");
    private static final Pattern STRIKETHROUGH = Pattern.compile("~~([^~\\n]+?)~~");
    private static final Pattern ITALIC_STAR = Pattern.compile("(?<!\\*)\\*(?!\\s)([^*\\n]+?)(?<!\\s)\\*(?!\\*)");
    private static final Pattern MULTI_SPACE = Pattern.compile("[ \\t\\f\\u00A0]+");
    private static final Pattern MULTI_BLANK_LINE = Pattern.compile("\\n{3,}");

    private SpeechTextCleaner() {
    }

    /**
     * 清理 Markdown 标记并返回适合朗读的纯文本。
     *
     * @param raw 原始回复正文，可为 {@code null}
     * @return 清理后的文本；无可读内容时返回空串
     */
    static String clean(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String normalized = raw.replace("\r\n", "\n").replace('\r', '\n');
        normalized = LINE_BREAK_TAG.matcher(normalized).replaceAll("\n");

        String[] lines = normalized.split("\n", -1);
        List<String> cleanedLines = new ArrayList<>(lines.length);
        for (String line : lines) {
            if (FENCE_LINE.matcher(line).matches()
                    || HORIZONTAL_RULE.matcher(line).matches()
                    || TABLE_SEPARATOR.matcher(line).matches()) {
                continue;
            }
            String current = line;
            if (current.contains("|")) {
                current = TABLE_OUTER_PIPES.matcher(current).replaceAll("");
                current = current.replace('|', '，');
            }
            current = BLOCKQUOTE_PREFIX.matcher(current).replaceFirst("");
            current = HEADING_PREFIX.matcher(current).replaceFirst("");
            current = TASK_LIST_PREFIX.matcher(current).replaceFirst("");
            current = UNORDERED_LIST_PREFIX.matcher(current).replaceFirst("");
            current = cleanInline(current);
            cleanedLines.add(MULTI_SPACE.matcher(current).replaceAll(" ").strip());
        }

        String joined = String.join("\n", cleanedLines);
        return MULTI_BLANK_LINE.matcher(joined).replaceAll("\n\n").strip();
    }

    private static String cleanInline(String line) {
        String result = IMAGE_SYNTAX.matcher(line).replaceAll("$1");
        result = LINK_SYNTAX.matcher(result).replaceAll("$1");
        result = INLINE_CODE.matcher(result).replaceAll("$1");
        result = BOLD_ITALIC_STAR.matcher(result).replaceAll("$1");
        result = BOLD_STAR.matcher(result).replaceAll("$1");
        result = BOLD_UNDERLINE.matcher(result).replaceAll("$1");
        result = STRIKETHROUGH.matcher(result).replaceAll("$1");
        result = ITALIC_STAR.matcher(result).replaceAll("$1");
        return result;
    }
}
