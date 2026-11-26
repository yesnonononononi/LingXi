package com.summit.dp.workflow.infrastructure.tools.arguments;

import lombok.Data;

/**
 * write_wiki 的参数：wiki 相对名称、写入内容与写入模式。
 *
 * <p>{@code mode} 保留为字符串：大小写与空值由写入工具统一校验，一份枚举也能在回执里
 * 给出「仅支持 CREATE / OVERRIDE / APPEND」的可自愈提示。</p>
 */
@Data
public class WriteWikiArgument {

    private String wikiName;
    private String content;
    private String mode;
}
