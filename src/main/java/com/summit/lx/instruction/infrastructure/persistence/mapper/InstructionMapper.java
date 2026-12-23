package com.summit.lx.instruction.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.lx.instruction.infrastructure.persistence.po.InstructionPredictPO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface InstructionMapper extends BaseMapper<InstructionPredictPO> {
}
