package com.summit.dp.stats.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.dp.stats.infrastructure.persistence.po.TokenUsageLedgerPO;
import org.apache.ibatis.annotations.Mapper;

/** 账本表的基础 CRUD。 */
@Mapper
public interface TokenUsageLedgerMapper extends BaseMapper<TokenUsageLedgerPO> {
}
