package com.summit.dp.goal.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.dp.goal.infrastructure.persistence.po.SessionGoalPO;
import org.apache.ibatis.annotations.Mapper;

/** 目标表只有单行读写，不加锁：状态推进由应用服务在事务内串行决定。 */
@Mapper
public interface SessionGoalMapper extends BaseMapper<SessionGoalPO> {
}
