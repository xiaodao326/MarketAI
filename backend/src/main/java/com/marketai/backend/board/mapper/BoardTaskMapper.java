package com.marketai.backend.board.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.marketai.backend.board.entity.BoardTask;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BoardTaskMapper extends BaseMapper<BoardTask> {
}
