package com.summit.dp.workflow.infrastructure.tools.arguments;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Data;

/**
 * load_memory 的参数：wiki 相对名称与可选的 1 基行区间。
 *
 * <p>行区间字段只在指定 {@code wikiName} 时有意义；省略即整篇或按预算截断。
 * 容错（畸形参数降级为列目录）不在这里判，由 {@code MemoryWikiLoader} 统一处理：
 * {@code ToolArgumentReader} 遇错会抛异常，而读取工具必须「拼错的参数不判失败回合」。</p>
 */
@Data
public class LoadMemoryArgument {

    @JsonAlias("wiki_name")
    private String wikiName;
    @JsonAlias("start_line")
    private Integer startLine;
    @JsonAlias("end_line")
    private Integer endLine;
}
