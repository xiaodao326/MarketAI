package com.marketai.backend.annotation.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.marketai.backend.annotation.entity.AnnotationComment;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AnnotationCommentMapper extends BaseMapper<AnnotationComment> {
}
