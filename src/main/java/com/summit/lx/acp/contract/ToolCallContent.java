package com.summit.lx.acp.contract;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * ACP {@code tool_call.content} 项。
 *
 * <p>目前只投影 diff 一种：{@code oldText}/{@code newText} 直接取工具入参里的改动片段
 * （{@code edit_file} 的 {@code edits}、{@code write_file} 的 {@code content}），
 * 与调用同一个 {@code rawInput} 同源，不需要再回查文件记录或磁盘 —— 实时与历史重放因此共用一份判据。</p>
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = ToolCallContent.Diff.class, name = "diff")
})
public sealed interface ToolCallContent {

    /**
     * 一处文件改动的差异内容。
     *
     * @param path    文件路径（同 {@link ToolCallLocation#path()}，由桥归一成绝对路径）
     * @param oldText 改动前的片段；新建文件整份写入时为空
     * @param newText 改动后的片段；纯删除为空串
     */
    record Diff(String path, String oldText, String newText) implements ToolCallContent {
    }
}
