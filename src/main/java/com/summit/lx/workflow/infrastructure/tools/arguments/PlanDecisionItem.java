package com.summit.lx.workflow.infrastructure.tools.arguments;

import lombok.Data;

import java.util.List;

/** 计划书内嵌待拍板项的模型入参。 */
@Data
public class PlanDecisionItem {
    private String id;
    private String question;
    private List<String> options;
}
