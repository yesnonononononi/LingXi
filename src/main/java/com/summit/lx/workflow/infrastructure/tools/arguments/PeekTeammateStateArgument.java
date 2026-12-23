package com.summit.lx.workflow.infrastructure.tools.arguments;

import lombok.Data;

/** 查看队员状态的工具参数：目标是一个子会话，只按 {@code subSessionId} 定位。 */
@Data
public class PeekTeammateStateArgument {
    /** 目标子会话 id（委派回执或邮件注入文本里给出的 subSessionId）。 */
    private Long subSessionId;
}
