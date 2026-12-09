package com.summit.dp.workflow.infrastructure.tools.arguments;

import lombok.Data;

/** 终止子代理工具入参：目标子会话由根会话 + Agent 唯一确定，模型不必猜执行标识。 */
@Data
public class TerminateSubAgentToolArgument {
    private Long agentId;
    /** 仅用于展示与模型自述，不参与定位。 */
    private String agentName;
}
