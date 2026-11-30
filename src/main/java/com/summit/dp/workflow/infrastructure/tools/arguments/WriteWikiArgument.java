package com.summit.dp.workflow.infrastructure.tools.arguments;

import lombok.Data;

/**
 * write_wiki 的参数：wiki 相对名称、写入内容、写入模式，以及局部修改所需的定位片段。
 *
 * <p>{@code mode} 保留为字符串：大小写与空值由写入工具统一校验，一份枚举也能在回执里
 * 给出「仅支持 CREATE / OVERRIDE / APPEND / EDIT」的可自愈提示。</p>
 *
 * <p>{@code type} / {@code anchor} / {@code oldText} / {@code newText} 与 {@code edit_file} 同名同义，
 * 只在 {@code mode=EDIT} 时使用：模型无需为局部修改重新学一套字段。</p>
 */
@Data
public class WriteWikiArgument {

    private String wikiName;
    private String content;
    private String mode;

    /** 局部修改类型（REPLACE / INSERT_BEFORE / INSERT_AFTER / DELETE），仅 mode=EDIT 时必填。 */
    private String type;

    /** 插入位置的锚点片段，仅 INSERT_BEFORE / INSERT_AFTER 使用。 */
    private String anchor;

    /** 被替换或删除的原文片段，REPLACE / DELETE 必填。 */
    private String oldText;

    /** 替换或插入的新文本，INSERT_* 与 REPLACE 必填；DELETE 忽略。 */
    private String newText;
}
