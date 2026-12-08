package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 商家商品（V2.8 / M-03）。
 *
 * <p>审核状态与上下架状态分开：只有 {@code audit_status=APPROVED} 且 {@code sale_status=ON_SALE}
 * 的商品才会出现在业主商城和问答下方的商品卡片里。</p>
 */
@Data
@TableName("product")
public class Product {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属商家；所有商家接口强制按当前登录人的 merchantId 过滤，绝不接受前端传值 */
    private Long merchantId;

    private String title;

    private String category;

    private String spec;

    private BigDecimal priceMin;

    private BigDecimal priceMax;

    private String detailUrl;

    private String imageUrl;

    private String description;

    /** DRAFT / PENDING / APPROVED / REJECTED */
    private String auditStatus;

    /** ON_SALE / OFF_SHELF */
    private String saleStatus;

    private Long auditBy;

    private String auditReason;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
