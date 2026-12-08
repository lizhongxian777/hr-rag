package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 系统用户实体（sys_user）。
 */
@Data
@TableName("sys_user")
public class SysUser {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 登录账号 */
    private String username;

    /** BCrypt 密码，序列化时忽略，避免泄露 */
    @TableField(select = false)
    private String password;

    private String realName;

    private String phone;

    private String email;

    private String avatar;

    /** 1-启用 0-禁用 */
    private Integer status;

    /** 密码版本：每次改密/找回密码 +1，JWT 中的 pv 与之不符即拒绝，旧 Token 立即失效 */
    private Integer pwdVersion;

    /** V2.8：所属商家（仅 MERCHANT 角色），服务端所有商家接口按此列隔离数据 */
    private Long merchantId;

    private String remark;

    private LocalDateTime lastLoginTime;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    /** 逻辑删除标记 */
    @TableLogic
    @TableField(select = false)
    private Integer deleted;
}
