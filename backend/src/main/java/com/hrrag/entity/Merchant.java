package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 商家主体（V2.8 / M-01）。
 *
 * <p>入驻申请 → 管理端审核 → 审核通过后才创建绑定该 merchant_id 的商家账号。
 * status 为 PENDING/APPROVED/REJECTED/DISABLED，未 APPROVED 的商家不允许登录或上架商品。</p>
 */
@Data
@TableName("merchant")
public class Merchant {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    private String creditCode;

    private String category;

    private String contactName;

    private String contactPhone;

    private String contactEmail;

    private String intro;

    private String qualificationUrl;

    /** PENDING / APPROVED / REJECTED / DISABLED */
    private String status;

    private Long auditBy;

    private String auditReason;

    /** 审核通过后创建的商家账号 ID */
    private Long boundUserId;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
