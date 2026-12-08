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

    /**
     * 前台命令的标定上限（秒）：既是 schema 允许的最大值，也是模型未声明时的默认时限。
     *
     * <p>放在参数类而不是执行器上：注解属性必须是编译期常量，不能引用被注解类自身的字段。</p>
     */
    public static final long FOREGROUND_TIMEOUT_SECONDS = 240L;

    /**
     * 框架硬闸比业务时限多留的余量（秒）。
     *
     * <p>框架拿同一个注解值当 future 截止点，到点 {@code cancel(true)} 并丢掉已捕获输出。
     * 多留这几秒，进程侧 deadline 先到、自己收尾并带回输出，框架那刀永远只是兵库。</p>
     */
    public static final long TIMEOUT_GUARD_SECONDS = 5L;

    /**
     * 写进 {@code @Tool.timeout} 的值（毫秒）。
     *
     * <p>框架的注解时限以毫秒计，且同时充当执行器的收尾余量：这里一次算好，执行器只做减法。</p>
     */
    public static final long FOREGROUND_TOOL_TIMEOUT_MILLIS =
            (FOREGROUND_TIMEOUT_SECONDS + TIMEOUT_GUARD_SECONDS) * 1_000L;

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

    /**
     * 模型显式声明的前台执行时限（秒），为空表示沿用标定上限。
     *
     * <p>实际生效值 = {@code min(本值, 标定上限)}，标定上限是 {@code CommandToolDefinitionExecutor}
     * 上的注解常量。后台任务不吃本参数：它的时限是进程寿命口径，由配置决定。</p>
     */
    @JsonAlias({"timeoutSeconds", "timeout_seconds"})
    private Integer timeout;
}
