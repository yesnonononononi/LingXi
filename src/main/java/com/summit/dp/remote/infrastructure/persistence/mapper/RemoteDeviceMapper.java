package com.summit.dp.remote.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.dp.remote.infrastructure.persistence.po.RemoteDevicePO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface RemoteDeviceMapper extends BaseMapper<RemoteDevicePO> {
}
