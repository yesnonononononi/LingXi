package com.summit.dp.workflow.infrastructure.tools.file.edit;

import com.summit.dp.workflow.infrastructure.tools.arguments.EditOperation;
import org.jspecify.annotations.NonNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 局部编辑内核：同一文件的若干处编辑一次性原子计算，纯函数、无落盘副作用。
 *
 * <p>流程固定为三步：先在原文上逐处定位（收集全部失败一并返回），再检查各处区间是否重叠，
 * 最后单遍拼接出新全文并推算每处的行号区间。任一处失败，整体不产出新内容。</p>
 */
public class FileEditor {

    /** 一处已定位的编辑：原文下标区间 {@code [start, end)} 替换为 {@code text}，插入时区间宽度为 0。 */
    private record Patch(int index, int start, int end, String text) {
        boolean insertion() {
            return start == end;
        }
    }

    /**
     * 把若干处编辑应用到原文上。
     *
     * @param edits   编辑列表，均基于 {@code content} 定位
     * @param content 编辑前全文
     */
    public static FileEditorResult edit(List<EditOperation> edits, @NonNull String content) {
        String invalid = validateArguments(edits);
        if (invalid != null) {
            return FileEditorResult.err(invalid);
        }
        if (content.isEmpty()) {
            return editEmptyFile(edits);
        }

        List<String> errors = new ArrayList<>();
        List<Patch> patches = new ArrayList<>();
        for (int i = 0; i < edits.size(); i++) {
            try {
                patches.add(locate(i, edits.get(i), content));
            } catch (IllegalArgumentException e) {
                errors.add(label(i) + e.getMessage());
            }
        }
        if (errors.isEmpty()) {
            patches.sort(Comparator.comparingInt(Patch::start).thenComparingInt(Patch::end)
                    .thenComparingInt(Patch::index));
            errors.addAll(conflicts(patches));
        }
        if (!errors.isEmpty()) {
            return FileEditorResult.err(String.join("\n", errors));
        }
        return apply(patches, content);
    }

    /**
     * 参数闸门：不读文件就能判定的编辑项错误，文案与 {@link #edit} 同源。
     *
     * <p>执行器在碰盘前先过一遍，让「参数写错」始终先于「文件不存在」报出；
     * 否则脏参数会绕过参数提示、被一句文件不存在堵回去。</p>
     *
     * @param edits 编辑列表，允许 {@code null}
     * @return 首个错误文案；全部合法时返回 {@code null}
     */
    public static String validateArguments(List<EditOperation> edits) {
        if (edits == null || edits.isEmpty()) {
            return "edits cannot be empty; provide at least one edit";
        }
        for (int i = 0; i < edits.size(); i++) {
            try {
                checkShape(edits.get(i));
            } catch (IllegalArgumentException e) {
                return label(i) + e.getMessage();
            }
        }
        return null;
    }

    /** 结构判据：只看编辑项自身，不看原文；定位与参数闸门共用。 */
    private static EditType checkShape(EditOperation edit) {
        if (edit == null) {
            throw new IllegalArgumentException("Edit item cannot be null");
        }
        EditType type = EditType.resolve(edit);
        if (type != EditType.DELETE && edit.newText() == null) {
            throw new IllegalArgumentException("newText is required; to delete the matched text only, omit op and provide only oldText");
        }
        return type;
    }

    /** 已存在的空文件没有锚点可定位，只允许一处插入，写到开头。 */
    private static FileEditorResult editEmptyFile(List<EditOperation> edits) {
        if (edits.size() != 1) {
            return FileEditorResult.err("Only a single insertion is allowed on an empty file; merge into one INSERT_BEFORE / INSERT_AFTER");
        }
        EditOperation edit = edits.getFirst();
        if (edit == null) {
            return FileEditorResult.err("Edit item cannot be null");
        }
        try {
            EditType type = EditType.resolve(edit);
            if (type != EditType.INSERT_BEFORE && type != EditType.INSERT_AFTER) {
                return FileEditorResult.err("File is empty and cannot match original text; use INSERT_BEFORE / INSERT_AFTER");
            }
            if (edit.newText() == null || edit.newText().isEmpty()) {
                return FileEditorResult.err("Cannot insert empty content into an empty file; newText must be non-empty");
            }
            EditLineRange range = new EditLineRange(0, 0, 1, endLineOf(1, edit.newText()));
            return success("", edit.newText(), List.of(range));
        } catch (IllegalArgumentException e) {
            return FileEditorResult.err(e.getMessage());
        }
    }

