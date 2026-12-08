package com.hrrag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hrrag.entity.SysConfig;
import org.apache.ibatis.annotations.Mapper;

/**
 * 系统配置 Mapper（主键为字符串键名，直接继承 BaseMapper 即可）。
 */
@Mapper
public interface SysConfigMapper extends BaseMapper<SysConfig> {
}
