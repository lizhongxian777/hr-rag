package com.hrrag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hrrag.entity.SysChangeLog;
import org.apache.ibatis.annotations.Mapper;

/** 系统迭代日志 Mapper（纯 MyBatis-Plus 基础 CRUD） */
@Mapper
public interface SysChangeLogMapper extends BaseMapper<SysChangeLog> {
}
