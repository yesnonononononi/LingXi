package com.summit.dp.agentflow.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.dp.agentflow.infrastructure.persistence.po.WorkflowRunPO;
import org.apache.ibatis.annotations.Mapper;

/** 工作流运行实例表。 */
@Mapper
public interface WorkflowRunMapper extends BaseMapper<WorkflowRunPO> {
}
