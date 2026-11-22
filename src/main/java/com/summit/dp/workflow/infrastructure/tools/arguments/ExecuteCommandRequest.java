package com.summit.dp.workflow.infrastructure.tools.arguments;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExecuteCommandRequest {

    /**
     * 意图在事件 metadata 里的键。与模型参数键（{@code description}）解耦：
     * 前端、后台任务与会话历史都认这套领域词汇。
     */
    public static final String META_INTENTION = "intention";

    private String command;

    /**
     * 本次命令要达成什么目的，展示在命令旁边。
     *
     * <p>参数键取 {@code description} 而不是 {@code intention}：模型对前者先验极强，
     * 后者这种生僻名词会被稳定写成 {@code intent}，直接撞碎整次工具调用。
     * 别名兜住旧会话历史与同义写法。</p>
     */
    @JsonAlias({"intention", "intent", "purpose", "summary"})
    private String description;

    private boolean background;
    /** 本次执行要求的目标解释器 id（cmd/pwsh/powershell/bash/sh/zsh）；为空表示沿用工作空间默认。 */
    private String shell;
}
