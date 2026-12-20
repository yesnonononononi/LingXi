package com.summit.dp.agent.application.command;

import lombok.Data;

import java.util.List;

/** 批量删除智能体的应用层命令 */
@Data
public class AgentBatchDeleteCommand {
    /** 待删除的智能体标识集合 */
    private List<Long> ids;
}
