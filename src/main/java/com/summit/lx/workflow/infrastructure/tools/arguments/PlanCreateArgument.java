package com.summit.lx.workflow.infrastructure.tools.arguments;

import lombok.Data;

import java.util.List;

/** {@code create_plan} 工具入参。 */
@Data
public class PlanCreateArgument {
    private String title;
    private String summary;
    private String text;
    private List<PlanDecisionItem> decisions;
}
