package com.summit.dp.workflow.infrastructure.tools.arguments;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Data;

import java.util.List;

/**
 * edit_wiki 的参数：目标 wiki 与若干处局部改动。
 *
 * <p>{@code edits} 与 {@code edit_file} 完全同构：模型已经会按
 * {@code type} / {@code anchor} / {@code oldText} / {@code newText} 做局部编辑，
 * 换到 wiki 上不必重新学一套说法。</p>
 */
@Data
public class EditWikiArgument {

    @JsonAlias("wiki_name")
    private String wikiName;

    private List<EditOperation> edits;
}
