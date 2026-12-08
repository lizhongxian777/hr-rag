package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 业主-商家私聊消息（V2.9）。senderRole 只有 OWNER / MERCHANT 两种。 */
@Data
@TableName("dm_message")
public class DmMessage {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long conversationId;

    private String senderRole;

    private Long senderId;

    private String content;

    private Integer readFlag;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
