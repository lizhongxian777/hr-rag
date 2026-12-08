package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 业主与入驻商家的一对一私聊会话（V2.9）。
 *
 * <p>{@code uk_owner_merchant} 保证同一业主与同一商家只有一个会话；
 * 商家侧所有查询强制按 {@code merchantId} 过滤，商家之间互相不可见。</p>
 */
@Data
@TableName("dm_conversation")
public class DmConversation {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long ownerId;

    private Long merchantId;

    /** 发起会话时关联的商品（可空，来自商家卡片发起时为空） */
    private Long productId;

    private String title;

    private String status;

    private String lastMessage;

    private LocalDateTime lastMessageAt;

    private Integer ownerUnread;

    private Integer merchantUnread;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
