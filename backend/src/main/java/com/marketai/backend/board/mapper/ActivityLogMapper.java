package com.marketai.backend.board.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.marketai.backend.board.entity.ActivityLog;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ActivityLogMapper extends BaseMapper<ActivityLog> {

    /**
     * 按团队查询活动流，使用 id 游标倒序分页，可按实体筛选。
     * 使用 {@code <script>} 动态 SQL 而非 {@code #{param} IS NULL}，避免 MyBatis 对 null 参数的类型推断问题。
     */
    @Select("<script>SELECT * FROM activity_logs WHERE team_id=#{teamId} " +
            "<if test='beforeId != null'>AND id &lt; #{beforeId} </if>" +
            "<if test='entityType != null'>AND entity_type=#{entityType} </if>" +
            "<if test='entityId != null'>AND entity_id=#{entityId} </if>" +
            "ORDER BY id DESC LIMIT #{limit}</script>")
    List<ActivityLog> selectFeed(@Param("teamId") Long teamId,
                                 @Param("entityType") String entityType,
                                 @Param("entityId") Long entityId,
                                 @Param("beforeId") Long beforeId,
                                 @Param("limit") int limit);
}
