package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 角色实体（sys_role）。
 */
@Data
@TableName("sys_role")
public class SysRole {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** OWNER / KB_ADMIN / SUPER_ADMIN */
    private String roleCode;

    private String roleName;

    private String description;

    private LocalDateTime createTime;
}
