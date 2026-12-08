package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 问答会话（chat_session）。
 */
@Data
@TableName("chat_session")
public class ChatSession {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 默认取首问前 30 个字符 */
    private String title;

    private Integer messageCount;

    private LocalDateTime lastTime;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
