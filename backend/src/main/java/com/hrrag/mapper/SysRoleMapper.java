package com.hrrag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hrrag.entity.SysRole;
import org.apache.ibatis.annotations.Select;

/**
 * 角色 Mapper。
 */
public interface SysRoleMapper extends BaseMapper<SysRole> {

    @Select("SELECT id FROM sys_role WHERE role_code = #{roleCode}")
    Long selectIdByCode(String roleCode);
}
