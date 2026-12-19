package com.summit.dp.workflow.infrastructure.tools.arguments;

import lombok.Data;

@Data
public class CallSubAgentToolArgument {
    private String task;
    private String prompt;
    private String workDir;
    private Long agentId;
    private String agentName;
    /** 外部 ACP Agent 登记标识（与 agentId 互斥，填此项走外部 ACP 委派）。 */
    private String peerKey;
    /** 委派受理后由应用填充，模型不能提供执行身份。 */
    private String subSessionId;
}
