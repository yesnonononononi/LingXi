package com.summit.dp.agentflow.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.dp.agentflow.infrastructure.persistence.po.WorkflowNodeRunPO;
import org.apache.ibatis.annotations.Mapper;

/** 节点运行实例表。 */
@Mapper
public interface WorkflowNodeRunMapper extends BaseMapper<WorkflowNodeRunPO> {
}
