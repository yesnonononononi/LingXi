package com.summit.dp.workflow.infrastructure.tools.arguments;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Data;

@Data
public class CallSubAgentToolArgument {
    private String task;
    private String prompt;
    @JsonAlias("work_dir")
    private String workDir;
    @JsonAlias("agent_id")
    private Long agentId;
    @JsonAlias("agent_name")
    private String agentName;
    /** 委派受理后由应用填充，模型不能提供执行身份。 */
    private String subSessionId;
}
