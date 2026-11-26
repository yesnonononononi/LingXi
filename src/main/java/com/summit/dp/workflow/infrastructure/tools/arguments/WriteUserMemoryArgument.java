package com.summit.dp.workflow.infrastructure.tools.arguments;

import lombok.Data;

/**
 * write_user_memory 的参数：写入正文与写入模式。
 *
 * <p>{@code mode} 保留为字符串，大小写与非法值由写入工具统一校验，回执里给出
 * 「仅支持 APPEND / OVERRIDE」的可自愈提示。</p>
 */
@Data
public class WriteUserMemoryArgument {

    private String content;
    private String mode;
}
