package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 大厅举报（hall_report）。举报后进入管理员待办，不影响内容在线状态。
 */
@Data
@TableName("hall_report")
public class HallReport {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long postId;

    private Long userId;

    private String reason;

    /** OPEN/HANDLED/IGNORED */
    private String status;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
