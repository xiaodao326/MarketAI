package com.marketai.backend.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.marketai.backend.entity.DataSyncLog;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface DataSyncLogMapper extends BaseMapper<DataSyncLog> {
}
