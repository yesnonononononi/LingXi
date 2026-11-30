package com.summit.dp.workflow.infrastructure.tools.arguments;

import lombok.Data;

/**
 * edit_wiki 的参数：目标 wiki 与一处局部改动。
 *
 * <p>字段名与 {@code edit_file} 的 {@link EditFileRequest} 完全一致：模型已经会按
 * {@code type} / {@code anchor} / {@code oldText} / {@code newText} 做局部编辑，
 * 换到 wiki 上不必重新学一套说法。</p>
 */
@Data
public class EditWikiArgument {

    private String wikiName;

    /** 局部修改类型（REPLACE / INSERT_BEFORE / INSERT_AFTER / DELETE）。 */
    private String type;

    /** 插入位置的锚点片段，仅 INSERT_BEFORE / INSERT_AFTER 使用。 */
    private String anchor;

    /** 被替换或删除的原文片段，REPLACE / DELETE 必填。 */
    private String oldText;

    /** 替换或插入的新文本，INSERT_* 与 REPLACE 必填；DELETE 忽略。 */
    private String newText;
}
