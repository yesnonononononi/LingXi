package com.summit.lx.workflow.infrastructure.tools.arguments;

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
    /** 是否派发全新子会话：缺省 {@code null}/false = 复用同一目标在该根会话下的最新一路。 */
    private Boolean newSession;
    /** 委派受理后由应用填充，模型不能提供执行身份。 */
    private String subSessionId;
}
