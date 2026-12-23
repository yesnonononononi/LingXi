package com.summit.lx.workflow.infrastructure.tools.file.edit;

import java.util.LinkedHashMap;
import java.util.Map;

/** 换行只参与等价定位；拼接仍使用原文下标，避免改写未编辑区域。 */
final class FileTextMatcher {

    /** 命中多处时回显的上下文行数：给太少看不出差异，给太多把回执撑爆。 */
    private static final int AROUND_LINES = 3;

    private final String content;
    private final String normalizedContent;
    private final String normalizedMatch;

    FileTextMatcher(String content, String match) {
        this.content = content;
        this.normalizedContent = content.replace("\r\n", "\n");
        this.normalizedMatch = match.replace("\r\n", "\n");
    }

    int find(int fromIndex) {
        return normalizedContent.indexOf(normalizedMatch, fromIndex);
    }

    int matchLength() {
        return normalizedMatch.length();
    }

    int toOriginalIndex(int normalizedIndex) {
        int originalIndex = 0;
        for (int index = 0; index < normalizedIndex; index++) {
            if (content.charAt(originalIndex) == '\r' && originalIndex + 1 < content.length()
                    && content.charAt(originalIndex + 1) == '\n') {
                originalIndex++;
            }
            originalIndex++;
        }
        return originalIndex;
    }

    String normalizeNewText(String newText, int originalIndex) {
        int newline = content.indexOf('\n', originalIndex);
        if (newline == -1) {
            newline = content.lastIndexOf('\n', originalIndex - 1);
        }
        // 没有既有换行约定时沿用输入，不让服务器操作系统决定文件格式。
        if (newline == -1) {
            return newText;
        }
        String normalized = newText.replace("\r\n", "\n");
        return newline > 0 && content.charAt(newline - 1) == '\r'
                ? normalized.replace("\n", "\r\n") : normalized;
    }

    /**
     * 命中多处的回显：逐处给「行号 + 上下文原文」，直接作为定位失败的提示语。
     *
     * <p>回显基于归一化内容，行号与原文一致 —— 归一化只删 {@code \r}，不增删行。</p>
     */
    String duplicateAreas() {
        StringBuilder text = new StringBuilder("oldText or anchor matched multiple locations; add more surrounding context to uniquely identify the target\n");
        duplicateAreaTexts().forEach((line, area) -> text.append(String.format("line %d : \n %s \n", line, area)));
        return text.toString();
    }

    private Map<Integer, String> duplicateAreaTexts() {
        Map<Integer, String> areas = new LinkedHashMap<>();
        int startIndex = 0;
        while (true) {
            int hit = normalizedContent.indexOf(normalizedMatch, startIndex);
            if (hit == -1) {
                return areas;
            }
            int startLineIndex = startLineIndexOf(normalizedContent, hit);
            int endLineIndex = endLineIndexOf(normalizedContent, hit + normalizedMatch.length());
            for (int i = 0; i < AROUND_LINES; i++) {
                if (startLineIndex != 0) {
                    startLineIndex = startLineIndexOf(normalizedContent, startLineIndex - 1);
                }
                if (endLineIndex != normalizedContent.length()) {
                    endLineIndex = endLineIndexOf(normalizedContent, endLineIndex + 1);
                }
            }
            areas.put(FileEditor.findLineNumber(normalizedContent, hit),
                    normalizedContent.substring(startLineIndex, endLineIndex));
            startIndex = hit + 1;
        }
    }

    private static int endLineIndexOf(String content, int index) {
        int end = content.indexOf("\n", index);
        return end == -1 ? content.length() : end;
    }

    private static int startLineIndexOf(String content, int index) {
        // 排除当前位置的换行符，才能定位所属行的起点。
        int start = content.lastIndexOf("\n", index - 1);
        return start == -1 ? 0 : start + 1;
    }
}
