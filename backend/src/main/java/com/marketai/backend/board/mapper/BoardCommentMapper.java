package com.marketai.backend.board.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.marketai.backend.board.entity.BoardComment;
import com.marketai.backend.board.vo.BoardCommentCountVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface BoardCommentMapper extends BaseMapper<BoardComment> {

    /**
     * 批量统计每个任务的评论数。
     * 调用方需保证 taskIds 非空，否则会生成非法的 IN ()。
     */
    @Select("<script>SELECT task_id AS taskId, COUNT(*) AS cnt FROM board_comments " +
            "WHERE task_id IN <foreach collection='taskIds' item='id' open='(' separator=',' close=')'>#{id}</foreach> " +
            "GROUP BY task_id</script>")
    List<BoardCommentCountVO> countByTaskIds(@Param("taskIds") List<Long> taskIds);
}
