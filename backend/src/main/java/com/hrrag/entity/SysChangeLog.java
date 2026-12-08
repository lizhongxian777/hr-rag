package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 系统迭代日志（sys_change_log）。
 *
 * <p>记录产品每一次迭代的版本号、标题与变更内容，在管理后台"系统日志"页
 * 以时间线形式展示。既是对项目的变更留痕（答辩时可直接展示演进过程），
 * 也是多人协作时的同步手段。</p>
 */
@Data
@TableName("sys_change_log")
public class SysChangeLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 版本号，如 V2.3 */
    private String version;

    /** 迭代标题，如"相关度输出规则" */
    private String title;

    /** 变更内容（多行文本，一行一条变更） */
    private String content;

    /** 记录人（用户名） */
    private String createdBy;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
