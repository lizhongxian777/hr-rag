package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 大厅问答（hall_post）。
 *
 * <p>大厅不做自由发帖的论坛，而是"策展式广场"：内容只能从系统内已生成、
 * 带引用来源的高质量回答中公开而来，经管理员审核后展示，从源头保证每条内容都可溯源。</p>
 */
@Data
@TableName("hall_post")
public class HallPost {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long sessionId;

    private Long messageId;

    private Long userId;

    /** 1=匿名展示（前台显示"业主 L***"），保护业主隐私 */
    private Integer anonymous;

    private String question;

    private String answer;

    private String sourcesJson;

    private String category;

    private String tags;

    private Integer likeCount;

    private Integer viewCount;

    private Integer favCount;

    /** PENDING/PUBLISHED/HIDDEN/REJECTED */
    private String status;

    /** 1=精选，置顶展示 */
    private Integer featured;

    private Long reviewerId;

    private String reviewRemark;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
