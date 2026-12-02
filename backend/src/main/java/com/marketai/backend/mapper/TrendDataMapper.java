package com.marketai.backend.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.marketai.backend.entity.TrendData;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Mapper
public interface TrendDataMapper extends BaseMapper<TrendData> {

    /**
     * 批量插入趋势数据, 重复数据自动忽略 (依赖 uk_trend_data 唯一索引)
     *
     * @return 实际插入的行数 (被唯一索引忽略的重复行不计入)
     */
    int insertIgnoreBatch(@Param("list") List<TrendData> list);

    /**
     * 查询指定日期起的平均可信度; sourceId 为 null 时统计全部数据源
     */
    BigDecimal selectAvgConfidence(@Param("sourceId") Long sourceId,
                                   @Param("startDate") LocalDate startDate);
}
