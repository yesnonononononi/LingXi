package com.summit.dp.workflow.infrastructure.tools.file.write;

import com.summit.dp.workflow.infrastructure.tools.file.edit.EditLineRange;
import com.summit.dp.workflow.infrastructure.tools.file.edit.FileEditor;
import com.summit.dp.workflow.infrastructure.tools.file.edit.FileEditorResult;
import org.jspecify.annotations.NonNull;

import java.util.List;

/**
 * 整文件写入的纯文本计算：只算落盘后的全文与行号，不做存在性判断也不碰文件系统。
 *
 * <p>头插与追加都是逐字拼接、不自动补换行 —— 换行由调用方自己写进 {@code content}，
 * 否则「追加一行」会被悄悄变成「接到最后一行尾巴上」。</p>
 */
public class FileWriter {

    public static FileEditorResult write(WriteType type, String content, @NonNull String oldContent) {
        return switch (type) {
            case CREATE -> created(content);
            case OVERRIDE -> overridden(content, oldContent);
            case PREPEND -> prepended(content, oldContent);
            case APPEND -> appended(content, oldContent);
        };
    }

    private static FileEditorResult created(String content) {
        return success("", content, new EditLineRange(0, 0, contentStartLine(content), endLineOf(1, content)));
    }

    private static FileEditorResult overridden(String content, String oldContent) {
        boolean oldEmpty = oldContent.isEmpty();
        EditLineRange range = new EditLineRange(oldEmpty ? 0 : 1,
                oldEmpty ? 0 : FileEditor.endLineOf(1, oldContent),
                contentStartLine(content),
                endLineOf(1, content));
        return success(oldContent, content, range);
    }

    private static FileEditorResult prepended(String content, String oldContent) {
        if (content.isEmpty()) {
            return emptyIncoming();
        }
        return success("", content + oldContent, insertedRange(content, 1));
    }

    private static FileEditorResult appended(String content, String oldContent) {
        if (content.isEmpty()) {
            return emptyIncoming();
        }
        // 追加点所在的 1 基行号：原内容末尾是换行时，新内容从下一行开始。
        int insertLine = FileEditor.findLineNumber(oldContent, oldContent.length());
        return success("", oldContent + content, insertedRange(content, insertLine));
    }

    /** 插入不覆盖旧行，旧侧区间固定为 0。 */
    private static EditLineRange insertedRange(String content, int insertLine) {
        return new EditLineRange(0, 0, insertLine, endLineOf(insertLine, content));
    }

    private static FileEditorResult success(String oldContent, String newContent, EditLineRange range) {
        return FileEditorResult.success(new FileEditorResult.ContentInfo(oldContent, newContent, List.of(range)));
    }

    private static FileEditorResult emptyIncoming() {
        return FileEditorResult.err("Content for PREPEND or APPEND cannot be empty; use OVERRIDE to clear the entire file");
    }

    private static int contentStartLine(String content) {
        return content.isEmpty() ? 0 : 1;
    }

    private static int endLineOf(int startLine, String content) {
        return content.isEmpty() ? 0 : FileEditor.endLineOf(startLine, content);
    }
}
