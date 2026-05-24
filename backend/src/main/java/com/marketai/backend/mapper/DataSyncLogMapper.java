package com.marketai.backend.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.marketai.backend.entity.DataSyncLog;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Mapper
public interface DataSyncLogMapper extends BaseMapper<DataSyncLog> {

    /**
     * 数据源粒度的同步统计 (按状态分桶)
     * 用于 /api/v2/datasources/stats — 今日同步、错误率
     */
    @Select("SELECT source_id AS sourceId, status, COUNT(*) AS cnt, COALESCE(SUM(records_count),0) AS records " +
            "FROM data_sync_logs " +
            "WHERE started_at >= #{since} " +
            "GROUP BY source_id, status")
    List<Map<String, Object>> statsBySourceSince(@Param("since") LocalDateTime since);
}
