package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 大厅点赞（hall_like）。唯一键 (post_id, user_id) 保证一人一赞。
 */
@Data
@TableName("hall_like")
public class HallLike {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long postId;

    private Long userId;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