    private static Patch locate(int index, EditOperation edit, String content) {
        EditType type = checkShape(edit);
        boolean insertion = type == EditType.INSERT_BEFORE || type == EditType.INSERT_AFTER;
        String target = insertion ? edit.anchor() : edit.oldText();
        if (insertion && (target == null || target.isEmpty())) {
            throw new IllegalArgumentException("anchor cannot be empty for insertion");
        }
        if (!insertion && (target == null || target.isBlank())) {
            throw new IllegalArgumentException("oldText cannot be empty for replace or delete");
        }

        // 只统一换行参与定位，空白、引号等其他字符仍须完全一致。
        FileTextMatcher matcher = new FileTextMatcher(content, target);
        int found = matcher.find(0);
        if (found == -1) {
            throw new IllegalArgumentException(insertion
                    ? "Exact anchor not found; re-read the file before editing"
                    : "Exact oldText not found; re-read the file before editing");
        }
        // 从起点后一位检查，重叠的命中同样存在定位歧义，不能自动选取。
        if (matcher.find(found + 1) != -1) {
            throw new IllegalArgumentException(matcher.duplicateAreas());
        }
        int start = matcher.toOriginalIndex(found);
        int end = matcher.toOriginalIndex(found + matcher.matchLength());
        return switch (type) {
            case REPLACE -> new Patch(index, start, end, matcher.normalizeNewText(edit.newText(), start));
            case DELETE -> new Patch(index, start, end, "");
            case INSERT_BEFORE -> new Patch(index, start, start, matcher.normalizeNewText(edit.newText(), start));
            case INSERT_AFTER -> new Patch(index, end, end, matcher.normalizeNewText(edit.newText(), end));
        };
    }

    /**
     * 区间冲突：已按起点排序，后一处的起点落在此前任一区间内部即重叠；
     * 同一位置的两处插入先后顺序有歧义，也算冲突。首尾相接的区间互不影响，允许。
     */
    private static List<String> conflicts(List<Patch> sorted) {
        List<String> errors = new ArrayList<>();
        Patch owner = null;
        Patch previous = null;
        for (Patch patch : sorted) {
            if (owner != null && patch.start() < owner.end()) {
                errors.add(conflictMessage(owner, patch, "have overlapping edit regions; merge them into a single edit"));
            } else if (previous != null && previous.insertion() && patch.insertion()
                    && previous.start() == patch.start()) {
                errors.add(conflictMessage(previous, patch, "insert at the same position; merge them into a single insertion"));
            }
            if (owner == null || patch.end() > owner.end()) {
                owner = patch;
            }
            previous = patch;
        }
        return errors;
    }

    private static String conflictMessage(Patch first, Patch second, String reason) {
        int a = Math.min(first.index(), second.index());
        int b = Math.max(first.index(), second.index());
        return "edits[" + a + "] and edits[" + b + "] " + reason;
    }

    /** 单遍拼接：未改动片段原样保留，旧侧与新侧行号随拼接同步推进。 */
    private static FileEditorResult apply(List<Patch> sorted, String content) {
        StringBuilder out = new StringBuilder(content.length());
        EditLineRange[] ranges = new EditLineRange[sorted.size()];
        int cursor = 0;
        int oldLine = 1;
        int newLine = 1;
        for (Patch patch : sorted) {
            int kept = countNewlines(content, cursor, patch.start());
            out.append(content, cursor, patch.start());
            oldLine += kept;
            newLine += kept;

            String replaced = content.substring(patch.start(), patch.end());
            int oldStart = patch.insertion() ? 0 : oldLine;
            int oldEnd = patch.insertion() ? 0 : oldLine + countNewlines(replaced, 0, replaced.length() - 1);
            String text = patch.text();
            int newStart;
            int newEnd;
            if (!text.isEmpty()) {
                newStart = newLine;
                newEnd = endLineOf(newLine, text);
            } else {
                // 插入空串是无操作编辑，区间退化成插入点那一行；替换为空即删除，新侧不存在。
                newStart = patch.insertion() ? newLine : 0;
                newEnd = newStart;
            }
            ranges[patch.index()] = new EditLineRange(oldStart, oldEnd, newStart, newEnd);

            out.append(text);
            oldLine += countNewlines(replaced, 0, replaced.length());
            newLine += countNewlines(text, 0, text.length());
            cursor = patch.end();
        }
        out.append(content, cursor, content.length());
        return success(content, out.toString(), List.of(ranges));
    }

    private static FileEditorResult success(String oldContent, String newContent, List<EditLineRange> ranges) {
        return FileEditorResult.success(new FileEditorResult.ContentInfo(oldContent, newContent, ranges));
    }

    private static String label(int index) {
        return "edits[" + index + "]: ";
    }

    private static int countNewlines(String text, int from, int to) {
        int count = 0;
        for (int i = from; i < to; i++) {
            if (text.charAt(i) == '\n') {
                count++;
            }
        }
        return count;
    }

    public static int findLineNumber(String content, int index) {
        return 1 + countNewlines(content, 0, index);
    }

    /**
     * 从起始行推算文本覆盖到的最后一行。
     *
     * <p>末尾换行只表示「该行结束」，不多占一行，否则每个以换行结尾的编辑区间都会多算一行。
     * 调用方保证 {@code startLine >= 1}；空文本直接沿用起始行。</p>
     */
    public static int endLineOf(int startLine, String text) {
        if (text.isEmpty()) {
            return startLine;
        }
        int newlines = countNewlines(text, 0, text.length());
        int span = text.endsWith("\n") ? newlines - 1 : newlines;
        return startLine + Math.max(span, 0);
    }
}
