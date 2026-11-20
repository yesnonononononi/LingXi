package com.summit.dp.stats.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.dp.stats.infrastructure.persistence.po.TokenUsageSummaryPO;
import org.apache.ibatis.annotations.Mapper;

/** 单行快照表的基础 CRUD。 */
@Mapper
public interface TokenUsageSummaryMapper extends BaseMapper<TokenUsageSummaryPO> {
}
