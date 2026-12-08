package com.hrrag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hrrag.entity.SysUser;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 用户 Mapper：基础 CRUD 由 MyBatis-Plus 提供，RBAC 关联查询用注解 SQL。
 */
public interface SysUserMapper extends BaseMapper<SysUser> {

    /** 单独读取密码（实体上 password 设置了 select=false，防止列表接口泄露） */
    @Select("SELECT password FROM sys_user WHERE id = #{id}")
    String selectPasswordById(@Param("id") Long id);

    /** 查询用户的角色编码（OWNER / KB_ADMIN / SUPER_ADMIN） */
    @Select("""
            SELECT r.role_code
            FROM sys_role r
                     JOIN sys_user_role ur ON ur.role_id = r.id
            WHERE ur.user_id = #{userId}
            """)
    List<String> selectRoleCodes(@Param("userId") Long userId);

    /** 查询用户的全部权限编码（去重） */
    @Select("""
            SELECT DISTINCT p.perm_code
            FROM sys_permission p
                     JOIN sys_role_permission rp ON rp.permission_id = p.id
                     JOIN sys_user_role ur ON ur.role_id = rp.role_id
            WHERE ur.user_id = #{userId}
            """)
    List<String> selectPermCodes(@Param("userId") Long userId);

    /**
     * 释放逻辑删除账号占用的邮箱/手机号唯一键。
     * MyBatis-Plus 的 @TableLogic 会自动过滤 deleted=1，普通查询看不到这些行，
     * 但唯一索引仍然生效；注册/改绑前先把它们的联系方式清空，避免"查不到却插不进"。
     */
    @org.apache.ibatis.annotations.Update("""
            UPDATE sys_user SET email = NULL, phone = NULL
            WHERE deleted = 1 AND (email = #{email} OR phone = #{phone})
            """)
    int releaseContactOfDeleted(@Param("email") String email, @Param("phone") String phone);

    @Delete("DELETE FROM sys_user_role WHERE user_id = #{userId}")
    int deleteUserRoles(@Param("userId") Long userId);

    @Insert("INSERT INTO sys_user_role(user_id, role_id) VALUES(#{userId}, #{roleId})")
    int insertUserRole(@Param("userId") Long userId, @Param("roleId") Long roleId);

    /** 按角色筛选用户 ID（用户列表页按角色过滤） */
    @Select("""
            SELECT ur.user_id
            FROM sys_user_role ur JOIN sys_role r ON r.id = ur.role_id
            WHERE r.role_code = #{roleCode}
            """)
    List<Long> selectUserIdsByRole(@Param("roleCode") String roleCode);

    /** 批量取用户角色，用于用户列表页展示（避免 N+1 查询） */
    @Select("""
            <script>
            SELECT ur.user_id AS userId, r.role_code AS roleCode
            FROM sys_user_role ur JOIN sys_role r ON r.id = ur.role_id
            WHERE ur.user_id IN
            <foreach collection="userIds" item="id" open="(" close=")" separator=",">#{id}</foreach>
            </script>
            """)
    List<java.util.Map<String, Object>> selectRolesByUserIds(@Param("userIds") List<Long> userIds);
}
