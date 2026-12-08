package com.summit.dp.workflow.infrastructure.tools.arguments;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Data;

/**
 * write_wiki 的参数：wiki 相对名称、整篇内容与写入模式。
 *
 * <p>{@code mode} 保留为字符串：大小写与空值由写入工具统一校验，一份枚举也能在回执里
 * 给出「仅支持 CREATE / OVERRIDE / APPEND」的可自愈提示。</p>
 *
 * <p>局部修改不在这里开模式，而是独立成 {@code edit_wiki} 工具与
 * {@link EditWikiArgument}：两个工具各自只需要自己的字段，模型不必推断「哪种组合对哪种模式有效」。</p>
 */
@Data
public class WriteWikiArgument {

    @JsonAlias("wiki_name")
    private String wikiName;
    private String content;
    private String mode;
}
