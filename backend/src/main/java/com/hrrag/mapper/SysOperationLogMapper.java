package com.hrrag.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 后台操作日志写入（注册 / 自助改绑 / 找回密码留痕，便于安全审计）。
 */
@Mapper
public interface SysOperationLogMapper {

    @Insert("""
            INSERT INTO sys_operation_log(user_id, username, module, action, target_id, detail, ip)
            VALUES(#{userId}, #{username}, #{module}, #{action}, #{targetId}, #{detail}, #{ip})
            """)
    int insert(@Param("userId") Long userId,
               @Param("username") String username,
               @Param("module") String module,
               @Param("action") String action,
               @Param("targetId") String targetId,
               @Param("detail") String detail,
               @Param("ip") String ip);
}
