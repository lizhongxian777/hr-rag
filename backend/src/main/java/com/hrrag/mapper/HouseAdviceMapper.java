package com.hrrag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hrrag.entity.HouseAdvice;
import org.apache.ibatis.annotations.Mapper;

/** 房屋装修建议（历史快照） */
@Mapper
public interface HouseAdviceMapper extends BaseMapper<HouseAdvice> {
}
