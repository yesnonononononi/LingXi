package com.summit.lx.workflow.infrastructure.tools.arguments;

import lombok.Data;

/** 终止子代理工具入参：目标是一个子会话，只按 {@code subSessionId} 定位。 */
@Data
public class TerminateSubAgentToolArgument {
    /** 目标子会话 id（委派回执、邮件注入文本或窥探结果里给出的 subSessionId）。 */
    private Long subSessionId;
}
