package com.marketai.backend.annotation.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.marketai.backend.annotation.entity.Annotation;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AnnotationMapper extends BaseMapper<Annotation> {
}
