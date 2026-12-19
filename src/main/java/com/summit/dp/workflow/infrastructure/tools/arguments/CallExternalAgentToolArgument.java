package com.summit.dp.workflow.infrastructure.tools.arguments;

import lombok.Data;

/**
 * 外部 ACP Agent 委派工具参数（对应 {@code call_external_agent}）。
 */
@Data
public class CallExternalAgentToolArgument {
    private String peerKey;
    private String task;
    private String prompt;
    private String workDir;
}
