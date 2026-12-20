package com.summit.dp.workflow.infrastructure.tools.arguments;

import lombok.Data;

/** 终止子代理工具入参：本地子会话由根会话 + agentId 定位，外部 ACP 子会话由根会话 + peerKey 定位，二者互斥。 */
@Data
public class TerminateSubAgentToolArgument {
    private Long agentId;
    private String peerKey;
    /** 仅用于展示与模型自述，不参与定位。 */
    private String agentName;
}
