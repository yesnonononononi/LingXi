package com.summit.lx.workflow.infrastructure.tools.arguments;

import com.fasterxml.jackson.annotation.JsonAlias;

/**
 * 一处局部编辑：{@code edit_file} 与 {@code edit_wiki} 的 {@code edits} 数组元素。
 *
 * <p>所有编辑都基于编辑前的原文定位，彼此不得重叠；原文与锚点必须全文唯一。</p>
 *
 * @param op      编辑类型：REPLACE / DELETE / INSERT_BEFORE / INSERT_AFTER；缺省时按字段组合推断
 * @param anchor  插入位置的锚点片段，仅 INSERT_* 使用
 * @param oldText 被替换或删除的原文片段，仅 REPLACE / DELETE 使用
 * @param newText 替换或插入的新文本，DELETE 忽略
 */
public record EditOperation(
        @JsonAlias("type") String op,
        String anchor,
        @JsonAlias("old_text") String oldText,
        @JsonAlias("new_text") String newText) {
}
